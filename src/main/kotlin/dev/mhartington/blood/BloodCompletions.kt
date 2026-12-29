package dev.mhartington.blood

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.TokenType

private val containerArity = mapOf("Vec" to 1, "Set" to 1, "Option" to 1, "Map" to 2, "Result" to 2)

/** A per-request snapshot. Keep incomplete expressions local and never consult the index or disk. */
internal class BloodCompletions(source: CharSequence, start: Int) {
    private val words = mutableListOf<String>()
    private val lineSeparators = mutableSetOf<Int>()
    private var caret = 0
    private var lastLineSeparator = -1
    private var editedWord = -1
    private val globals = linkedMapOf<String, Suggestion>()
    private val types = linkedMapOf<String, Suggestion>()
    private val declarationColons = mutableSetOf<Int>()
    private data class StructFields(val entries: List<Suggestion>, val defaults: Set<String>)
    private val fields = mutableMapOf<String, StructFields>()
    private val methods = mutableMapOf<String, MutableList<Suggestion>>()
    private val associated = mutableMapOf<String, MutableList<Suggestion>>()
    private val parameters = mutableMapOf<Int, List<Suggestion>>()
    private val scopes = mutableListOf(mutableMapOf<String, Suggestion>())

    init {
        val lexer = BloodLexer()
        lexer.start(source)
        var canEndValue = false
        while (true) {
            val kind = lexer.tokenType ?: break
            ProgressManager.checkCanceled()
            if (kind == TokenType.WHITE_SPACE && canEndValue) {
                val newline = lexer.tokenText.indexOf('\n')
                if (newline >= 0) {
                    lineSeparators.add(words.size)
                    if (lexer.tokenStart + newline < start) lastLineSeparator = words.size
                }
            } else if (kind != TokenType.WHITE_SPACE && !BloodTokenTypes.COMMENTS.contains(kind)) {
                if (lexer.tokenStart == start) editedWord = words.size
                val text = lexer.tokenText
                canEndValue = when (kind) {
                    BloodTokenTypes.COLON, BloodTokenTypes.DOT -> false
                    BloodTokenTypes.OPERATOR -> text == "?"
                    BloodTokenTypes.KEYWORD -> text == "true" || text == "false" || text == "self"
                    else -> true
                }
                // Opaque literals cannot introduce declarations. Interpolation holes still contain real code.
                when {
                    BloodTokenTypes.STRINGS.contains(kind) -> words.add("\"")
                    kind == BloodTokenTypes.INTERPOLATION_END -> words.add("end-hole")
                    text == ">>" -> words.addAll(listOf(">", ">"))
                    else -> words.add(text)
                }
                if (lexer.tokenEnd <= start) caret = words.size
            }
            lexer.advance()
        }
    }

    private fun word(i: Int) = words.getOrNull(i).orEmpty()
    private fun base(type: String) = type.substringBefore('<').substringAfterLast('.')
    private fun binding(name: String) = scopes.asReversed().firstNotNullOfOrNull { it[name] }

