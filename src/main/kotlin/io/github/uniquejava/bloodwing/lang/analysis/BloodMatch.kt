package io.github.uniquejava.bloodwing.lang.analysis

import io.github.uniquejava.bloodwing.lang.syntax.BloodWords

internal fun BloodAnalysis.startsArm(open: Int, at: Int) =
    word(open) == "{" && (at == open + 1 || word(at - 1) == "," || at in lineSeparators)

/** Inspect only direct arms. The edited arm can already contain its full pattern. */
internal fun BloodAnalysis.remainingVariants(
    open: Int, editing: Int, declaration: BloodDeclaration,
): List<BloodVariant> {
    val remaining = declaration.variants.associateByTo(linkedMapOf()) { it.name }
    forEachTopLevel(open + 1) { i ->
        if (i == editing || !startsArm(open, i)) return@forEachTopLevel
        val name = when {
            word(i) == "." -> i + 1
            word(i) == declaration.name && word(i + 1) == "." -> i + 2
            word(i).first().isUpperCase() -> i
            else -> return@forEachTopLevel
        }
        val variant = remaining[word(name)] ?: return@forEachTopLevel
        if (coversPayload(name + 1, variant)) remaining.remove(variant.name)
    }
    return remaining.values.toList()
}

// A direct arrow rules out guards and alternatives. Only wildcards and simple bindings
// cover the whole payload. Literals, constants and nested patterns can still leave cases.
private fun BloodAnalysis.coversPayload(start: Int, variant: BloodVariant): Boolean {
    if (variant.fields.isEmpty()) return word(start) == "=>"
    if (!variant.positional && word(start) == "{") return coversNamedFields(start, variant)
    if (variant.requiresBraces || word(start) != "(") return false
    var i = start + 1
    for (field in variant.fields.indices) {
        if (field > 0 && word(i++) != ",") return false
        if (!isBinding(word(i++))) return false
    }
    if (word(i) == ",") i++
    return word(i) == ")" && word(i + 1) == "=>"
}

private fun BloodAnalysis.coversNamedFields(open: Int, variant: BloodVariant): Boolean {
    val missing = variant.fields.mapTo(mutableSetOf()) { it.name }
    var i = open + 1
    while (word(i) != "}") {
        if (word(i) == "..") {
            missing.clear()
            i++
            if (word(i) == ",") i++
            break
        }
        if (!missing.remove(word(i++))) return false
        if (word(i) == ":") {
            i++
            if (!isBinding(word(i++))) return false
        }
        if (word(i) == ",") i++ else if (word(i) != "}" && i !in lineSeparators) return false
    }
    return missing.isEmpty() && word(i) == "}" && word(i + 1) == "=>"
}

private fun isBinding(name: String): Boolean {
    if (name.startsWith('_')) return true
    return name.firstOrNull()?.isLowerCase() == true && name !in BloodWords.RESERVED && !name.startsWith("r#")
}
