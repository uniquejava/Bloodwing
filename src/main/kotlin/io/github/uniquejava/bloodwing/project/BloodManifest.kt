package io.github.uniquejava.bloodwing.project

import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis

internal data class ManifestType(val name: String, val isList: Boolean = false) {
    val label: String get() = if (isList) "[$name]" else name
}

private fun listOfType(name: String) = ManifestType(name, isList = true)
private val textType = ManifestType("str")
private val strings = listOfType("str")
private val capabilities = listOfType("Cap")
private val dependencies = listOfType("Dep")
private val grants = listOfType("Grant")
private val link = ManifestType("Link")

// Field allowlists in compiler/drive_core/workspace/manifest/parse.blood.
private val permissions = mapOf("caps" to capabilities, "allow_ffi" to ManifestType("bool"), "allow_callbacks" to strings)
private val fields = mapOf(
    "Package" to mapOf(
        "name" to textType, "trust" to ManifestType("Trust"), "version" to textType, "src" to textType, "entry" to textType,
        "caps" to capabilities, "test_caps" to capabilities, "ffi" to ManifestType("Ffi"), "windows" to ManifestType("Windows"),
        "batches" to listOfType("Batch"), "unloaded" to strings, "deps" to dependencies, "test_deps" to dependencies,
        "grants" to grants, "toolchain" to textType,
    ),
    "Workspace" to mapOf("members" to strings, "default" to strings, "grants" to grants, "toolchain" to textType),
    "Dep" to mapOf("name" to textType, "source" to ManifestType("DepSource")) + permissions,
    "Grant" to mapOf("via" to strings) + permissions,
    "Batch" to mapOf("name" to textType, "marks" to listOfType("Mark"), "include" to strings, "exclude" to strings),
    "Path" to mapOf("path" to textType),
    "Git" to listOf("url", "rev", "tag", "branch", "version", "hash", "path").associateWith { textType },
    "Windows" to listOf("icon", "product", "description", "company", "copyright").associateWith { textType },
    "Ffi" to mapOf("symbols" to strings, "common" to link, "macos" to link, "linux" to link, "windows" to link),
    "Link" to listOf("c_sources", "include_dirs", "c_flags", "libs", "lib_dirs", "frameworks", "ld_flags")
        .associateWith { strings },
)

private val selectors = setOf("rev", "tag", "branch")
private val variants = mapOf(
    "Cap" to listOf("Fs", "Net", "Process", "Env", "Stdio", "Tty", "Clock", "Random", "Db", "Scheduler"),
    "Mark" to listOf("Early", "Group", "Leaf", "Test"),
    "Trust" to listOf("User", "Compiler", "Std"),
    "DepSource" to listOf("Workspace", "Blood", "Path", "Git"),
)

internal fun BloodAnalysis.missingFields(open: Int, edited: Int): Map<String, ManifestType> {
    val tag = word(open - 1)
    val used = mutableSetOf<String>()
    forEachTopLevel(open + 1) { i ->
        if (i != edited && word(i + 1) == ":") used.add(word(i))
    }
    if (tag == "Git" && used.any { it in selectors }) used.addAll(selectors)
    return fields[tag].orEmpty() - used
}

internal data class ManifestChoices(val type: String, val names: List<String>, val needsDot: Boolean)

internal fun BloodAnalysis.manifestValues(open: Int, colon: Int, edited: Int): ManifestChoices? {
    val list = word(open) == "["
    val record = if (list) enclosingDelimiter(open) else open
    val field = fields[word(record - 1)]?.get(word(colon - 1)) ?: return null
    if (list != field.isList) return null
    val type = field.name
    val values = when (type) {
        "bool" -> listOf("true", "false")
        in fields -> listOf(type)
        else -> variants[type] ?: return null
    }
    val used = mutableSetOf<String>()
    if (list && type in variants) forEachTopLevel(open + 1) { i ->
        if (i != edited) used.add(word(i))
    }
    return ManifestChoices(type, values - used, type in variants)
}