    fun suggestions(allowFill: Boolean): List<Suggestion> {
        for (i in words.indices) {
            when (word(i)) {
                "struct", "enum", "type" -> {
                    // Unlike struct and enum, type can also be an ordinary name.
                    if (word(i) == "type" && (i + 1 in lineSeparators || word(i + 2) != "=")) continue
                    val name = word(i + 1)
                    val initial = name.firstOrNull() ?: continue
                    if (name in BloodWords.RESERVED || (!initial.isLetter() && initial != '_')) continue
                    types[name] = Suggestion(name, word(i))
                    if (word(i) == "struct" && word(i + 2) == "{") {
                        val defaults = mutableSetOf<String>()
                        fields[name] = StructFields(declarations(i + 3, defaults), defaults)
                    }
                }
                "fn" -> readFunction(i)
            }
        }
        for (i in 0 until caret) {
            when (word(i)) {
                "{" -> {
                    val scope = parameters[i].orEmpty().associateByTo(mutableMapOf()) { it.name }
                    // for element in [mut] collection {
                    val loop = i - if (word(i - 2) == "mut") 5 else 4
                    if (word(loop) == "for" && word(loop + 2) == "in") {
                        val type = binding(word(i - 1))?.type.orEmpty()
                        val element = if (base(type) in setOf("Vec", "Set")) type.substringAfter('<', "").removeSuffix(">") else ""
                        val name = word(loop + 1)
                        scope[name] = Suggestion(name, element)
                    }
                    scopes.add(scope)
                }
                "}" -> if (scopes.size > 1) scopes.removeLast()
                "let", "const" -> if (i + 1 < caret) {
                    val name = word(i + 1)
                    val type = when (word(i + 2)) {
                        ":" -> typeAt(i + 3)
                        "=" -> inferredType(i + 3)
                        else -> ""
                    }
                    scopes.last()[name] = Suggestion(name, type)
                }
            }
        }
        if (word(caret - 1) == ".") return members(caret - 2)
        if (isVisibilityModifier(caret - 1)) {
            return listOf(
                "fn", "struct", "enum", "const", "type", "trait", "service", "layer", "bundle",
                "linear", "extern", "shareable", "impl",
            ).map { Suggestion(it) }
        }
        if (expectsType()) {
            val builtins = BloodWords.SCALARS + BloodWords.GENERIC_PRIMITIVES + containerArity.keys
            return types.values + (builtins - types.keys).map { Suggestion(it) }
        }
        initializerFields(allowFill)?.let { return it }
        val names = scopes.asReversed().flatMap { it.values } + globals.values + types.values
        val keywords = BloodWords.RESERVED + BloodWords.SCALARS + BloodMembers.instances.keys +
            setOf("pub", "in", "is", "needs", "fails", "provide", "try", "catch", "fail", "defer")
        return (names + keywords.map { Suggestion(it) }).distinctBy { it.name }.filter { it.name.isNotEmpty() }
    }

    private fun isVisibilityModifier(i: Int): Boolean {
        if (word(i) != "priv" && word(i) != "pub") return false
        val previous = word(i - 1)
        val startsItem = i == 0 || i in lineSeparators || previous in listOf("}", ";", ")") || previous.startsWith("@")
        return startsItem && enclosingDelimiter() < 0
    }

    private fun expectsType(): Boolean {
        val before = if (word(caret - 1) == "view") caret - 2 else caret - 1
        if (startsAnnotation(before)) return true
        return when (word(before)) {
            "<" -> isContainer(before - 1, 1)
            "," -> followsTypeArgument(before)
            else -> lastLineSeparator == caret && followsTypeArgument(caret)
        }
    }

    private fun startsAnnotation(i: Int): Boolean {
        if (word(i) == "->") return true
        if (word(i) != ":") return false
        if (i in declarationColons || word(i - 2) == "let" || word(i - 2) == "const") return true
        return word(i - 1) == ")" && word(enclosingDelimiter(i - 1) - 1) == "let"
    }

    private fun isContainer(i: Int, argument: Int): Boolean {
        val name = word(i)
        if ((containerArity[name] ?: 0) < argument) return false
        // A binding called Vec can be compared as a value, but cannot shadow a type annotation.
        if (startsAnnotation(i - 1)) return true
        if (word(i - 1) == ".") return word(i - 2) == "std" && binding("std") == null
        return binding(name) == null && name !in globals
    }

    // Walk back over the first argument, including nested types in Map<Option<Vec<T>>, ...>.
    private fun followsTypeArgument(separator: Int): Boolean {
        var depth = 0
        for (i in separator - 1 downTo 0) {
            when (word(i)) {
                ">" -> depth++
                "<" -> {
                    if (depth == 0) return isContainer(i - 1, 2)
                    depth--
                }
                "=", ":" -> return false
                ";", "," -> if (depth == 0) return false
                else -> {
                    depth -= nestingChange(i)
                    if (depth < 0) return false
                }
            }
        }
        return false
    }

    private fun nestingChange(i: Int) = when (word(i)) {
        "{", "(", "[", "\${" -> 1
        "}", ")", "]", "end-hole" -> -1
        else -> 0
    }

    /** Visit only direct children, including in incomplete lists and nested field defaults. */
    private inline fun forEachTopLevel(from: Int, visit: (Int) -> Unit): Int {
        var depth = 0
        for (i in from until words.size) {
            val change = nestingChange(i)
            if (depth == 0) {
                if (change < 0 || word(i) == ";" || (word(i) == "fn" && word(i + 1) != "(")) return i
                visit(i)
            }
            depth += change
        }
        return words.size
    }

