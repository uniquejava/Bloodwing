package io.github.uniquejava.bloodwing.ide.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.editor.bloodIndent
import io.github.uniquejava.bloodwing.index.packageEntries
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.project.manifestValues
import io.github.uniquejava.bloodwing.project.missingFields
import io.github.uniquejava.bloodwing.project.owningWorkspace
import io.github.uniquejava.bloodwing.project.sourceDirectories
import io.github.uniquejava.bloodwing.toolchain.installedToolchainVersion

internal fun PsiFile.manifestRoot() = when (name) {
    "package.blood" -> "Package"
    "workspace.blood" -> "Workspace"
    else -> null
}

private fun BloodAnalysis.manifestHead() = if (word(0) == ".") 1 else 0

private fun PsiFile.canPin() = name == "workspace.blood" || virtualFile?.parent?.owningWorkspace() == null

internal fun completeManifestString(parameters: CompletionParameters, result: CompletionResultSet) {
    val file = parameters.originalFile
    val root = file.manifestRoot() ?: return
    val document = parameters.editor.document
    val text = document.immutableCharSequence
    val offset = parameters.offset
    val analysis = BloodAnalysis.current(document, file.virtualFile?.url ?: file.name)
    val caret = analysis.wordAt(offset)
    // Only plain literal values can name a directory, entry point or toolchain.
    val quote = (caret - 1 downTo caret - 2).firstOrNull {
        analysis.word(it) == "\"" && analysis.word(it - 1) == ":" && text[analysis.offsetOf(it)] == '"'
    } ?: return
    val start = analysis.offsetOf(quote) + 1
    val end = analysis.stringEnds[quote]?.let(analysis::offsetOf) ?: offset
    if (offset !in start..end || text.subSequence(start, end).any { it in "\n\r\"\\$" }) return
    val open = analysis.enclosingDelimiter(quote)
    if (open != analysis.manifestHead() + 1 || analysis.word(open - 1) != root) return
    val field = analysis.word(quote - 2)
    val prefix = text.subSequence(start, offset).toString()
    val values = when (field) {
        "src" -> if (root == "Package") file.virtualFile?.sourceDirectories(prefix).orEmpty() else emptyList()
        "entry" -> if (root == "Package") file.packageEntries() else emptyList()
        "toolchain" -> if (file.canPin()) listOfNotNull(installedToolchainVersion()) else emptyList()
        else -> return
    }
    val matches = result.withPrefixMatcher(prefix)
    for (value in values) {
        matches.addElement(LookupElementBuilder.create(value).withTypeText(field, true).withInsertHandler { context, _ ->
            val tail = context.tailOffset
            val suffix = context.document.charsSequence
            var last = tail
            while (last < suffix.length && suffix[last] !in "\"\n\r\\$") last++
            if (last > tail && end > offset) context.document.deleteString(tail, last)
        })
    }
}

internal fun completeManifest(file: PsiFile, analysis: BloodAnalysis, start: Int, result: CompletionResultSet): Boolean {
    val root = file.manifestRoot() ?: return false
    val caret = analysis.wordAt(start)
    val first = analysis.manifestHead()
    if (caret == first && analysis.word(first).let { it.isEmpty() || root.startsWith(it, ignoreCase = true) }) {
        val field = if (root == "Package") "name: \"|\"" else "members: [\"|\"]"
        val body = " {\n" + bloodIndent(file.project) + field + "\n}"
        result.addElement(manifestItem(root, "manifest", body))
        return true
    }
    if (analysis.word(first) != root || analysis.word(first + 1) != "{") return false
    val open = analysis.enclosingDelimiter(caret)
    if (open < 0) return true
    val edited = if (analysis.startsAt(caret, start)) caret else -1
    val dot = analysis.word(caret - 1) == "."
    val previous = when {
        !dot -> caret - 1
        analysis.word(caret - 2) == "DepSource" -> caret - 3
        else -> caret - 2
    }
    val list = analysis.word(open) == "["
    val itemStart = if (dot) analysis.offsetOf(caret - 1) else start
    val separate = previous > open && analysis.word(previous) !in setOf(",", ":") &&
        !analysis.startsLine(previous + 1, itemStart)
    val commaBefore = if (separate) itemStart else null
    if (!dot && analysis.word(open - 1) == root && analysis.word(previous) == ":" &&
        analysis.word(previous - 1) == "toolchain" && analysis.word(caret) != "\"" && file.canPin()
    ) {
        val version = installedToolchainVersion() ?: return true
        result.addElement(LookupElementBuilder.create(version).withTypeText("toolchain", true)
            .withInsertHandler { context, _ ->
                val startOffset = context.startOffset
                context.document.replaceString(startOffset, context.tailOffset, "\"$version\"")
                context.editor.caretModel.moveToOffset(startOffset + 1 + version.length)
            })
        return true
    }
    if (list || analysis.word(previous) == ":") {
        val choices = analysis.manifestValues(open, if (list) open - 1 else previous, edited) ?: return true
        for (name in choices.names) {
            val body = when (name) {
                "Dep" -> " { name: \"|\", source: .Blood }"
                "Batch" -> " { name: \"|\" }"
                "Grant" -> " { via: [\"|\", \"\"], caps: [] }"
                "Path" -> " { path: \"|\" }"
                "Git" -> " { url: \"|\" }"
                "Link", "Windows", "Ffi" -> " { | }"
                else -> ""
            }
            result.addElement(manifestItem(name, choices.type, body, choices.needsDot && !dot, commaBefore))
        }
        return true
    }
    if (dot || analysis.word(open) != "{") return true
    val directory = file.virtualFile?.parent
    val workspace = if (analysis.word(open - 1) == "Package") directory?.owningWorkspace() else null
    for ((name, type) in analysis.missingFields(open, edited)) {
        if (workspace != null && (name == "toolchain" || name == "grants" && directory != workspace)) continue
        val body = when {
            type.isList -> "[|]"
            type.name == "str" -> "\"|\""
            else -> "|"
        }
        val popup = type.isList || type.name != "str" || name in setOf("toolchain", "src", "entry")
        result.addElement(manifestItem(name, type.label, ": $body", commaBefore = commaBefore, popup = popup))
    }
    return true
}

// The marker separates the text before and after the caret in a fixed template.
private fun manifestItem(
    name: String, type: String, body: String, dot: Boolean = false, commaBefore: Int? = null, popup: Boolean = false,
): LookupElementBuilder =
    LookupElementBuilder.create(name).withTypeText(type, true).withInsertHandler { context, _ ->
        context.insertAfterName(body.substringBefore('|'), body.substringAfter('|', ""), separateValues = true)
        if (dot) context.document.insertString(context.startOffset, ".")
        if (commaBefore != null) {
            var at = commaBefore
            while (at > 0 && context.document.charsSequence[at - 1] in " \t") at--
            context.document.insertString(at, if (at == commaBefore) ", " else ",")
        }
        if (popup) {
            AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
        }
    }
