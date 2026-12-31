package io.github.uniquejava.bloodwing.lang.analysis

import com.intellij.openapi.editor.Document
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.psi.TokenType
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration.Kind
import io.github.uniquejava.bloodwing.lang.analysis.OutlineItem.Kind as Item
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes
import io.github.uniquejava.bloodwing.lang.syntax.BloodWords
import io.github.uniquejava.bloodwing.lang.syntax.isCompleteRawString
import io.github.uniquejava.bloodwing.lang.syntax.stringValue

internal val effectClauses = setOf("needs", "fails")
private val declarationKeywords = setOf("struct", "enum", "service", "layer", "trait", "bundle", "impl", "requires", "ensures")
private val typePunctuation = setOf("<", ">", ",", ".", "[", "]", ";", "(", ")", "->", "|", "||", "$")
private val standaloneJumps = setOf("break", "continue", "return")

/** Lex and collect declarations once per editor revision. No caret or project state is shared. */
internal class BloodAnalysis(source: CharSequence, private val origin: String) {
    private val starts = mutableListOf<Int>()
    val words = mutableListOf<String>()
    val bindingEnds = mutableMapOf<Int, Int>()
    val stringEnds = mutableMapOf<Int, Int>()
    val unfinishedArguments = mutableSetOf<Int>()
    val lineSeparators = mutableMapOf<Int, Int>()
    private val breaksAfterAngle = mutableSetOf<Int>()
    val effectBraces = mutableSetOf<Int>()
    val patternTests = mutableSetOf<Int>()
    val callOpens = mutableSetOf<Int>()
    val declarationHeads = mutableSetOf<Int>()
    val declarationColons = mutableSetOf<Int>()
    val parameterLists = mutableSetOf<Int>()
    val signatures = mutableSetOf<Int>()
    val functionBodies = mutableMapOf<Int, BloodDeclaration>()

    class TestDeclaration(val namespace: String, title: String) {
        val qualifiedName = if (namespace.isEmpty()) title else "$namespace.$title"
    }

    val tests = mutableMapOf<Int, TestDeclaration>()
    val sections = mutableMapOf<Int, String>()
    private val sourceItems = mutableListOf<OutlineItem>()
    private val closingOwners = mutableMapOf<Int, OutlineItem>()
    val outline by lazy { BloodOutline(sourceItems, closingOwners) }

    init {
        val lexer = BloodLexer()
        lexer.start(source)
        val strings = ArrayDeque<Int>()
        var canEndValue = false
        var canCall = false
        while (true) {
            val kind = lexer.tokenType ?: break
            ProgressManager.checkCanceled()
            if (kind == TokenType.WHITE_SPACE && (canEndValue || words.lastOrNull() == ">")) {
                val newline = lexer.tokenText.indexOf('\n')
                if (newline >= 0) {
                    // A closing angle can end a type argument, but a comparison operator can't end a statement.
                    if (canEndValue) lineSeparators.putIfAbsent(words.size, lexer.tokenStart + newline)
                    else breaksAfterAngle.add(words.size)
                }
            } else if (kind != TokenType.WHITE_SPACE && !BloodTokenTypes.COMMENTS.contains(kind)) {
                starts.add(lexer.tokenStart)
                val text = lexer.tokenText
                if (kind == BloodTokenTypes.LPAREN && canCall && words.size !in lineSeparators) {
                    callOpens.add(words.size)
                }
                canCall = when (kind) {
                    BloodTokenTypes.FUNCTION_CALL, BloodTokenTypes.IDENTIFIER,
                    BloodTokenTypes.TYPE_NAME, BloodTokenTypes.CONSTANT -> true
                    else -> false
                }
                if (kind == BloodTokenTypes.KEYWORD) {
                    if (text == "is") patternTests.add(words.size)
                    if (text in declarationKeywords) declarationHeads.add(words.size)
                    if (text in effectClauses) effectBraces.add(words.size + 1)
                }
                if (!canEndValue) {
                    // A block can end in a bare jump, and a slice can omit its upper bound.
                    val missingValue = when (kind) {
                        BloodTokenTypes.COMMA, BloodTokenTypes.RPAREN -> true
                        BloodTokenTypes.RBRACE -> words.lastOrNull() !in standaloneJumps
                        BloodTokenTypes.RBRACKET -> words.lastOrNull() != ".."
                        else -> false
                    }
                    if (missingValue) unfinishedArguments.add(words.size)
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
                    BloodTokenTypes.STRING -> if (strings.isEmpty() && text.isCompleteRawString()) {
                        stringEnds[words.size] = words.size
                    }
                }
                // Opaque literals cannot introduce declarations. Interpolation holes still contain real code.
                when {
                    BloodTokenTypes.STRINGS.contains(kind) -> words.add("\"")
                    kind == BloodTokenTypes.INTERPOLATION_END -> words.add("end-hole")
                    text == ">>" -> {
                        starts.add(lexer.tokenStart + 1)
                        words.addAll(listOf(">", ">"))
                    }
                    else -> words.add(text)
                }
            }
            lexer.advance()
        }
    }

