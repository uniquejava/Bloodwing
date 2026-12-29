package dev.mhartington.blood

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.TokenType

private val unresolved = Regex("""\b[TKVE_]\b""")
private val numericLiteral = Regex("""(0[xX][0-9a-fA-F_]+|0[bB][01_]+|0[oO][0-7_]+|[0-9][0-9_]*(?:\.[0-9_]+)?(?:[eE][+-]?[0-9_]+)?)([uif](?:8|16|32|64))?""")
private val containerArity = mapOf("Vec" to 1, "Set" to 1, "Option" to 1, "Map" to 2, "Result" to 2)
private val effectClauses = setOf("needs", "fails")
private val declarationKeywords = setOf("struct", "enum", "service", "layer", "trait", "bundle", "impl", "requires", "ensures")
private val entryPoints = listOf(Suggestion("main", snippet = Snippet.Main), Suggestion("hw", snippet = Snippet.HelloWorld))
private val outputs = listOf(
    Suggestion("sout", snippet = Output.LINE),
    Suggestion("soutn", snippet = Output.TEXT),
    Suggestion("serr", snippet = Output.ERROR),
    Suggestion("p", snippet = Output.LINE),
)

/** A per-request snapshot. Keep incomplete expressions local and never consult the index or disk. */
internal class BloodCompletions(source: CharSequence, start: Int) {
    private val words = mutableListOf<String>()
    private val bindingEnds = mutableMapOf<Int, Int>()
    private val stringEnds = mutableMapOf<Int, Int>()
    private val lineSeparators = mutableSetOf<Int>()
    private var caret = 0
    private var lastLineSeparator = -1
    private var editedWord = -1
    private val globals = linkedMapOf<String, Suggestion>()
    private val types = linkedMapOf<String, Suggestion>()
    private val effectBraces = mutableSetOf<Int>()
    private val declarationHeads = mutableSetOf<Int>()
    private val serviceDeclarations = mutableSetOf<Int>()
    private var inSignature = false
    private val declarationColons = mutableSetOf<Int>()
    private data class StructFields(val entries: List<Suggestion>, val defaults: Set<String>)
    private val fields = mutableMapOf<String, StructFields>()
    private val methods = mutableMapOf<String, MutableList<Suggestion>>()
    private val membersByType = mutableMapOf<String, List<Suggestion>>()
    private val associated = mutableMapOf<String, MutableList<Suggestion>>()
    private val parameters = mutableMapOf<Int, List<Suggestion>>()
    private val scopes = mutableListOf(mutableMapOf<String, Suggestion>())

    init {
        val lexer = BloodLexer()
        lexer.start(source)
        val strings = ArrayDeque<Int>()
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
                if (kind == BloodTokenTypes.KEYWORD) {
                    if (text in declarationKeywords) declarationHeads.add(words.size)
                    when (text) {
                        in effectClauses -> effectBraces.add(words.size + 1)
                        "service", "bundle" -> serviceDeclarations.add(words.size)
                    }
                }
                canEndValue = when (kind) {
                    BloodTokenTypes.COLON, BloodTokenTypes.DOT -> false
                    BloodTokenTypes.OPERATOR -> text == "?"
                    BloodTokenTypes.KEYWORD -> text == "true" || text == "false" || text == "self"
                    else -> true
                }
                if (words.lastOrNull() == "let" && text !in BloodWords.RESERVED &&
                    (text.first().isLetter() || text.first() == '_')
                ) bindingEnds[words.size] = lexer.tokenEnd
                when (kind) {
                    BloodTokenTypes.STRING_START -> strings.addLast(if (text.startsWith('"')) words.size else -1)
                    BloodTokenTypes.STRING_END -> {
                        val open = strings.removeLast()
                        if (open >= 0) stringEnds[open] = words.size
                    }
                    BloodTokenTypes.STRING -> if (strings.isEmpty() && text.startsWith('r')) {
                        val quote = text.indexOf('"')
                        if (quote > 0 && text.length > quote * 2 && text.endsWith("\"" + "#".repeat(quote - 1))) {
                            stringEnds[words.size] = words.size
                        }
                    }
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

    fun collectTypeHints(emit: (Int, String) -> Unit) {
        if (bindingEnds.isNotEmpty()) readBindings(emit)
    }

    private fun readBindings(emit: ((Int, String) -> Unit)? = null) {
        for (i in words.indices) {
            ProgressManager.checkCanceled()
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
            ProgressManager.checkCanceled()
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
                    if (emit != null && word(i + 2) == "=" && type.isNotEmpty() && !unresolved.containsMatchIn(type)) {
                        bindingEnds[i + 1]?.let { emit(it, type) }
                    }
                }
            }
        }
    }

