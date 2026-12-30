package io.github.uniquejava.bloodwing.lang.resolve

import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.startsArm
import io.github.uniquejava.bloodwing.lang.std.BloodMembers
import io.github.uniquejava.bloodwing.lang.syntax.BloodWords

private typealias Bindings = MutableMap<String, BloodSymbol>

/** Short-lived scopes between tokens (e.g. after &&) are independent of brace nesting. */
internal class PatternScopes(private val file: BloodAnalysis) {
    private class Region(val end: Int, val bindings: Bindings)
    private val regionsAfter = mutableMapOf<Int, Region>()
    private val activeEnds = ArrayDeque<Int>()
    private val bodyBindings = mutableMapOf<Int, Bindings>()
    private fun word(i: Int) = file.word(i)

    fun expire(i: Int, scopes: MutableList<Bindings>) {
        while (activeEnds.lastOrNull() == i) {
            activeEnds.removeLast()
            if (scopes.size > 1) scopes.removeLast()
        }
    }

    fun enter(i: Int, scopes: MutableList<Bindings>) {
        regionsAfter.remove(i)?.let {
            scopes.add(it.bindings)
            activeEnds.addLast(it.end)
        }
    }

    fun enterBody(i: Int, scope: Bindings) {
        bodyBindings.remove(i)?.let(scope::putAll)
    }

    private fun temporary(after: Int, until: Int, bindings: Bindings) {
        if (until <= after || bindings.isEmpty()) return
        // Several tests in a grouped condition can share the same right operand.
        regionsAfter.getOrPut(after) { Region(until, mutableMapOf()) }.bindings.putAll(bindings)
    }

    fun match(open: Int, type: String, namespace: BloodNamespace) {
        var arm: Pattern? = null
        var arrow = -1
        var test = -1
        fun finish(end: Int) {
            arm?.let { temporary(it.end, end, it.bindings) }
            arm = null
            arrow = -1
            test = -1
        }
        val close = file.forEachExpressionToken(open + 1) { i, _ ->
            if (word(i) == "=>") arrow = i
            if (arrow >= 0 && i in file.patternTests) test = i
            // After an is expression Blood permits the next dotted arm without a separator.
            val adjacent = test >= 0 && i > test + 1 && word(i) == "." && word(i + 1).firstOrNull()?.isUpperCase() == true
            if (word(i) == ",") {
                finish(i)
            } else if (adjacent || file.startsArm(open, i)) {
                // End the old arm even when the next pattern has no closing delimiter yet.
                if (arrow >= 0 && i > arrow + 1 && !continuesExpression(i)) finish(i)
                if (arm == null && arrow < 0) {
                    arm = pattern(i, type, namespace)?.takeIf { word(it.end) in listOf("if", "=>") }
                }
            }
        }
        finish(close)
    }

    fun continuesExpression(i: Int) = when (word(i)) {
        "+", "*", "/", "%", "&&", "||", "==", "!=", "<", ">", "<=", ">=", "??", "?", "=", "else" -> true
        "-" -> word(i + 1).firstOrNull()?.isDigit() != true
        "." -> word(i + 1).firstOrNull()?.isLowerCase() == true
        else -> false
    }

    fun destructure(from: Int, namespace: BloodNamespace, infer: (Int) -> String): Collection<BloodSymbol> {
        val start = if (word(from) == "assert") from + 1 else from
        file.forEachTopLevel(start) { i ->
            if (word(i) == ":" || word(i) == "=") {
                val type = if (word(i) == ":") file.typeAt(i + 1)
                    else infer(if (word(i + 1) == "move") i + 2 else i + 1)
                val pattern = pattern(start, type, namespace)
                return if (pattern?.end == i) pattern.bindings.values else emptyList()
            }
            if (i > start && i in file.lineSeparators) return emptyList()
        }
        return emptyList()
    }

    private class Pattern(val end: Int, val bindings: Bindings)

    private fun pattern(start: Int, type: String, namespace: BloodNamespace, depth: Int = 0): Pattern? {
        // Bound recursion even for a long run of unclosed constructors in the editor.
        if (depth > 64) return null
        var result = alternative(start, type, namespace, depth) ?: return null
        while (word(result.end) == "|") {
            val other = alternative(result.end + 1, type, namespace, depth) ?: return null
            result.bindings.entries.removeAll { (name, symbol) -> other.bindings[name]?.type != symbol.type }
            result = Pattern(other.end, result.bindings)
        }
        return result
    }

