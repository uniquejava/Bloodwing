package io.github.uniquejava.bloodwing.ide.completion

import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.BloodVariant
import io.github.uniquejava.bloodwing.lang.analysis.effectClauses
import io.github.uniquejava.bloodwing.lang.analysis.remainingVariants
import io.github.uniquejava.bloodwing.lang.analysis.startsArm
import io.github.uniquejava.bloodwing.lang.resolve.BloodScope
import io.github.uniquejava.bloodwing.lang.std.BloodMembers
import io.github.uniquejava.bloodwing.lang.std.BloodStd
import io.github.uniquejava.bloodwing.lang.syntax.BloodWords

internal sealed interface Snippet {
    data object Attribute : Snippet
    data object Variant : Snippet
    data class RecordVariant(val reuseFields: Boolean) : Snippet
    data object EffectKeyword : Snippet
    data object EffectValue : Snippet
    data object Main : Snippet
}

internal enum class Output(val beforeMessage: String, val afterMessage: String) : Snippet {
    LINE("std.sys.Stdio.write_out(\"", "\\n\")?"),
    TEXT("std.sys.Stdio.write_out(\"", "\")?"),
    ERROR("std.sys.Stdio.eprintln(\"", "\")"),
}

internal data class Suggestion(
    val name: String,
    val type: String = "",
    val args: String? = null,
    val initializerField: Boolean = false,
    val fillFields: List<String> = emptyList(),
    val snippet: Snippet? = null,
)

private val containerArity = mapOf("Vec" to 1, "Set" to 1, "Option" to 1, "Map" to 2, "Result" to 2)
private val outputs = listOf(
    Suggestion("sout", snippet = Output.LINE),
    Suggestion("soutn", snippet = Output.TEXT),
    Suggestion("serr", snippet = Output.ERROR),
    Suggestion("p", snippet = Output.LINE),
)