    fun word(i: Int) = words.getOrNull(i).orEmpty()

    fun wordAt(offset: Int) = starts.binarySearch(offset).let { if (it < 0) -it - 1 else it }
    fun offsetOf(i: Int) = starts[i]
    fun startsAt(i: Int, offset: Int) = starts.getOrNull(i) == offset
    fun startsLine(i: Int, offset: Int) = (lineSeparators[i] ?: Int.MAX_VALUE) < offset

    val namespaces = readDeclarations(source).filterNot { it.kind == Kind.IMPLEMENTATION }.groupBy { it.namespace }

    companion object {
        private data class Revision(val stamp: Long, val file: BloodAnalysis)
        private val revision = Key.create<Revision>("blood.analysis")

        fun current(document: Document, origin: String): BloodAnalysis {
            val stamp = document.modificationStamp
            val cached = document.getUserData(revision)
            if (cached != null && cached.stamp == stamp && cached.file.origin == origin) return cached.file
            val file = BloodAnalysis(document.immutableCharSequence, origin)
            document.putUserData(revision, Revision(stamp, file))
            return file
        }
    }

    private fun pathLast(first: Int): Int {
        var last = first
        while (word(last + 1) == "." && last + 2 < words.size) last += 2
        return last
    }

    private fun path(first: Int, last: Int) = if (first == last) word(first)
        else words.subList(first, last + 1).joinToString("")

