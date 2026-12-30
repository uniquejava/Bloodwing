package io.github.uniquejava.bloodwing.lang.analysis

import io.github.uniquejava.bloodwing.lang.syntax.BloodWords

internal fun BloodAnalysis.startsArm(open: Int, dot: Int) =
    word(open) == "{" && (dot == open + 1 || word(dot - 1) == "," || dot in lineSeparators)

/** Inspect only direct arms. The edited arm can already contain its full pattern. */
internal fun BloodAnalysis.remainingVariants(
    open: Int, editing: Int, variants: List<BloodVariant>, constants: Set<String>,
): List<BloodVariant> {
    val remaining = variants.associateByTo(linkedMapOf()) { it.name }
    forEachTopLevel(open + 1) { i ->
        if (i == editing || word(i) != "." || !startsArm(open, i)) return@forEachTopLevel
        val variant = remaining[word(i + 1)] ?: return@forEachTopLevel
        if (coversPayload(i + 2, variant, constants)) remaining.remove(variant.name)
    }
    return remaining.values.toList()
}

// A direct arrow rules out guards and alternatives. Only wildcards and simple bindings
// cover the whole payload. Literals, constants and nested patterns can still leave cases.
private fun BloodAnalysis.coversPayload(start: Int, variant: BloodVariant, constants: Set<String>): Boolean {
    if (variant.fields.isEmpty()) return word(start) == "=>"
    if (variant.requiresBraces || word(start) != "(") return false
    var i = start + 1
    for (field in variant.fields.indices) {
        if (field > 0 && word(i++) != ",") return false
        val name = word(i++)
        if (name == "_") continue
        if (name.firstOrNull()?.isLowerCase() != true || name in BloodWords.RESERVED || name in constants) return false
    }
    if (word(i) == ",") i++
    return word(i) == ")" && word(i + 1) == "=>"
}
