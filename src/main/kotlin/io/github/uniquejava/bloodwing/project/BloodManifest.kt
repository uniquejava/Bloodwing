package io.github.uniquejava.bloodwing.project

import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis

// Field allowlists in compiler/drive_core/workspace/manifest/parse.blood.
private val permissions = mapOf("caps" to "[Cap]", "allow_ffi" to "bool", "allow_callbacks" to "[str]")
private val fields = mapOf(
    "Package" to mapOf(
        "name" to "str", "trust" to "Trust", "version" to "str", "src" to "str", "entry" to "str",
        "caps" to "[Cap]", "test_caps" to "[Cap]", "ffi" to "Ffi", "windows" to "Windows",
        "batches" to "[Batch]", "unloaded" to "[str]", "deps" to "[Dep]", "test_deps" to "[Dep]",
        "grants" to "[Grant]", "toolchain" to "str",
    ),
    "Workspace" to mapOf("members" to "[str]", "default" to "[str]", "grants" to "[Grant]", "toolchain" to "str"),
    "Dep" to mapOf("name" to "str", "source" to "DepSource") + permissions,
    "Grant" to mapOf("via" to "[str]") + permissions,
    "Batch" to mapOf("name" to "str", "marks" to "[Mark]", "include" to "[str]", "exclude" to "[str]"),
    "Path" to mapOf("path" to "str"),
    "Git" to listOf("url", "rev", "tag", "branch", "version", "hash", "path").associateWith { "str" },
    "Windows" to listOf("icon", "product", "description", "company", "copyright").associateWith { "str" },
    "Ffi" to mapOf("symbols" to "[str]", "common" to "Link", "macos" to "Link", "linux" to "Link", "windows" to "Link"),
    "Link" to listOf("c_sources", "include_dirs", "c_flags", "libs", "lib_dirs", "frameworks", "ld_flags")
        .associateWith { "[str]" },
)

private val selectors = setOf("rev", "tag", "branch")
private val variants = mapOf(
    "Cap" to listOf("Fs", "Net", "Process", "Env", "Stdio", "Tty", "Clock", "Random", "Db", "Scheduler"),
    "Mark" to listOf("Early", "Group", "Leaf", "Test"),
    "Trust" to listOf("User", "Compiler", "Std"),
    "DepSource" to listOf("Workspace", "Blood", "Path", "Git"),
)

internal fun BloodAnalysis.missingFields(open: Int, edited: Int): Map<String, String> {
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
    if (list != field.startsWith("[")) return null
    val type = field.removeSurrounding("[", "]")
    val values = when (type) {
        "bool" -> listOf("true", "false")
        in fields -> listOf(type)
        else -> variants[type] ?: return null
    }
    val used = mutableSetOf<String>()
    if (list && type in variants) forEachTopLevel(open + 1) { i ->
        if (i != edited && word(i - 1) == ".") used.add(word(i))
    }
    return ManifestChoices(type, values - used, type in variants)
}