    private fun readDeclarations(source: CharSequence): List<BloodDeclaration> = buildList {
        var namespace = ""
        val bodies = ArrayDeque<Int>()
        val owners = mutableMapOf<Int, OutlineItem>()
        var testBody = -1
        var testKeyword = -1
        for (i in words.indices) {
            ProgressManager.checkCanceled()
            // Even ${...} in a test title is literal text, never a declaration.
            if (i < testBody) continue
            val token = word(i)
            // Keywords can be path segments, including the last segment of a namespace.
            if (word(i - 1) == "." && token.firstOrNull()?.isLetter() == true) continue
            val name = word(i + 1)
            val isPrivate = word(i - 1) == "priv"
            when (token) {
                "namespace" -> {
                    // Namespace segments like view are names. Type formatting would add spaces.
                    namespace = words.subList(i + 1, typeEnd(i + 1)).joinToString("") { it.removePrefix("r#") }
                        .ifEmpty { "<incomplete at $i>" }
                    sections[i] = namespace
                    if (!namespace.startsWith('<')) {
                        sourceItems.add(OutlineItem(namespace, Item.NAMESPACE, namespace, starts[i], starts[i + 1]))
                    }
                    bodies.clear()
                }
                "{" -> bodies.addLast(i)
                "test", "prop" -> if (bodies.isEmpty() && !namespace.startsWith('<')) {
                    val end = stringEnds[i + 1] ?: continue
                    testBody = testBodyStart(end + 1, property = token == "prop") ?: continue
                    testKeyword = i
                }
                "}" -> {
                    val open = bodies.removeLastOrNull() ?: continue
                    owners[open]?.let { closingOwners[starts[i]] = it }
                    if (open != testBody) continue
                    val lexer = BloodLexer()
                    lexer.start(source, starts[testKeyword + 1], starts[testBody], 0)
                    val title = lexer.stringValue(literalHoles = true) ?: continue
                    if (title.isEmpty() || '\u0000' in title) continue
                    tests[starts[testKeyword]] = TestDeclaration(namespace, title)
                    sourceItems.add(OutlineItem(namespace, Item.TEST, title, starts[testKeyword], starts[testKeyword + 1]))
                }
                "const" -> if (bodies.isEmpty()) {
                    val last = pathLast(i + 1)
                    if (word(last + 1) != ":") continue
                    sourceItems.add(OutlineItem(namespace, Item.CONSTANT, path(i + 1, last), starts[i], starts[last]))
                    if (last != i + 1) continue
                    add(BloodDeclaration(origin, starts[i], namespace, Kind.CONSTANT, name, isPrivate, declaredType = typeAt(i + 3)))
                }
                "service", "layer", "bundle" -> if (i in declarationHeads && bodies.isEmpty()) {
                    if (token != "layer") {
                        val kind = if (token == "service") Kind.SERVICE else Kind.BUNDLE
                        add(BloodDeclaration(origin, starts[i], namespace, kind, name, isPrivate))
                    }
                    if (token != "bundle") {
                        val kind = if (token == "service") Item.SERVICE else Item.LAYER
                        val owner = OutlineItem(namespace, kind, typeAt(i + 1), starts[i], starts[i + 1])
                        if (owner.name.isNotEmpty()) sourceItems.add(owner)
                        val open = ownerBody(i + 2) ?: continue
                        owners[open] = owner
                    }
                }
                "struct", "enum", "type" -> if (bodies.isEmpty()) {
                    val last = pathLast(i + 1)
                    if (token == "type" && (i + 1 in lineSeparators || word(last + 1) != "=")) continue
                    val initial = name.firstOrNull() ?: continue
                    if (name in BloodWords.RESERVED || (!initial.isLetter() && initial != '_')) continue
                    val (kind, item) = when (token) {
                        "struct" -> Kind.STRUCT to Item.STRUCT
                        "enum" -> Kind.ENUM to Item.ENUM
                        else -> Kind.TYPE to Item.TYPE
                    }
                    val declaration = OutlineItem(namespace, item, path(i + 1, last), starts[i], starts[last])
                    sourceItems.add(declaration)
                    if (kind == Kind.TYPE && last != i + 1) continue
                    // An enum used as a structure argument also needs its arity checked.
                    val generic = kind != Kind.TYPE && word(last + 1) == "<"
                    val open = if (generic) typeArgumentsEnd(last + 1, allowBounds = true) else last + 1
                    val parameters = if (generic) typeParameters(last + 1, open) else emptyList()
                    val fields = if (kind == Kind.STRUCT && word(open) == "{") {
                        owners[open] = declaration
                        bindings(open + 1, fullTypes = generic, fieldOwner = declaration,
                            resolve = last == i + 1 && parameters != null)
                    } else emptyList()
                    val variants = if (kind == Kind.ENUM && word(i + 2) == "{") variants(i + 3) else emptyList()
                    add(BloodDeclaration(origin, starts[i], namespace, kind, name, isPrivate,
                        fields = fields, variants = variants, typeParameters = parameters.orEmpty()))
                }
                "fn" -> {
                    val owner = owners[bodies.lastOrNull()]?.takeUnless { it.kind == Item.STRUCT }
                    val visible = bodies.isEmpty() || owner != null
                    val function = readFunction(i, namespace, owner, isPrivate, visible) ?: continue
                    if (visible) add(function)
                }
            }
        }
    }

    private fun variants(from: Int): List<BloodVariant> = buildList {
        forEachTopLevel(from) { i ->
            val name = word(i)
            if (!name.first().isLetter() && !name.startsWith('_')) return@forEachTopLevel
            if (name in BloodWords.RESERVED) return@forEachTopLevel
            val next = word(i + 1)
            if (name == "pub" && i + 1 !in lineSeparators &&
                (next.firstOrNull()?.isLetter() == true || next.startsWith('_'))
            ) return@forEachTopLevel
            val fields = when (next) {
                "{" -> bindings(i + 2, fullTypes = true)
                "(" -> positionalFields(i + 2)
                else -> emptyList()
            }
            add(BloodVariant(name, fields))
        }
    }

