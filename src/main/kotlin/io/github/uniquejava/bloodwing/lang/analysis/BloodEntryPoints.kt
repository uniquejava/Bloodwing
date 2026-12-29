package io.github.uniquejava.bloodwing.lang.analysis

internal val BloodDeclaration.entryName: String
    get() = if (namespace.isEmpty()) "main" else "$namespace.main"

internal fun BloodAnalysis.mainFunctions(): List<BloodMain> =
    mainDeclarations().map { BloodMain(offsetOf(wordAt(it.offset) + 1), it.namespace) }

internal data class BloodMain(val offset: Int, val namespace: String)
internal val mainNames = setOf("main", "r#main")

/** Named, non-generic top-level functions with an empty parameter list and a body. */
internal fun BloodAnalysis.mainDeclarations(): List<BloodDeclaration> =
    namespaces.values.asSequence().flatten().filter {
        it.kind == BloodDeclaration.Kind.FUNCTION && it.name in mainNames && !it.isPrivate &&
            it.parameters.isEmpty() && it in functionBodies.values && !isExported(it)
    }.toList()

// @export gives the function a C symbol, which excludes it from Blood program entries.
private fun BloodAnalysis.isExported(function: BloodDeclaration): Boolean {
    var i = wordAt(function.offset) - 1
    if (word(i) == "pub") i--
    while (i >= 0) {
        if (word(i) == ")") i = enclosingDelimiter(i) - 1
        if (!word(i).startsWith('@')) break
        if (word(i) == "@export") return true
        i--
    }
    return false
}
