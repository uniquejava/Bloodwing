package io.github.uniquejava.bloodwing.lang.analysis

/** The active opening token and the outermost call's offset, stable across nested calls. */
internal data class BloodCall(val open: Int, val anchor: Int)

internal fun BloodAnalysis.callAt(offset: Int): BloodCall? {
    var open = -1
    var anchor = -1
    var i = enclosingDelimiter(wordAt(offset), withinStatement = true)
    while (i >= 0 && i !in functionBodies) {
        if (i in callOpens) {
            if (open < 0) open = i
            anchor = i
        }
        i = enclosingDelimiter(i, withinStatement = true)
    }
    return if (open < 0) null else BloodCall(open, offsetOf(anchor))
}

internal fun BloodAnalysis.argumentIndex(open: Int, offset: Int): Int {
    val caret = wordAt(offset)
    var index = 0
    var start = open + 1
    forEachArgumentToken(open) { i ->
        if (i > caret) return index
        if (i != start && startsLine(i, offset) && word(i) != "." && word(i) != ",") {
            index++
            start = i
        }
        // All trailing labels initialize a single options struct.
        if (i == caret || (i == start && word(i + 1) == ":")) return index
        if (word(i) == ",") {
            index++
            start = i + 1
        }
    }
    return index
}