    private fun positionalFields(from: Int): List<BloodSymbol> = buildList {
        var i = from
        while (i < words.size && word(i) != ")") {
            val end = declaredTypeEnd(i)
            if (end == i) break
            add(BloodSymbol(size.toString(), typeText(i, end)))
            i = if (word(end) == ",") end + 1 else end
        }
    }

    private fun testBodyStart(from: Int, property: Boolean): Int? {
        var i = from
        if (word(i) == "(") {
            val close = forEachTopLevel(i + 1) {}
            if (word(close) != ")") return null
            i = close + 1
        }
        if (property && word(i) == "where") i = afterGuard(i + 1) ?: return null
        if (word(i) == "provide" && word(i + 1) == "{") {
            val close = forEachTopLevel(i + 2) {}
            if (close == i + 2 || word(close) != "}") return null
            i = close + 1
        }
        return i.takeIf { word(it) == "{" }
    }

    private fun afterGuard(from: Int): Int? {
        forEachTopLevel(from) { i ->
            if (word(i - 1) == ".") return@forEachTopLevel
            when (word(i)) {
                "{", "provide" -> return i.takeIf { it > from }
                "namespace", "test", "const" -> return null
                "prop" -> if (i + 1 in stringEnds) return null
            }
            if (i in declarationHeads) return null
        }
        return null
    }

    // A layer parameter may itself have a function type or a braced default.
    private fun ownerBody(from: Int): Int? {
        var i = from
        while (i < words.size) {
            when (word(i)) {
                "}", ";" -> return null
                "(" -> {
                    i = forEachTopLevel(i + 1) {}
                    if (word(i) != ")") return null
                }
                "fn", "namespace", "service", "layer" -> if (word(i - 1) != ".") return null
                "{" -> if (i in effectBraces) i = forEachTopLevel(i + 1) {} else return i
            }
            i++
        }
        return null
    }

    // A bound can have its own type arguments, including commas. Defaults don't supply explicit arguments.
    private fun typeParameters(open: Int, end: Int): List<BloodTypeParameter>? {
        if (word(end - 1) != ">") return null
        val parameters = mutableListOf<BloodTypeParameter>()
        var i = open + 1
        while (i < end - 1) {
            val token = word(i++)
            val name = token.removePrefix("r#")
            if (token in BloodWords.RESERVED || !(name.first().isLetter() || name.startsWith('_')) ||
                parameters.any { it.name == name }
            ) return null
            val bounds = if (word(i) == ":") {
                val start = ++i
                do {
                    if (word(i) == "?") i++
                    i = declaredTypeEnd(i).takeIf { it > i } ?: return null
                    if (word(i) != "+") break
                    i++
                } while (i < end - 1)
                typeText(start, i)
            } else ""
            parameters.add(BloodTypeParameter(name, bounds))
            if (word(i) == "=") i = declaredTypeEnd(i + 1).takeIf { it > i + 1 } ?: return null
            if (word(i) == ",") i++ else if (i != end - 1 && !typeLineBreak(i)) return null
        }
        return parameters.takeIf { it.isNotEmpty() && i == end - 1 }
    }

