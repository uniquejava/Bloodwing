package io.github.uniquejava.bloodwing.lang.analysis

/** The active opening token and the outermost call's offset, stable across nested calls. */
internal data class BloodCall(val openToken: Int, val anchorOffset: Int)

internal fun BloodAnalysis.typeArgumentsBefore(end: Int): Int? {
    if (word(end - 1) != ">") return null
    var depth = 0
    for (i in end - 1 downTo 0) {
        when (word(i)) {
            ">" -> depth++
            "<" -> if (--depth == 0) return i.takeIf { expressionTypeEnd(i) == end }
            "{", "}", "=" -> break
        }
    }
    return null
}

internal fun BloodAnalysis.callAt(offset: Int): BloodCall? {
    var open = -1
    var anchor = -1
    var i = enclosingDelimiter(wordAt(offset), withinStatement = true)
    while (i >= 0 && i !in functionBodies) {
        if (i in callOpens || (word(i) == "(" && typeArgumentsBefore(i) != null)) {
            if (open < 0) open = i
            anchor = i
        }
        i = enclosingDelimiter(i, withinStatement = true)
    }
    return if (open < 0) null else BloodCall(open, offsetOf(anchor))
}

/** Count completed arguments before the caret, or validate the entire list for type inference. */
internal fun BloodAnalysis.argumentCount(open: Int, beforeOffset: Int? = null): Int {
    val caret = beforeOffset?.let(::wordAt) ?: words.size
    var count = 0
    var start = open + 1
    var typeEnd = -1
    var labels = false
    val close = forEachTopLevel(start) { i ->
        if (i > caret) return count
        if (i < typeEnd) return@forEachTopLevel
        typeEnd = expressionTypeEnd(i)
        if (i != start && startsLine(i, beforeOffset ?: Int.MAX_VALUE) && word(i) != "." && word(i) != ",") {
            if (!labels) count++
            start = i
        }
        if (i == caret) return count
        if (word(i) == ",") {
            if (i == start && beforeOffset == null) return -1
            if (!labels) count++
            start = i + 1
        } else if (i == start) {
            // All trailing labels initialize a single options struct.
            if (labels && word(i + 1) != ":" && beforeOffset == null) return -1
            if (word(i + 1) == ":") labels = true
        }
    }
    if (beforeOffset == null && (labels || start < close)) count++
    return count
}
