package io.github.uniquejava.bloodwing.ide.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.editor.bloodIndent
import io.github.uniquejava.bloodwing.index.packageEntries
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T
import io.github.uniquejava.bloodwing.project.manifestValues
import io.github.uniquejava.bloodwing.project.missingFields
import io.github.uniquejava.bloodwing.project.skipManifestTrivia
import io.github.uniquejava.bloodwing.project.sourceDirectories
import io.github.uniquejava.bloodwing.project.workspaceOwnsPin
import io.github.uniquejava.bloodwing.toolchain.installedToolchainVersion

internal fun PsiFile.manifestRoot() = when (name) {
    "package.blood" -> "Package"
    "workspace.blood" -> "Workspace"
    else -> null
}

private fun PsiFile.canPin() = name == "workspace.blood" || virtualFile?.workspaceOwnsPin() != true

internal fun completeManifestString(parameters: CompletionParameters, result: CompletionResultSet) {
    val file = parameters.originalFile
    val root = file.manifestRoot() ?: return
    val document = parameters.editor.document
    val text = document.immutableCharSequence
    val offset = parameters.offset
    val analysis = BloodAnalysis.current(document, file.virtualFile?.url ?: file.name)
    val caret = analysis.wordAt(offset)
    // An ordinary literal consists of its two quotes and at most one plain content token.
    val quote = (caret - 1 downTo caret - 2).firstOrNull {
        analysis.word(it) == "\"" && analysis.word(it - 1) == ":" && text[analysis.offsetOf(it)] == '"'
    } ?: return
    val start = analysis.offsetOf(quote) + 1
    val end = analysis.stringEnds[quote]?.let(analysis::offsetOf) ?: offset
    if (offset !in start..end || text.subSequence(start, end).any { it in "\n\r\"\\$" }) return
    val open = analysis.enclosingDelimiter(quote)
    if (analysis.word(open - 1) != root) return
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
    val first = if (analysis.word(0) == ".") 1 else 0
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
    val previous = if (dot) caret - 2 else caret - 1
    val list = analysis.word(open) == "["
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
            result.addElement(manifestItem(name, choices.type, body, choices.needsDot && !dot))
        }
        return true
    }
    if (dot || analysis.word(open) != "{") return true
    for ((name, type) in analysis.missingFields(open, edited)) {
        if (name == "toolchain" && !file.canPin()) continue
        val body = when {
            type.startsWith("[") -> "[|]"
            type == "str" -> "\"|\""
            else -> "|"
        }
        result.addElement(manifestItem(name, type, ": $body"))
    }
    return true
}

// The marker separates the text before and after the caret in a fixed template.
private fun manifestItem(name: String, type: String, body: String, dot: Boolean = false): LookupElementBuilder =
    LookupElementBuilder.create(name).withTypeText(type, true).withInsertHandler { context, _ ->
        insertBody(context, body)
        if (dot) context.document.insertString(context.startOffset, ".")
        if (name in setOf("toolchain", "src", "entry") || type.startsWith("[") || body == ": |") {
            AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
        }
    }

private fun insertBody(context: InsertionContext, body: String) {
    val document = context.document
    val end = context.tailOffset
    val text = document.charsSequence
    val lexer = BloodLexer()
    lexer.start(text, context.startOffset, text.length, 0)
    val nameEnd = lexer.tokenEnd
    lexer.advance()
    lexer.skipManifestTrivia()
    val field = body.startsWith(':')
    if (field && context.completionChar == ':') context.setAddCompletionChar(false)
    if (field && lexer.tokenType == T.COLON || !field && lexer.tokenType == T.LBRACE) {
        lexer.advance()
        lexer.skipManifestTrivia()
        val target = lexer.tokenStart - (nameEnd - end)
        document.deleteString(end, nameEnd)
        context.editor.caretModel.moveToOffset(target)
        return
    }
    val comma = lexer.tokenType != null && lexer.tokenType !in setOf(T.COMMA, T.RBRACE, T.RBRACKET) &&
        '\n' !in text.subSequence(nameEnd, lexer.tokenStart)
    val suffix = if (comma) "," else ""
    document.replaceString(end, nameEnd, body.replace("|", "") + suffix)
    context.editor.caretModel.moveToOffset(end + body.substringBefore('|').length)
}