    private fun readFunction(
        i: Int,
        namespace: String,
        owner: OutlineItem?,
        isPrivate: Boolean,
        visible: Boolean,
    ): BloodDeclaration? {
        if (word(i + 1) == "(") return null // Function pointer types have no parameter names.
        val nameIndex = pathLast(i + 1)
        val method = nameIndex > i + 1
        val generic = word(nameIndex + 1) == "<"
        val open = if (generic) typeArgumentsEnd(nameIndex + 1, allowBounds = true) else nameIndex + 1
        if (word(open) != "(") return null
        if (visible) {
            val kind = if (method || owner != null) Item.METHOD else Item.FUNCTION
            val label = path(i + 1, nameIndex)
            sourceItems.add(OutlineItem(namespace, kind, label, starts[i], starts[nameIndex], owner?.declarationStart))
        }
        parameterLists.add(open)
        val args = bindings(open + 1, fullTypes = true)
        // Recognize declarations like fn std.Box.new<T>(...) without indexing them under std.
        if (nameIndex > i + 3) return null
        var j = forEachTopLevel(open + 1) {}
        if (word(j) != ")") return null
        val result = j + 2
        val type = if (word(j + 1) == "->") {
            val end = declaredTypeEnd(result)
            while (j + 1 < end) signatures.add(++j)
            typeText(result, end)
        } else ""
        val name = word(nameIndex)
        val kind = when (owner?.kind) {
            Item.SERVICE -> Kind.OPERATION
            Item.LAYER -> Kind.IMPLEMENTATION
            else -> if (method) Kind.ASSOCIATED else Kind.FUNCTION
        }
        var fallible = false
        val effects = mutableListOf<String>()
        var inContract = false
        val receiver = owner?.name ?: if (method) word(i + 1) else null
        while (j < words.size && word(j) !in listOf("fn", ";", "}", "namespace")) {
            // Effect rows precede contracts. In "requires fails { ... }" the brace opens the body.
            if (word(j - 1) != "." && (word(j) == "requires" || word(j) == "ensures")) inContract = true
            if (word(j) in effectClauses) {
                val clause = !inContract && word(j - 1) !in listOf(".", "->", "view", "<", ",", "from")
                if (clause && word(j) == "fails") fallible = true
                if (clause && word(j) == "fails" && word(j + 1) == "E") effects.add("fails E")
                if (clause && word(j + 1) == "{") effectBraces.add(j + 1) else effectBraces.remove(j + 1)
            }
            if (word(j) == "{") {
                val origins = !inContract && word(j - 1) == "from" && word(j - 2) !in listOf(".", "->", "view")
                if (j in effectBraces || origins || word(j - 1) == "requires" || word(j - 1) == "ensures") {
                    val brace = j
                    j = forEachTopLevel(j + 1) {}
                    if (brace in effectBraces && word(j) == "}") {
                        effects.add(effectRow(brace, j))
                    }
                } else {
                    break
                }
            }
            signatures.add(++j)
        }
        val parameters = if (generic) typeParameters(nameIndex + 1, open) else emptyList()
        val function = BloodDeclaration(origin, starts[i], namespace, kind, name, isPrivate, receiver, type, args,
            fallible = fallible, effects = effects.joinToString(" "), typeParameters = parameters.orEmpty())
        if (word(j) == "{") functionBodies[j] = function
        // Only instance calls can supply explicit type arguments through their receiver.
        return function.takeIf { !generic || (kind == Kind.ASSOCIATED && parameters != null) }
    }

    private fun effectRow(open: Int, close: Int) = buildString {
        append(word(open - 1)).append(" { ")
        for (i in open + 1 until close) {
            if (i > open + 1 && i in lineSeparators && word(i - 1) != "," && word(i) !in listOf(",", ".")) {
                append(", ")
            }
            append(word(i))
            if (word(i) == ",") append(' ')
        }
        if (last() != ' ') append(' ')
        append('}')
    }

    // Inside a declaration list '>' can end a type or compare two values in a default.
    fun followsGenericType(open: Int, end: Int): Boolean {
        for (i in end - 2 downTo open + 1) {
            when (word(i)) {
                ":" -> return declaredTypeEnd(i + 1) == end
                "=" -> return false
            }
        }
        return false
    }

    private fun declaredTypeEnd(from: Int): Int {
        var i = from
        while (true) {
            if (word(i) == "view") i++
            if (word(i) == "fn" && word(i + 1) == "(") i++
            if (word(i) == "dyn" && word(i + 1).firstOrNull()?.isLetter() == true) i++
            i = when (word(i)) {
                "||" -> i + 1
                "|" -> {
                    val end = (i + 1 until words.size).firstOrNull { word(it) in listOf("|", "{", "}") } ?: return from
                    if (word(end) != "|") return from
                    end + 1
                }
                else -> typeEnd(i).takeIf { it > i } ?: return from
            }
            if (word(i) != "->") return i
            i++
        }
    }