    private fun alternative(start: Int, type: String, namespace: BloodNamespace, depth: Int): Pattern? {
        file.stringEnds[start]?.let { return Pattern(it + 1, mutableMapOf()) }
        if (word(start) == "-" && word(start + 1).firstOrNull()?.isDigit() == true) {
            return Pattern(start + 2, mutableMapOf())
        }
        if (word(start) == "(") {
            val elements = BloodMembers.tupleElements(type)
            val fields = if (elements.isEmpty()) listOf(BloodSymbol("0", type))
                else elements.mapIndexed { i, element -> BloodSymbol(i.toString(), element) }
            return payload(start, fields, namespace, depth)
        }
        var name = if (word(start) == ".") start + 1 else start
        while (word(name + 1) == "." && name + 1 !in file.lineSeparators) name += 2
        val token = word(name)
        if (token.isEmpty() || token in listOf(")", "}", ",", "=>", "|")) return null
        val bindings = mutableMapOf<String, BloodSymbol>()
        val named = word(name + 1) == "{"
        if (!named && word(name + 1) != "(") {
            if (name == start && (token.first().isLowerCase() || token.startsWith('_')) &&
                token !in BloodWords.RESERVED && token !in namespace.constants
            ) {
                bindings[token] = BloodSymbol(token, type.takeUnless(unresolvedTypeParameter::containsMatchIn).orEmpty())
            }
            return Pattern(name + 1, bindings)
        }

        val owner = type.substringBefore('<').removePrefix("std.")
        val fields = when {
            named && start == name && token in namespace.fields -> namespace.fields[token]
            name >= start + 2 && word(name - 2) != owner -> null
            name > start + 2 && file.typeText(start, name - 3) !=
                (namespace.types[owner]?.namespace ?: "std") -> null
            else -> namespace.variants(type).singleOrNull { it.name == token }?.fields
        }.orEmpty()
        return payload(name + 1, fields, namespace, depth)
    }

    private fun payload(open: Int, fields: List<BloodSymbol>, namespace: BloodNamespace, depth: Int): Pattern? {
        val named = word(open) == "{"
        val bindings = mutableMapOf<String, BloodSymbol>()
        val close = if (named) "}" else ")"
        var i = open + 1
        var position = 0
        while (word(i) != close) {
            if (word(i) == "..") {
                i++
                if (word(i) == ",") i++
                if (word(i) != close) return null
                break
            }
            val field = if (named) fields.singleOrNull { it.name == word(i) } else fields.getOrNull(position++)
            if (named && word(i + 1) == ":") i += 2
            val child = pattern(i, field?.type.orEmpty(), namespace, depth + 1) ?: return null
            bindings.putAll(child.bindings)
            i = child.end
            if (word(i) == ",") i++ else if (word(i) != close && i !in file.lineSeparators) return null
        }
        return Pattern(i + 1, bindings)
    }

    fun condition(test: Int, type: String, namespace: BloodNamespace) {
        val pattern = pattern(test + 1, type, namespace) ?: return
        val bindings = pattern.bindings
        var next = pattern.end
        var anchor = test
        var conjunction = false
        while (true) {
            when (word(next)) {
                ")" -> {
                    val open = file.enclosingDelimiter(next)
                    if (word(open) != "(" || open in file.callOpens) return
                    anchor = open
                    next++
                    if (word(open - 1) == "!") {
                        // The failed negation guarantees a match only while evaluating the RHS.
                        if (!conjunction && word(next) == "||") temporary(next, operandEnd(next + 1), bindings)
                        return
                    }
                }
                "&&" -> {
                    conjunction = true
                    val end = operandEnd(next + 1)
                    temporary(next, end, bindings)
                    next = end
                }
                else -> break
            }
        }
        if (word(next) != "{") return
        val head = file.controlHeadIndex(anchor) ?: return
        if (word(head) in listOf("if", "while") && !hasDisjunction(head, test)) {
            bodyBindings.getOrPut(next) { mutableMapOf() }.putAll(bindings)
        }
    }

    // An OR inside a completed subexpression cannot bypass the test.
    private fun hasDisjunction(head: Int, test: Int): Boolean {
        var i = test - 1
        while (i > head) {
            if (word(i) == "||") return true
            if (file.nestingChange(i) < 0) i = file.enclosingDelimiter(i)
            i--
        }
        return false
    }

    private fun operandEnd(from: Int): Int {
        return file.forEachTopLevel(from) { i ->
            if (word(i) == "{" && file.controlHead(i) == "match") return@forEachTopLevel
            if (word(i) in listOf("{", "||", "=>", ",") ||
                (i in file.lineSeparators && !continuesExpression(i))
            ) return i
        }
    }
}