    private fun enclosingDelimiter(end: Int = caret): Int {
        var depth = 0
        var open = end - 1
        while (open >= 0) {
            depth -= nestingChange(open)
            if (depth < 0) break
            open--
        }
        return open
    }

    /** Null means ordinary completion. An empty list means all fields are already present. */
    private fun initializerFields(allowFill: Boolean): List<Suggestion>? {
        if (word(caret - 1) != "{" && word(caret - 1) != "," && lastLineSeparator != caret) return null
        val open = enclosingDelimiter()
        if (word(open) != "{" || open in parameters) return null
        val declared = fields[word(open - 1)] ?: return null
        // A bare type name can also end a condition, a signature or a declaration.
        when (word(open - 2)) {
            "", "{", "[", "(", "\${", ",", ":", "=", "=>", ";", "return", "fail", "move", "try" -> Unit
            else -> if (open - 1 !in lineSeparators) return null
        }
        val used = mutableSetOf<String>()
        var update = false
        var typeEnd = -1
        val close = forEachTopLevel(open + 1) { i ->
            if (i < typeEnd) return@forEachTopLevel
            // In Result<T, E>.Ok(...) the comma belongs to the type arguments.
            if (word(i) == "<") {
                val end = typeArgumentsEnd(i)
                if (word(end - 1) == ">" && word(end) in listOf(".", "(", "{")) {
                    if (caret in i until end) return null
                    typeEnd = end
                }
            }
            val startsField = i == open + 1 || word(i - 1) == "," || i in lineSeparators
            if (startsField && word(i) == "..") update = true
            if (startsField && i != editedWord) used.add(word(i))
        }
        val after = word(close + 1)
        if (word(close) == "}" && (after == "=>" || (after == "if" && close + 1 !in lineSeparators))) {
            return null // Struct pattern in a match arm.
        }
        val remaining = declared.entries.filterNot { it.name in used }.map { it.copy(initializerField = true) }
        // Don't let Tab replace an existing identifier or leave its value behind.
        if (!allowFill || update || word(caret) == ":" || (caret == editedWord && word(caret) !in listOf(",", "}"))) {
            return remaining
        }
        val required = remaining.map { it.name }.filterNot { it in declared.defaults }
        if (required.isEmpty()) return remaining
        return remaining + Suggestion("Fill required fields", fillFields = required)
    }

    // Walk back over complete calls, then resolve each field or call from left to right.
    private fun members(end: Int): List<Suggestion> {
        val chain = ArrayDeque<Int>()
        var root = end
        while (true) {
            if (word(root) == ")") {
                val open = enclosingDelimiter(root)
                if (word(open) != "(" || closingDelimiter(open) != root) return emptyList()
                root = open - 1
            }
            if (word(root - 1) != ".") break
            chain.addFirst(root)
            root -= 2
        }
        var candidates = when {
            word(root) == "]" -> {
                val open = enclosingDelimiter(root)
                if (word(open - 2) == "." || elementIndexClose(open) != root) return emptyList()
                instanceMembers(indexedType(open - 1))
            }
            word(root + 1) == "(" -> {
                if (binding(word(root)) != null) return emptyList()
                instanceMembers(globals[word(root)]?.type.orEmpty())
            }
            word(root) == "std" && binding("std") == null && chain.isNotEmpty() -> {
                val owner = chain.removeFirst()
                if (word(owner + 1) == "(") return emptyList()
                BloodMembers.constructors[word(owner)].orEmpty()
            }
            else -> binding(word(root))?.let { instanceMembers(it.type) } ?: staticMembers(word(root))
        }
        for (i in chain) {
            val called = word(i + 1) == "("
            val member = candidates.find { it.name == word(i) && (it.args != null) == called } ?: return emptyList()
            candidates = instanceMembers(member.type)
        }
        return candidates
    }

    private fun instanceMembers(type: String): List<Suggestion> {
        if (!isLocalOrStandard(type)) return emptyList()
        val owner = base(type)
        val values = fields[owner]?.entries ?: BloodMembers.instanceMethods(owner, type)
        return values + methods[owner].orEmpty()
    }