    fun suggestions(allowFill: Boolean, effectsOnly: Boolean = false): List<Suggestion> {
        readBindings()
        val open = enclosingDelimiter()
        val clause = if (word(open) == "{" && open in effectBraces) word(open - 1) else null
        if (word(caret - 1) == ".") return members(caret - 2, clause)
        if (clause != null) return listOf(Suggestion("std", "namespace")) + effects(clause)
        val previous = word(caret - 1)
        val next = if (caret == editedWord && word(caret).firstOrNull()?.isLetter() == true) caret + 1 else caret
        val addBraces = inSignature && !hasEffectList(next)
        if (addBraces && previous in effectClauses) {
            return effects(previous).map { it.copy(snippet = Snippet.EffectValue) }
        }
        if (effectsOnly) return emptyList()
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
            setOf("std", "pub", "in", "is", "needs", "fails", "provide", "try", "catch", "fail", "defer")
        val items = names + keywords.map { name ->
            val expand = addBraces && name in effectClauses
            Suggestion(name, snippet = if (expand) Snippet.EffectKeyword else null)
        }
        val ordinary = items.distinctBy { it.name }.filter { it.name.isNotEmpty() }
        if (caret != editedWord) return ordinary
        // The popup starts with the first character. IDEA filters these candidates as the user types.
        if (open < 0) {
            val entry = entryPoints.firstOrNull { it.name.startsWith(word(caret)) } ?: return ordinary
            if (!canStartEntry() || (entry.name == "hw" && entry.name in globals)) return ordinary
            return ordinary.filterNot { it.name == entry.name } + entry
        }
        if (word(open) != "{" || binding("std") != null) return ordinary
        if (previous !in listOf("{", ";", "=>") && lastLineSeparator != caret) return ordinary
        if (caret + 1 !in lineSeparators && word(caret + 1) !in listOf("", "}", ";", ",")) return ordinary
        if (isDeclarationBody(open)) return ordinary
        return ordinary + outputs.filter { output ->
            output.name.startsWith(word(caret)) && names.none { it.name == output.name }
        }
    }

    // A header can include type parameters, a qualified layer name or a default service provider.
    private fun isDeclarationBody(open: Int): Boolean {
        if (open in parameters) return false
        for (i in open - 1 downTo 0) {
            if (i in declarationHeads) return true
            when (word(i)) {
                "{", "}", ";", "fn", "test" -> break
            }
        }
        return false
    }

    private fun canStartEntry(): Boolean {
        if (inSignature || (caret != 0 && lastLineSeparator != caret && word(caret - 1) != ";")) return false
        if (caret != words.lastIndex && caret + 1 !in lineSeparators) return false
        if (word(caret - 1) == "," || word(caret + 1) in listOf("{", ">")) return false
        // Check both sides, including unfinished declarations that readFunction cannot index yet.
        return words.indices.none { i ->
            word(i) == "fn" && (word(i + 1) == "main" || word(i + 1) == "r#main") &&
                word(i + 2) != "." && enclosingDelimiter(i) < 0
        }
    }

    private fun effects(clause: String): List<Suggestion> {
        if (clause == "fails") return BloodStd.errors + types.values
        return BloodStd.services + serviceDeclarations.map { i -> Suggestion(word(i + 1), word(i)) }
    }

