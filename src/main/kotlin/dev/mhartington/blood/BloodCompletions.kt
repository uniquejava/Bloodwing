package dev.mhartington.blood

import com.intellij.openapi.progress.ProgressManager
import com.intellij.psi.TokenType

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
    private val fields = mutableMapOf<String, List<Suggestion>>()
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

    fun suggestions(): List<Suggestion> {
        for (i in words.indices) {
            when (word(i)) {
                "struct", "enum", "type" -> {
                    // Unlike struct and enum, type can also be an ordinary name.
                    if (word(i) == "type" && word(i + 2) != "=") continue
                    val name = word(i + 1)
                    val initial = name.firstOrNull() ?: continue
                    if (name in BloodWords.RESERVED || (!initial.isLetter() && initial != '_')) continue
                    types[name] = Suggestion(name, word(i))
                    if (word(i) == "struct" && word(i + 2) == "{") fields[name] = declarations(i + 3)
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
        if (word(caret - 1) in listOf("priv", "pub") && enclosingDelimiter() < 0) {
            return listOf("fn", "struct", "enum", "const", "type", "trait", "service", "layer", "bundle", "linear")
                .map { Suggestion(it) }
        }
        if (expectsType()) {
            val builtins = BloodWords.SCALARS + BloodWords.GENERIC_PRIMITIVES + BloodMembers.instances.keys
            return types.values + (builtins - types.keys).map { Suggestion(it) }
        }
        initializerFields()?.let { return it }
        val names = scopes.asReversed().flatMap { it.values } + globals.values + types.values
        val keywords = BloodWords.RESERVED + BloodWords.SCALARS + BloodMembers.instances.keys +
            setOf("pub", "in", "is", "needs", "fails", "provide", "try", "catch", "fail", "defer")
        return (names + keywords.map { Suggestion(it) }).distinctBy { it.name }.filter { it.name.isNotEmpty() }
    }

    private fun expectsType(): Boolean {
        val before = if (word(caret - 1) == "view") caret - 2 else caret - 1
        return when (word(before)) {
            "->" -> true
            ":" -> before in declarationColons || word(before - 2) == "let" || word(before - 2) == "const"
            "<" -> isContainer(before - 1)
            "," -> followsTypeArgument(before)
            else -> false
        }
    }

    private fun isContainer(i: Int): Boolean {
        val name = word(i)
        return name in BloodMembers.instances && name !in BloodWords.SCALARS && binding(name) == null
    }

    // Walk back over the first argument, including nested types in Map<Option<Vec<T>>, ...>.
    private fun followsTypeArgument(comma: Int): Boolean {
        var depth = 0
        for (i in comma - 1 downTo 0) {
            when (word(i)) {
                ">", ")", "]" -> depth++
                "<" -> {
                    if (depth == 0) return word(i - 1) in listOf("Map", "Result") && isContainer(i - 1)
                    depth--
                }
                "(", "[" -> if (depth == 0) return false else depth--
                "{", "}", "=", ":", ";" -> return false
                "," -> if (depth == 0) return false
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
    private inline fun forEachTopLevel(from: Int, visit: (Int) -> Unit) {
        var depth = 0
        for (i in from until words.size) {
            val change = nestingChange(i)
            if (depth == 0) {
                if (change < 0 || word(i) == "fn" || word(i) == ";") return
                visit(i)
            }
            depth += change
        }
    }

    private fun enclosingDelimiter(): Int {
        var depth = 0
        var open = caret - 1
        while (open >= 0) {
            depth -= nestingChange(open)
            if (depth < 0) break
            open--
        }
        return open
    }

    /** Null means ordinary completion. An empty list means all fields are already present. */
    private fun initializerFields(): List<Suggestion>? {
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
        var typeEnd = -1
        forEachTopLevel(open + 1) { i ->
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
            if (startsField && i != editedWord) used.add(word(i))
        }
        return declared.filterNot { it.name in used }.map { it.copy(initializerField = true) }
    }

    private fun members(end: Int): List<Suggestion> {
        var root = end
        while (word(root - 1) == ".") root -= 2
        val name = word(root)
        val value = binding(name) ?: return staticMembers(word(end))
        var type = value.type
        for (i in root + 2..end step 2) {
            type = fields[base(type)]?.find { it.name == word(i) }?.type ?: return emptyList()
        }
        val owner = base(type)
        val values = fields[owner] ?: BloodMembers.instances[owner].orEmpty()
        return values + methods[owner].orEmpty()
    }

    private fun staticMembers(owner: String) =
        BloodMembers.constructors[owner].orEmpty() + associated[owner].orEmpty()

    private fun inferredType(i: Int): String = when {
        word(i) == "\"" -> "str"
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

    private fun declarations(from: Int): List<Suggestion> = buildList {
        forEachTopLevel(from) { i ->
            if (word(i + 1) == ":") {
                declarationColons.add(i + 1)
                add(Suggestion(word(i), typeAt(i + 2)))
            }
        }
    }

    private fun typeAt(from: Int): String {
        val first = if (word(from) == "view") from + 1 else from
        if (first >= words.size) return ""
        var i = first + 1
        while (word(i) == "." && i + 1 < words.size) i += 2
        if (word(i) == "<") i = typeArgumentsEnd(i)
        return words.subList(first, i).joinToString("").replace(",", ", ")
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
