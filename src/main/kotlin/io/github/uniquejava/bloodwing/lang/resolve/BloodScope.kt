package io.github.uniquejava.bloodwing.lang.resolve

import com.intellij.openapi.progress.ProgressManager
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.argumentCount
import io.github.uniquejava.bloodwing.lang.analysis.typeArgumentsBefore
import io.github.uniquejava.bloodwing.lang.std.BloodMembers
import io.github.uniquejava.bloodwing.lang.std.BloodStd
import io.github.uniquejava.bloodwing.lang.std.substituteTypes
import io.github.uniquejava.bloodwing.lang.syntax.BloodWords

internal val unresolvedTypeParameter = Regex("""\b[TKVE_]\b""")
private val numericLiteral = Regex("""(0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|[0-9][0-9_]*(?:\.[0-9_]+)?(?:[eE][+-]?[0-9_]+)?)([uif](?:8|16|32|64))?""")

/** A position-dependent query. Locals, including pending initializers, belong to this walk only. */
internal class BloodScope(
    private val file: BloodAnalysis,
    private val siblingDeclarations: (namespace: String) -> List<BloodDeclaration>,
    private val caretWord: Int,
    private val startsLine: Boolean,
) {
    private val patterns = PatternScopes(file)
    private val scopes = mutableListOf(mutableMapOf<String, BloodSymbol>())
    private val membersByType = mutableMapOf<String, List<BloodSymbol>>()
    private val resolved = mutableMapOf<String, BloodNamespace>()
    private var section = ""
    var initializerType: String? = null
        private set
    val namespace get() = resolved.getOrPut(section) {
        BloodNamespace(file.namespaces[section].orEmpty() + siblingDeclarations(section))
    }

    private fun word(i: Int) = file.word(i)
    private fun base(type: String) = type.substringBefore('<').substringAfterLast('.')
    fun binding(name: String) = scopes.asReversed().firstNotNullOfOrNull { it[name] } ?: namespace.constants[name]
    fun values() = scopes.asReversed().flatMap { it.values } + namespace.constants.values

    fun scanBindings(emit: ((Int, String) -> Unit)? = null) {
        // Delay shadowing until the statement ends at the same nesting depth as the binding.
        val pending = mutableMapOf<Int, Collection<BloodSymbol>>()
        val genericFunctions = mutableMapOf<Int, BloodDeclaration>()
        // Only annotations written in this body see its type parameters. Returned types belong to the callee.
        fun localType(type: String): String {
            if (genericFunctions.isEmpty()) return type
            val owner = type.substringBefore('<')
            if (owner.removePrefix("std.") in BloodMembers.containerParameters && owner !in namespace.types) return type
            return genericFunctions.values.fold(type) { value, function ->
                value.substituteTypes(function.typeParameters.associate { it.name to "_" })
            }
        }
        var depth = 0
        // Only the inlay pass needs bindings from earlier namespace sections.
        val from = if (emit == null) file.sections.keys.lastOrNull { it < caretWord } ?: 0 else 0
        for (i in from..caretWord) {
            ProgressManager.checkCanceled()
            val newline = if (i == caretWord) startsLine else i in file.lineSeparators
            if (word(i) == ";" || (newline && word(i) != "." && !patterns.continuesExpression(i))) {
                pending.remove(depth)?.forEach { scopes.last()[it.name] = it }
            }
            // A caret at the start of a new arm is outside the previous expression.
            if (i != caretWord || newline) patterns.expire(i, scopes)
            if (i == caretWord) break
            file.sections[i]?.let {
                section = it
                membersByType.clear()
                genericFunctions.clear()
                scopes.clear()
                scopes.add(mutableMapOf())
                pending.clear()
                depth = 0
            }
            patterns.enter(i, scopes)
            if (i in file.patternTests) patterns.condition(i, patternSubjectType(i).orEmpty(), namespace)
            val change = file.nestingChange(i)
            if (change < 0) pending.remove(depth)
            depth = (depth + change).coerceAtLeast(0)
            when (word(i)) {
                "=" -> if (i == caretWord - 2 && depth in pending) {
                    // The annotation can follow a destructuring pattern as well as a name.
                    var colon = i - 1
                    while (colon >= 0 && word(colon) !in listOf(":", "let", "const", "=", ";", "{", "}")) colon--
                    if (word(colon) == ":") initializerType = file.typeAt(colon + 1)
                }
                "{" -> {
                    val function = file.functionBodies[i]
                    if (function != null && function.typeParameters.isNotEmpty()) {
                        genericFunctions[scopes.size] = function
                    }
                    val scope = mutableMapOf<String, BloodSymbol>()
                    for (parameter in function?.parameters.orEmpty()) {
                        scope[parameter.name] = if (genericFunctions.isEmpty()) parameter
                            else parameter.copy(declaredType = localType(parameter.declaredType))
                    }
                    patterns.enterBody(i, scope)
                    matchSubjectType(i)?.let { patterns.match(i, it, namespace) }
                    // for element in [mut] collection {
                    val loop = i - if (word(i - 2) == "mut") 5 else 4
                    if (word(loop) == "for" && word(loop + 2) == "in") {
                        val type = binding(word(i - 1))?.type.orEmpty()
                        val element = if (base(type) in setOf("Vec", "Set")) type.substringAfter('<', "").removeSuffix(">") else ""
                        val name = word(loop + 1)
                        scope[name] = BloodSymbol(name, element)
                    }
                    scopes.add(scope)
                }
                "}" -> if (scopes.size > 1) {
                    scopes.removeLast()
                    genericFunctions.remove(scopes.size)
                }
                "let", "const" -> if (i + 1 < caretWord) {
                    if (word(i) == "const" && scopes.size == 1 && word(i + 2) == ":") continue
                    if (word(i) == "let" && word(i + 2) !in listOf(":", "=")) {
                        pending[depth] = patterns.destructure(i + 1, namespace) { inferredType(it) }
                        continue
                    }
                    val name = word(i + 1)
                    val type = when (word(i + 2)) {
                        ":" -> localType(file.typeAt(i + 3))
                        "=" -> inferredType(i + 3)
                        else -> ""
                    }
                    pending[depth] = listOf(BloodSymbol(name, type))
                    if (emit != null && word(i + 2) == "=" && type.isNotEmpty() && !hasUnknownType(type)) {
                        file.bindingEnds[i + 1]?.let { emit(it, type) }
                    }
                }
            }
        }
    }

    private fun hasUnknownType(type: String) = unresolvedTypeParameter.findAll(type).any {
        it.value == "_" || it.value !in namespace.types
    }

    // Walk back over complete calls to find the root and each subsequent field or method.
    private fun memberChain(end: Int): ArrayDeque<Int>? {
        val chain = ArrayDeque<Int>()
        var root = end
        while (true) {
            if (word(root) == "?" && word(root - 1) == ")") root--
            if (word(root) == ")") {
                val open = file.enclosingDelimiter(root)
                if (word(open) != "(" || closingDelimiter(open) != root) return null
                root = open - 1
            }
            if (word(root - 1) != ".") break
            chain.addFirst(root)
            root -= 2
        }
        chain.addFirst(root)
        return chain
    }

    fun patternSubjectType(at: Int): String? {
        // Peel grouping parentheses, but keep the argument list in lookup(x) is .Some.
        var end = at
        while (word(end - 1) == ")") {
            val open = file.enclosingDelimiter(end - 1)
            if (word(open) != "(") return null
            val before = word(open - 1)
            if (open !in file.lineSeparators && before !in BloodWords.RESERVED &&
                (before.firstOrNull()?.isLetter() == true || before.startsWith('_') || before in listOf(")", "]", ">"))
            ) break
            end--
        }
        val root = memberChain(end - 1)?.first() ?: return null
        val start = if (word(root) == "]") file.enclosingDelimiter(root) - 1 else root
        return inferredType(start, end)
    }

    fun matchSubjectType(open: Int): String? {
        val head = file.controlHeadIndex(open) ?: return null
        if (word(head) != "match") return null
        var start = if (word(head + 1) == "move") head + 2 else head + 1
        var end = open
        while (word(start) == "(" && word(end - 1) == ")" && file.enclosingDelimiter(end - 1) == start) {
            start++
            end--
        }
        return inferredType(start, end)
    }

    fun callable(open: Int): BloodSymbol? {
        // Both Vec<Line>.with_capacity() and Vec.with_capacity<Line>() are valid.
        val methodTypes = file.typeArgumentsBefore(open)
        val dot = (methodTypes ?: open) - 2
        val name = word(dot + 1)
        val ownerTypes = if (word(dot) == ".") file.typeArgumentsBefore(dot) else null
        if (ownerTypes != null || methodTypes != null) {
            if (word(dot) != "." || (ownerTypes != null && methodTypes != null)) return null
            val root = (ownerTypes ?: dot) - 1
            val owner = word(root)
            if (word(root - 1) in listOf(".", "fn") || binding(owner) != null) return null
            val constructor = namespace.constructors(owner).singleOrNull { it.name == name } ?: return null
            val types = if (methodTypes != null) file.typeText(methodTypes, open) else file.typeText(root + 1, dot)
            return constructor.copy(owner = owner, declaredType = owner + types, inferredResult = null)
        }
        if (word(open - 2) == ".") return members(open - 3, null).singleOrNull { it.name == name && it.args != null }
        return if (binding(name) == null) namespace.globals[name] else null
    }

    fun members(end: Int, clause: String?): List<BloodSymbol> {
        val chain = memberChain(end) ?: return emptyList()
        val root = chain.removeFirst()
        val std = word(root) == "std" && binding("std") == null
        if (clause != null && !std) return emptyList()
        var candidates = when {
            word(root) == "]" -> {
                val open = file.enclosingDelimiter(root)
                if (word(open - 2) == "." || elementIndexClose(open) != root) return emptyList()
                instanceMembers(indexedType(open - 1))
            }
            word(root + 1) == "(" -> {
                if (binding(word(root)) != null) return emptyList()
                instanceMembers(namespace.globals[word(root)]?.resultType(root).orEmpty())
            }
            std -> {
                val path = StringBuilder("std")
                while (chain.isNotEmpty() && word(chain.first() + 1) != "(") {
                    path.append('.').append(word(chain.removeFirst()))
                }
                BloodStd.members(path.toString(), clause)
            }
            else -> binding(word(root))?.let { instanceMembers(it.type) } ?: namespace.staticMembers(word(root))
        }
        for (i in chain) {
            candidates = instanceMembers(memberType(candidates, i) ?: return emptyList())
        }
        return candidates
    }

    private fun instanceMembers(type: String) = membersByType.getOrPut(type) { namespace.instanceMembers(type) }

    private fun memberType(candidates: List<BloodSymbol>, at: Int): String? {
        val called = word(at + 1) == "("
        val member = candidates.singleOrNull { it.name == word(at) && (it.args != null) == called } ?: return null
        return member.resultType(at)
    }

    private fun BloodSymbol.resultType(at: Int): String? {
        if (arity != null) {
            val open = at + 1
            val close = closingDelimiter(open)
            if (close < 0 || file.argumentCount(open) !in arity) return null
            val propagated = word(close + 1) == "?"
            if (fallible && !propagated) return null
            if (!fallible && propagated) return BloodMembers.successType(type)
        }
        return inferredResult ?: type
    }

    private fun elementIndexClose(open: Int): Int {
        if (word(open) != "[" || open in file.lineSeparators) return -1
        return closingDelimiter(open, index = true)
    }

    private fun closingDelimiter(open: Int, index: Boolean = false): Int {
        val expected = ArrayDeque<String>()
        for (i in open + 1 until caretWord) {
            if (i in file.unfinishedArguments) return -1
            when (val token = word(i)) {
                "[" -> expected.addLast("]")
                "(" -> expected.addLast(")")
                "{" -> expected.addLast("}")
                "\${" -> expected.addLast("end-hole")
                "]", ")", "}", "end-hole" -> {
                    if (expected.isEmpty()) {
                        val valid = when {
                            index -> token == "]" && i > open + 1
                            word(open) == "{" -> token == "}"
                            else -> token == ")"
                        }
                        return if (valid) i else -1
                    }
                    if (expected.removeLast() != token) return -1
                }
                // Ranges select slices. Commas in a nested call are fine.
                "..", "..=", "...", "," -> if (index && expected.isEmpty()) return -1
                ";", "fn", "let" -> if (expected.isEmpty()) return -1
            }
        }
        return -1
    }

    private fun indexedType(receiver: Int): String {
        val type = binding(word(receiver))?.type ?: return ""
        if (type.substringBefore('<') !in listOf("Vec", "std.Vec") || !type.endsWith(">")) return ""
        val element = type.substringAfter('<').dropLast(1).removePrefix("view ")
        return element.takeIf { isLocalOrStandard(it) }.orEmpty()
    }

    // A qualified type may be unrelated to a same-named struct in this file.
    private fun isLocalOrStandard(type: String): Boolean {
        val owner = type.substringBefore('<')
        return '.' !in owner || owner.removePrefix("std.") in BloodMembers.instances
    }

    // Resolve the entire expression. A known prefix alone (e.g. name in name.len()) is insufficient.
    private fun inferredType(start: Int, end: Int? = null): String {
        var i = start
        val root = word(i)
        val stringEnd = file.stringEnds[i]
        val local = binding(root)
        var type = when {
            stringEnd != null -> {
                i = stringEnd + 1
                "str"
            }
            root == "true" || root == "false" -> {
                i++
                "bool"
            }
            root.firstOrNull()?.isDigit() == true || root == "-" -> {
                if (root == "-") i++
                val (number, suffix) = numericLiteral.matchEntire(word(i++))?.destructured ?: return ""
                when {
                    suffix in BloodWords.SCALARS -> suffix
                    '.' in number || (!number.startsWith("0x", true) && 'e' in number.lowercase()) -> "f64"
                    root == "-" -> "i64"
                    else -> "u64"
                }
            }
            word(i + 1) == "[" && i + 1 !in file.lineSeparators -> {
                i = elementIndexClose(i + 1) + 1
                if (i == 0) return ""
                indexedType(start)
            }
            local != null -> {
                i++
                local.type
            }
            word(i + 1) == "(" && root in namespace.globals -> {
                i = closingDelimiter(i + 1) + 1
                namespace.globals.getValue(root).resultType(start) ?: return ""
            }
            word(i + 1) == "{" && root in namespace.fields -> {
                i = closingDelimiter(i + 1) + 1
                root
            }
            (word(i + 1) == "<" || word(i + 3) == "<") && namespace.constructors(root).isNotEmpty() -> {
                val beforeDot = word(i + 1) == "<"
                val open = if (beforeDot) i + 1 else i + 3
                val end = file.typeArgumentsEnd(open)
                val call = if (beforeDot) end + 2 else end
                if (word(end - 1) != ">" || word(call) != "(") return ""
                val result = callable(call)?.type ?: return ""
                i = closingDelimiter(call) + 1
                result
            }
            word(i + 1) == "." && word(i + 3) == "(" -> {
                val result = memberType(namespace.staticMembers(root), i + 2) ?: return ""
                i = closingDelimiter(i + 3) + 1
                result
            }
            else -> return ""
        }
        while (i > 0 && type.isNotEmpty()) {
            if (word(i) == "?") i++
            if (word(i) != ".") {
                if (end != null) return if (i == end) type else ""
                if (word(i) in listOf(";", "}", "", "end-hole", "else")) return type
                return if (i in file.lineSeparators && !patterns.continuesExpression(i)) type else ""
            }
            val called = word(i + 2) == "("
            type = memberType(instanceMembers(type), i + 1) ?: return ""
            i = if (called) closingDelimiter(i + 2) + 1 else i + 2
        }
        return ""
    }
}