    // When inserting a clause before the function body, leave the body's braces alone.
    private fun hasEffectList(next: Int): Boolean {
        if (word(next) != "{") return false
        val close = forEachTopLevel(next + 1) {}
        return word(close) == "}" && word(close + 1) in listOf("{", "fails", "requires", "ensures", ";")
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
    private fun members(end: Int, clause: String?): List<Suggestion> {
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
            word(root) == "std" && binding("std") == null -> {
                val path = StringBuilder("std")
                while (chain.isNotEmpty() && word(chain.first() + 1) != "(") {
                    path.append('.').append(word(chain.removeFirst()))
                }
                BloodStd.members(path.toString(), clause)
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
        return membersByType.getOrPut(type) {
            val owner = base(type)
            val values = fields[owner]?.entries ?: BloodMembers.instanceMethods(owner, type)
            values + methods[owner].orEmpty()
        }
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

    // Resolve the entire initializer. A known prefix alone (e.g. name in name.len()) is insufficient.
    private fun inferredType(start: Int): String {
        var i = start
        val root = word(i)
        val stringEnd = stringEnds[i]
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
            word(i + 1) == "[" && i + 1 !in lineSeparators -> {
                i = elementIndexClose(i + 1) + 1
                if (i == 0) return ""
                indexedType(start)
            }
            local != null -> {
                i++
                local.type
            }
            word(i + 1) == "(" && root in globals -> {
                i = closingDelimiter(i + 1) + 1
                globals.getValue(root).type
            }
            word(i + 1) == "{" && root in fields -> {
                i = closingDelimiter(i + 1) + 1
                root
            }
            root in BloodMembers.constructors && (word(i + 1) == "<" || word(i + 3) == "<") -> {
                // Both Map<K, V>.new() and Map.new<K, V>() are valid.
                val beforeDot = word(i + 1) == "<"
                val open = if (beforeDot) i + 1 else i + 3
                val end = typeArgumentsEnd(open)
                val dot = if (beforeDot) end else i + 1
                val call = if (beforeDot) end + 2 else end
                if (word(end - 1) != ">" || word(dot) != "." || word(call) != "(" ||
                    BloodMembers.constructors.getValue(root).none { it.name == word(dot + 1) }
                ) return ""
                i = closingDelimiter(call) + 1
                root + typeText(open, end)
            }
            word(i + 1) == "." && word(i + 3) == "(" -> {
                val method = staticMembers(root).find { it.name == word(i + 2) } ?: return ""
                i = closingDelimiter(i + 3) + 1
                method.type
            }
            else -> return ""
        }
        while (i > 0 && type.isNotEmpty()) {
            if (word(i) == "?") i++
            if (word(i) != ".") {
                return if (i in lineSeparators || word(i) in listOf(";", "}", "", "end-hole")) type else ""
            }
            val called = word(i + 2) == "("
            val member = instanceMembers(type).find { it.name == word(i + 1) && (it.args != null) == called }
                ?: return ""
            type = member.type.substringBefore(" fails ")
            i = if (called) closingDelimiter(i + 2) + 1 else i + 2
        }
        return ""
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
                if (word(j - 1) == "requires" || word(j - 1) == "ensures") {
                    j = forEachTopLevel(j + 1) {}
                } else if (word(j - 1) !in effectClauses) {
                    parameters[j] = args
                    return
                } else {
                    effectBraces.add(j)
                    while (j < words.size && word(j) != "}") j++
                }
            }
            if (j + 1 == caret) inSignature = true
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
        val initial = word(first).firstOrNull() ?: return ""
        if (!initial.isLetter() && initial != '_') return ""
        var i = first + 1
        while (word(i) == "." && i + 1 < words.size) i += 2
        if (word(i) == "<") {
            i = typeArgumentsEnd(i)
            if (word(i - 1) != ">") return ""
        }
        return typeText(first, i)
    }

    private fun typeText(from: Int, end: Int) =
        words.subList(from, end).joinToString("") {
            when (it) {
                ",", "view" -> "$it "
                else -> it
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