    private fun staticMembers(owner: String) =
        BloodMembers.constructors[owner].orEmpty() + associated[owner].orEmpty()

    private fun elementIndexClose(open: Int): Int {
        if (word(open) != "[" || open in lineSeparators) return -1
        return closingDelimiter(open, index = true)
    }

    private fun closingDelimiter(open: Int, index: Boolean = false): Int {
        val expected = ArrayDeque<String>()
        for (i in open + 1 until caret) {
            when (val token = word(i)) {
                "[" -> expected.addLast("]")
                "(" -> expected.addLast(")")
                "{" -> expected.addLast("}")
                "\${" -> expected.addLast("end-hole")
                "]", ")", "}", "end-hole" -> {
                    if (expected.isEmpty()) {
                        val valid = if (index) token == "]" && i > open + 1 else token == ")"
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

    private fun inferredType(i: Int): String = when {
        word(i) == "\"" -> "str"
        word(i + 1) == "[" && i + 1 !in lineSeparators -> {
            val close = elementIndexClose(i + 1)
            if (close >= 0 && (close + 1 in lineSeparators || word(close + 1) in listOf(";", "}", ""))) {
                indexedType(i)
            } else ""
        }
        word(i + 1) == "(" -> globals[word(i)]?.type.orEmpty()
        word(i + 1) == "{" && word(i) in fields -> word(i)
        word(i + 1) == "." -> staticMembers(word(i)).find { it.name == word(i + 2) }?.type.orEmpty()
        else -> binding(word(i))?.type.orEmpty()
    }

    private fun readFunction(i: Int) {
        val name = word(i + 1)
        val method = word(i + 2) == "."
        val open = i + if (method) 4 else 2
        if (word(open) != "(") return
        val args = declarations(open + 1)
        var j = open + 1
        while (j < words.size && word(j) != ")" && !endsDeclaration(word(j))) j++
        if (word(j) != ")") return
        val type = if (word(j + 1) == "->") typeAt(j + 2) else ""
        fun signature(params: List<Suggestion>) = params.joinToString { "${it.name}: ${it.type}" }
        if (method) {
            val member = word(i + 3)
            associated.getOrPut(name) { mutableListOf() }.add(Suggestion(member, type, signature(args)))
            // Blood's dot call supplies the first argument when it matches the owner.
            if (base(args.firstOrNull()?.type.orEmpty()) == name) {
                methods.getOrPut(name) { mutableListOf() }.add(Suggestion(member, type, signature(args.drop(1))))
            }
        } else {
            globals[name] = Suggestion(name, type, signature(args))
        }
        while (j < words.size && word(j) != "fn" && word(j) != ";" && word(j) != "}") {
            if (word(j) == "{") {
                if (word(j - 1) !in listOf("needs", "fails")) {
                    parameters[j] = args
                    return
                }
                while (j < words.size && word(j) != "}") j++
            }
            j++
        }
    }

    private fun endsDeclaration(token: String) = token == "{" || token == "fn" || token == ";"

    private fun declarations(from: Int, defaults: MutableSet<String>? = null): List<Suggestion> = buildList {
        forEachTopLevel(from) { i ->
            if (word(i + 1) == ":") {
                declarationColons.add(i + 1)
                add(Suggestion(word(i), typeAt(i + 2)))
            } else if (word(i) == "=" && isNotEmpty()) {
                // Only a direct child marks a default, even for types like [u64; 2].
                defaults?.add(last().name)
            }
        }
    }

    private fun typeAt(from: Int): String {
        val first = if (word(from) == "view") from + 1 else from
        if (first >= words.size) return ""
        var i = first + 1
        while (word(i) == "." && i + 1 < words.size) i += 2
        if (word(i) == "<") i = typeArgumentsEnd(i)
        return words.subList(first, i).joinToString("") {
            when (it) {
                ",", "view" -> "$it "
                else -> it
            }
        }
    }

    private fun typeArgumentsEnd(open: Int): Int {
        var i = open
        var depth = 0
        do {
            when (word(i)) {
                "<" -> depth++
                ">" -> depth--
                "{", "}", ")", "fn", "let", ":" -> break
            }
            i++
        } while (depth > 0 && i < words.size)
        return i
    }
}