    private fun bindings(
        from: Int,
        fullTypes: Boolean = false,
        fieldOwner: OutlineItem? = null,
        resolve: Boolean = true,
    ): List<BloodSymbol> = buildList {
        var typeEnd = from
        var owner = fieldOwner
        forEachTopLevel(from) { i ->
            if (i < typeEnd) return@forEachTopLevel
            // A new section ends an unfinished structure even when its closing brace is missing.
            if (word(i) == "namespace" && word(i - 1) != ".") owner = null
            if (word(i + 1) == ":") {
                owner?.let {
                    sourceItems.add(OutlineItem(it.namespace, Item.FIELD, word(i), starts[i], ownerStart = it.declarationStart))
                }
                if (!resolve) return@forEachTopLevel
                declarationColons.add(i + 1)
                val modifier = word(i - 1)
                val mode = if (modifier == "move" || modifier == "mut") modifier else ""
                val type = if (fullTypes) {
                    typeEnd = declaredTypeEnd(i + 2)
                    val declared = typeText(i + 2, typeEnd)
                    if (word(typeEnd) == "fails" && word(typeEnd + 1) == "E") "$declared fails E" else declared
                } else typeAt(i + 2)
                add(BloodSymbol(word(i), type, isPrivate = modifier == "priv", mode = mode))
            } else if (word(i) == "=" && isNotEmpty()) {
                this[lastIndex] = last().copy(hasDefault = true)
            }
        }
    }

    fun nestingChange(i: Int) = when (word(i)) {
        "{", "(", "[", "\${" -> 1
        "}", ")", "]", "end-hole" -> -1
        else -> 0
    }