internal class BloodCompletions(
    private val file: BloodAnalysis,
    siblingDeclarations: (namespace: String) -> List<BloodDeclaration>,
    private val start: Int,
) {
    private val caret = file.wordAt(start)
    private val editedWord = if (file.startsAt(caret, start)) caret else -1
    private val next = if (caret == editedWord && word(caret).firstOrNull()?.isLetter() == true) caret + 1 else caret
    private val startsLine = file.startsLine(caret, start)
    private val inSignature = caret in file.signatures
    private val scope = BloodScope(file, siblingDeclarations, caret, startsLine)

    private fun word(i: Int) = file.word(i)
    private fun BloodSymbol.suggestion(): Suggestion {
        // Built-in completions have always included failure rows next to the return type.
        val detail = if (arity == null && effects.isNotEmpty()) "$type $effects".trimStart() else type
        return Suggestion(name, detail, args?.joinToString())
    }
    private fun BloodDeclaration.suggestion() = Suggestion(name, kind.name.lowercase())

    fun suggestions(hasPrefix: Boolean, autoPopup: Boolean): List<Suggestion> {
        val open = file.enclosingDelimiter(caret)
        // The lexer keeps @ and the attribute name together. IDEA replaces only the name.
        val previous = word(caret - 1)
        if (previous.startsWith("@") && file.startsAt(caret - 1, start - 1)) {
            return attributes(previous, open)
        }
        if (word(open) == "(" && word(open - 1) == "@derive" && startsItem(open - 1) &&
            file.enclosingDelimiter(open - 1) < 0
        ) {
            deriveTargets(open)?.let { return it }
        }
        if (startsVariableName(caret)) return emptyList()
        scope.scanBindings()
        val types = scope.namespace.types
        val clause = if (word(open) == "{" && open in file.effectBraces) word(open - 1) else null
        if (previous == ".") return dotChoices(open, clause)
        if (clause != null) return listOf(Suggestion("std", "namespace")) + effects(clause)
        val addBraces = inSignature && !hasEffectList(next)
        if (addBraces && previous in effectClauses) {
            return effects(previous).map { it.copy(snippet = Snippet.EffectValue) }
        }
        if (autoPopup && !hasPrefix) {
            return if (previous == "{") initializerFields(allowFill = true).orEmpty() else emptyList()
        }
        if ((previous == "priv" || previous == "pub") && open < 0 && startsItem(caret - 1)) {
            return listOf(
                "fn", "struct", "enum", "const", "type", "trait", "service", "layer", "bundle",
                "linear", "extern", "shareable", "impl",
            ).map { Suggestion(it) }
        }
        if (expectsType()) {
            val builtins = BloodWords.SCALARS + BloodWords.GENERIC_PRIMITIVES + containerArity.keys
            return types.values.map { it.suggestion() } + (builtins - types.keys).map { Suggestion(it) }
        }
        declarationModifiers(open, previous)?.let { return it }
        initializerFields(allowFill = !hasPrefix)?.let { return it }
        val names = (scope.values() + scope.namespace.globals.values).map { it.suggestion() } +
            types.values.map { it.suggestion() }
        val keywords = BloodWords.RESERVED - "_" + BloodWords.SCALARS + BloodMembers.instances.keys +
            setOf("std", "pub", "in", "is", "needs", "fails", "provide", "try", "catch", "fail", "defer")
        val items = names + keywords.map { name ->
            val expand = addBraces && name in effectClauses
            Suggestion(name, snippet = if (expand) Snippet.EffectKeyword else null)
        }
        val ordinary = items.distinctBy { it.name }.filter { it.name.isNotEmpty() }
        if (caret != editedWord) return ordinary
        // The popup starts with the first character. IDEA filters these candidates as the user types.
        if (open < 0) {
            if (!"main".startsWith(word(caret)) || !canStartEntry()) return ordinary
            return ordinary.filterNot { it.name == "main" } + Suggestion("main", snippet = Snippet.Main)
        }
        if (word(open) != "{" || scope.binding("std") != null) return ordinary
        if (previous !in listOf("{", ";", "=>") && !startsLine) return ordinary
        if (caret + 1 !in file.lineSeparators && word(caret + 1) !in listOf("", "}", ";", ",")) return ordinary
        if (declarationKeyword(open) != null) return ordinary
        return ordinary + outputs.filter { output ->
            output.name.startsWith(word(caret)) && names.none { it.name == output.name }
        }
    }

    private fun attributes(token: String, open: Int): List<Suggestion> {
        if (token.startsWith("@#") || '.' in token || !startsItem(caret - 1)) return emptyList()
        val inline = Suggestion("inline", "attribute", snippet = Snippet.Attribute)
        if (open >= 0) return when (declarationKeyword(open)) {
            "impl", "layer" -> listOf(inline)
            else -> emptyList()
        }
        val derive = Suggestion("derive", "attribute", "…", snippet = Snippet.Attribute)
        val head = if (word(caret) == "pub" || word(caret) == "priv") caret + 1 else caret
        return when (word(head)) {
            "struct", "enum" -> listOf(derive)
            "fn" -> listOf(inline)
            "test", "prop" -> emptyList()
            else -> listOf(derive, inline)
        }
    }

    private fun deriveTargets(open: Int): List<Suggestion>? {
        fun startsTarget(i: Int) = i == open + 1 || word(i - 1) == "," || i in file.lineSeparators

        val qualified = word(caret - 1) == "."
        val entry = if (qualified) caret - 2 else caret
        val editing = if (qualified) entry else editedWord
        val used = mutableSetOf<String>()
        // A missing ')' must not extend the list into the next declaration.
        for (i in open + 1 until file.words.size) {
            val name = word(i)
            if (name == ")" || name in BloodWords.RESERVED || i in file.declarationHeads || name.startsWith("@")) {
                if (i < caret) return null
                break
            }
            if (i == editing || !startsTarget(i)) continue
            if (word(i + 1) != ".") used.add(name)
            else if (name == "std") used.add(word(i + 2))
        }
        if (!startsTarget(entry) || (qualified && word(entry) != "std")) return emptyList()
        val names = if (qualified) BloodStd.stdDerives else BloodStd.preludeDerives
        val choices = names.filterNot { it in used }.map { Suggestion(it, snippet = Snippet.Attribute) }
        return if (qualified) choices else choices + Suggestion("std", "namespace", snippet = Snippet.Attribute)
    }

    private fun dotChoices(open: Int, clause: String?): List<Suggestion> {
        fun variants(type: String, choices: List<BloodVariant> = scope.namespace.variants(type)): List<Suggestion> {
            val existingFields = hasNamedPayload()
            return choices.map { variant ->
                val args = variant.fields.joinToString {
                    if (variant.positional) it.declaredType else "${it.name}: ${it.declaredType}"
                }.ifEmpty { null }
                val named = !variant.positional && variant.fields.isNotEmpty() && existingFields
                val snippet = if (variant.requiresBraces || named) Snippet.RecordVariant(named) else Snippet.Variant
                Suggestion(variant.name, type, args, snippet = snippet)
            }
        }
        val before = caret - 2
        val expected = when {
            word(before) == "return" -> file.returnType(open)
            word(before) == "=" -> scope.initializerType
            word(before) == ":" -> initializerFieldDeclarations(open)?.singleOrNull { it.name == word(before - 1) }?.type
            before in file.patternTests -> scope.patternSubjectType(before)
            else -> {
                // On a new line, .Some starts a value but .get_cloned continues the previous expression.
                val members = scope.members(before, clause).map { it.suggestion() }
                if (file.startsArm(open, caret - 1)) {
                    val declaration = scope.matchSubjectType(open)?.let { scope.namespace.types[it] }
                    if (declaration != null && declaration.variants.isNotEmpty()) {
                        if (next > caret && word(caret).first().isLowerCase() && members.isNotEmpty()) return members
                        return variants(declaration.name, file.remainingVariants(open, caret - 1, declaration))
                    }
                }
                val type = tailType(open) ?: return members
                val choices = variants(type)
                if (choices.isEmpty()) return members
                if (next > caret && word(caret).first().isUpperCase()) return choices
                return choices + members.filterNot { it.name.firstOrNull()?.isUpperCase() == true }
            }
        }
        return variants(expected.orEmpty())
    }

    private fun hasNamedPayload(): Boolean {
        if (word(next) != "{") return false
        // In "if s is .Paid { ... }" the block belongs to the condition.
        if (caret - 2 !in file.patternTests || file.controlHead(next) !in BloodWords.CONDITION_HEADS) return true
        val close = file.forEachTopLevel(next + 1) {}
        return word(close + 1) in listOf("{", "&&", "||")
    }

    private fun tailType(open: Int): String? {
        val function = file.functionBodies[open] ?: return null
        val dot = caret - 1
        if (dot != open + 1 && dot !in file.lineSeparators && word(dot - 1) != ";") return null
        val end = if (word(next) in listOf("(", "{")) file.forEachTopLevel(next + 1) {} + 1 else next
        return function.type.takeIf { word(end) == "}" || word(end) == "" }
    }

    // A header can include type parameters, a qualified layer name or a default service provider.
    private fun declarationKeyword(open: Int): String? {
        if (word(open) != "{" || open in file.functionBodies) return null
        var i = open - 1
        while (i >= 0) {
            if (i in file.declarationHeads) return word(i)
            when (word(i)) {
                "}" -> {
                    i = file.enclosingDelimiter(i)
                    if (i !in file.effectBraces) break
                }
                "{", ";", "fn", "test" -> break
            }
            i--
        }
        return null
    }

    private fun canStartEntry(): Boolean {
        if (inSignature || (caret != 0 && !startsLine && word(caret - 1) != ";")) return false
        if (caret != file.words.lastIndex && caret + 1 !in file.lineSeparators) return false
        if (word(caret - 1) == "," || word(caret + 1) in listOf("{", ">")) return false
        // Check both sides, including unfinished declarations that readFunction cannot index yet.
        return file.words.indices.none { i ->
            word(i) == "fn" && (word(i + 1) == "main" || word(i + 1) == "r#main") &&
                word(i + 2) != "." && file.enclosingDelimiter(i) < 0
        }
    }

    private fun effects(clause: String): List<Suggestion> {
        val builtins = if (clause == "fails") BloodStd.errors else BloodStd.services
        val local = if (clause == "fails") scope.namespace.types.values else scope.namespace.effects
        return builtins.map { it.suggestion() } + local.map { it.suggestion() }
    }

    // When inserting a clause before the function body, leave the body's braces alone.
    private fun hasEffectList(next: Int): Boolean {
        if (word(next) != "{") return false
        val close = file.forEachTopLevel(next + 1) {}
        return word(close) == "}" && word(close + 1) in listOf("{", "fails", "requires", "ensures", ";")
    }

    private fun startsItem(i: Int): Boolean {
        val previous = word(i - 1)
        return i == 0 || i in file.lineSeparators || previous in listOf("{", "}", ";", ")") || previous.startsWith("@")
    }

    private fun startsPattern(i: Int) = word(i - 1) == "let" || word(i - 1) == "for" ||
        (word(i - 1) == "assert" && word(i - 2) == "let")

    private fun startsVariableName(i: Int) = word(i - 1) == "const" || startsPattern(i)

    // Null leaves completion to the surrounding expression. An empty list means only a new name fits.
    private fun declarationModifiers(open: Int, previous: String): List<Suggestion>? {
        val modifiers = when {
            word(open) == "(" && (startsPattern(open) || word(open - 1) == "loop") -> emptyList()
            open in file.parameterLists -> listOf("mut", "move")
            declarationKeyword(open) == "struct" -> listOf("pub", "priv")
            else -> return null
        }
        // In a default value, "move" can introduce an expression instead of a parameter.
        val bindingStart = if (previous in modifiers) caret - 1 else caret
        if (!startsBinding(open, bindingStart)) return null
        return if (bindingStart == caret) modifiers.map { Suggestion(it) } else emptyList()
    }

    private fun startsBinding(open: Int, first: Int): Boolean {
        val newline = if (first == caret) startsLine else first in file.lineSeparators
        if (first == open + 1 || newline) return true
        return when (val before = word(first - 1)) {
            "," -> true
            ")" -> word(file.enclosingDelimiter(first - 1) - 1).startsWith("@")
            ">" -> file.followsGenericType(open, first)
            else -> before.startsWith("@")
        }
    }

    private fun expectsType(): Boolean {
        val before = if (word(caret - 1) == "view") caret - 2 else caret - 1
        if (startsAnnotation(before)) return true
        return when (word(before)) {
            "<" -> followsTypeArgument(before + 1, 1)
            "," -> followsTypeArgument(before)
            else -> startsLine && followsTypeArgument(caret)
        }
    }

    private fun startsAnnotation(i: Int): Boolean {
        if (word(i) == "->") return true
        if (word(i) != ":") return false
        if (i in file.declarationColons || startsVariableName(i - 1)) return true
        if (word(i - 1) == ")") return startsPattern(file.enclosingDelimiter(i - 1))
        // Generic structs aren't indexed for field lookup, but their fields still declare types.
        val open = file.enclosingDelimiter(i)
        return (word(open) == "(" && word(open - 1) == "loop") || declarationKeyword(open) == "struct"
    }

    private fun acceptsTypeArgument(i: Int, argument: Int): Boolean {
        val name = word(i)
        if (startsAnnotation(i - 1) || file.expressionTypeEnd(i + 1) >= caret) return true
        if ((containerArity[name] ?: 0) < argument) return false
        if (word(i - 1) == ".") return word(i - 2) == "std" && scope.binding("std") == null
        return scope.binding(name) == null && name !in scope.namespace.globals
    }

    // An inner type can be unknown even when the enclosing annotation is clear.
    private fun followsTypeArgument(separator: Int, position: Int = 2): Boolean {
        var depth = 0
        var argument = position
        for (i in separator - 1 downTo 0) {
            when (word(i)) {
                ">" -> depth++
                "<" -> {
                    if (depth > 0) depth--
                    else {
                        if (acceptsTypeArgument(i - 1, argument)) return true
                        argument = 1
                    }
                }
                "=", ":" -> return false
                ";" -> if (depth == 0) return false
                "," -> if (depth == 0) argument++
                else -> {
                    depth -= file.nestingChange(i)
                    if (depth < 0) return false
                }
            }
        }
        return false
    }

    private fun initializerFieldDeclarations(open: Int): List<BloodSymbol>? {
        if (word(open) != "{" || open in file.functionBodies) return null
        val declared = scope.namespace.fields[word(open - 1)] ?: return null
        // A bare type name can also end a condition, a signature or a declaration.
        when (val before = word(open - 2)) {
            "", "[", "(", "\${", ":", "=", "=>", ";", "return", "fail", "move", "try" -> Unit
            else -> {
                if (before != "{" && before != "," && open - 1 !in file.lineSeparators) return null
                // While typing the pattern, the arm's arrow doesn't exist yet.
                val parent = file.enclosingDelimiter(open)
                if (word(parent) == "{" && file.controlHead(parent) in listOf("match", "catch")) return null
            }
        }
        return declared
    }

    /** Null means ordinary completion. An empty list means all fields are already present. */
    private fun initializerFields(allowFill: Boolean): List<Suggestion>? {
        if (word(caret - 1) != "{" && word(caret - 1) != "," && !startsLine) return null
        val open = file.enclosingDelimiter(caret)
        val declared = initializerFieldDeclarations(open) ?: return null
        val used = mutableSetOf<String>()
        var update = false
        var typeEnd = -1
        val close = file.forEachTopLevel(open + 1) { i ->
            if (i < typeEnd) return@forEachTopLevel
            typeEnd = file.expressionTypeEnd(i)
            if (caret in i until typeEnd) return null
            val startsField = i == open + 1 || word(i - 1) == "," || i in file.lineSeparators
            if (startsField && word(i) == "..") update = true
            if (startsField && i != editedWord) used.add(word(i))
        }
        val after = word(close + 1)
        if (word(close) == "}" && (after == "=>" || (after == "if" && close + 1 !in file.lineSeparators))) {
            return null // Struct pattern in a match arm.
        }
        val remaining = declared.filterNot { it.name in used }
        val choices = remaining.map { it.suggestion().copy(initializerField = true) }
        // Don't let Tab replace an existing identifier or leave its value behind.
        if (!allowFill || update || word(caret) == ":" || (caret == editedWord && word(caret) !in listOf(",", "}"))) {
            return choices
        }
        val required = remaining.filterNot { it.hasDefault }.map { it.name }
        if (required.isEmpty()) return choices
        return choices + Suggestion("Fill required fields", fillFields = required)
    }
}