    /** Visit only direct children, including in incomplete lists and nested field defaults. */
    inline fun forEachTopLevel(from: Int, visit: (Int) -> Unit): Int {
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

    /** Skip commas inside generic arguments while visiting direct expression tokens. */
    inline fun forEachExpressionToken(from: Int, visit: (index: Int, typeEnd: Int) -> Unit): Int {
        var typeEnd = from
        return forEachTopLevel(from) { i ->
            if (i >= typeEnd) {
                typeEnd = expressionTypeEnd(i)
                visit(i, typeEnd)
            }
        }
    }

    fun enclosingDelimiter(end: Int, withinStatement: Boolean = false): Int {
        var depth = 0
        var open = end - 1
        while (open >= 0) {
            if (withinStatement && depth == 0) {
                when (word(open)) {
                    "fn" -> if (word(open + 1) != "(") break
                    ";", "let", "namespace" -> break
                }
            }
            depth -= nestingChange(open)
            if (depth < 0) break
            open--
        }
        return if (depth < 0) open else -1
    }

    fun returnType(open: Int): String? {
        var body = open
        while (body >= 0) {
            functionBodies[body]?.let { return it.type }
            if (word(body) == "{") {
                // A closure owns its returns, even when the outer function has a known type.
                if (word(body + 1) == "(") {
                    val arrow = forEachTopLevel(body + 2) {} + 1
                    if (word(arrow) == "->") return typeAt(arrow + 1)
                }
                if (isClosure(body)) return null
            }
            body = enclosingDelimiter(body)
        }
        return null
    }

    private fun hasClosureHeader(open: Int): Boolean {
        forEachTopLevel(open + 1) { i ->
            if (word(i) == "=>") return true
            if (word(i) in BloodWords.CONDITION_HEADS || word(i) in listOf("let", "return", "=")) return false
        }
        return false
    }

    private fun isClosure(open: Int): Boolean {
        val trailingCall = word(open - 1) == ")" && open !in lineSeparators
        if (!trailingCall && !hasClosureHeader(open)) return false
        // A condition can end in a call, and a match arm can also start with a binder.
        return controlHead(open) == null
    }

    fun controlHead(open: Int) = controlHeadIndex(open)?.let(::word)

    fun controlHeadIndex(open: Int): Int? {
        var i = open - 1
        while (i >= 0) {
            if (word(i) in BloodWords.CONDITION_HEADS || word(i) == "catch") return i
            if (word(i) in listOf("{", "}", ";", "=", "=>", "(")) break
            if (word(i) == ")" || word(i) == "]") i = enclosingDelimiter(i)
            if (i in lineSeparators) break
            i--
        }
        return null
    }

    fun typeAt(from: Int): String {
        val first = if (word(from) == "view") from + 1 else from
        return typeText(first, typeEnd(first))
    }

    private fun typeEnd(first: Int): Int {
        if (word(first) == "[" || word(first) == "(") {
            var depth = 0
            for (i in first until words.size) {
                if (word(i) == "{" || word(i) == "}") return first
                depth += nestingChange(i)
                if (depth == 0) return i + 1
            }
            return first
        }
        val initial = word(first).firstOrNull() ?: return first
        if (!initial.isLetter() && initial != '_') return first
        var i = pathLast(first) + 1
        if (word(i) == "<") {
            i = typeArgumentsEnd(i)
            if (word(i - 1) != ">") return first
        }
        return i
    }

    private fun typeLineBreak(i: Int) = i in lineSeparators || i in breaksAfterAngle

    fun typeText(from: Int, end: Int) = buildString {
        for (i in from until end) {
            val token = word(i)
            if (token == "," && word(i + 1) == ">") continue
            if (i > from && typeLineBreak(i) && word(i - 1) !in listOf(",", "(", "[", ";") &&
                (token.first().isLetter() || token in listOf("_", "(", "["))
            ) append(", ")
            append(when (token) {
                ",", ";", "view", "mut", "move", "dyn" -> "$token "
                "->" -> " -> "
                else -> token
            })
        }
    }

    // Commas in Map<K, V>.new() or Map.new<K, V>() do not separate fields or arguments.
    fun expressionTypeEnd(i: Int): Int {
        if (word(i) != "<" || i in lineSeparators) return i
        val first = word(i - 1).firstOrNull() ?: return i
        if (!first.isLetter() && first != '_') return i
        val attached = starts[i - 1] + word(i - 1).length == starts[i]
        // Preserve completion for two comparisons such as choose(left < (right), other > (right)).
        if (!attached && first.isLowerCase() && word(i + 1) == "(") return i
        val end = typeArgumentsEnd(i, expression = true)
        // While typing Map<str, ... the enclosing ')' or EOF can arrive before the closing '>'.
        if (end > i && word(end - 1) != ">" && first.isUpperCase() && attached &&
            word(end) in listOf(")", "}", "")
        ) return end
        val follows = end in lineSeparators || word(end) in listOf(".", "(", "{", ",", ")", "]", "}", ";", "")
        return if (word(end - 1) == ">" && follows) end else i
    }

    fun typeArgumentsEnd(open: Int, expression: Boolean = false, allowBounds: Boolean = false): Int {
        var i = open
        var depth = 0
        var parens = 0
        do {
            // In pick(a < b + 1, b > (1)), the comma separates comparisons, not types.
            if (expression) {
                val token = word(i)
                val first = token.firstOrNull() ?: return open
                if (!first.isLetterOrDigit() && first != '_' && token !in typePunctuation) return open
                // [u8] can start a type, but values[0] indexes an expression.
                if (token == "[" && i !in lineSeparators &&
                    word(i - 1) !in listOf("<", ",", "(", "[", "->", "view", "mut", "move")
                ) return open
                if (first.isDigit() && depth == 1 && (word(i - 1) == "<" || word(i - 1) == ",") &&
                    word(open - 1) != "simd"
                ) return open
            }
            when (word(i)) {
                "<" -> depth++
                ">" -> depth--
                "(" -> parens++
                ")" -> if (parens == 0) break else parens--
                ":" -> if (!allowBounds) break
                "fn" -> if (word(i + 1) != "(") break
                "{", "}", "let" -> break
            }
            i++
        } while (depth > 0 && i < words.size)
        return i
    }
}
