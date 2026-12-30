package io.github.uniquejava.bloodwing.ide.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.Lookup
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.template.Template
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ex.EditorEx
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.util.text.CharArrayUtil
import io.github.uniquejava.bloodwing.editor.bloodIndent
import io.github.uniquejava.bloodwing.index.siblingDeclarations
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.syntax.BloodFile
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes

private const val MAIN_SIGNATURE = "pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError }"
private const val FIELD_TEMPLATE = "bloodwing.fillRequiredFields"

private fun Char.isNamePart() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '_'

class BloodCompletionContributor : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        if (parameters.completionType != CompletionType.BASIC) return
        val token = parameters.position.node.elementType
        if (BloodTokenTypes.COMMENTS.contains(token)) return
        if (BloodTokenTypes.STRINGS.contains(token)) {
            completeManifestString(parameters, result)
            return
        }
        val source = parameters.editor.document.immutableCharSequence
        val offset = parameters.offset
        var start = offset
        while (start > 0 && source[start - 1].isNamePart()) start--
        val prefix = source.subSequence(start, offset).toString()
        // A numeric value like 2 can fuzzy-match f32 and steal Tab from a live template.
        if (parameters.isAutoPopup && prefix.firstOrNull()?.isDigit() == true) return
        val matches = result.withPrefixMatcher(prefix)
        val file = parameters.originalFile
        val analysis = BloodAnalysis.current(parameters.editor.document, file.virtualFile?.url ?: file.name)
        if (completeManifest(file, analysis, start, matches)) return
        val completions = BloodCompletions(analysis, file::siblingDeclarations, start)
        val items = completions.suggestions(hasPrefix = prefix.isNotEmpty(), autoPopup = parameters.isAutoPopup)
        if (parameters.isAutoPopup && prefix.isNotEmpty() &&
            TemplateManager.getInstance(file.project).getActiveTemplate(parameters.editor)?.key == FIELD_TEMPLATE
        ) {
            // Once a value is complete, leave Tab to the template even if longer names also match.
            if (items.any { it.name == prefix && it.args == null && !it.initializerField }) return
            matches.restartCompletionOnAnyPrefixChange()
        }
        for (item in items) {
            val replaceName = item.snippet == Snippet.Variant || item.snippet == Snippet.Attribute
            var element = LookupElementBuilder.create(item.name).withTypeText(item.type, true)
            if (item.name.startsWith("std.")) element = element.withLookupString(item.name.substringAfterLast('.'))
            if (item.snippet == Snippet.Main) {
                element = element.withTailText("  $MAIN_SIGNATURE", true).withInsertHandler { context, _ ->
                    if (acceptsTemplate(context)) startTemplate(context) {
                        addTextSegment("$MAIN_SIGNATURE {\n" + bloodIndent(context.project))
                        addEndVariable()
                        addTextSegment("\n}")
                    }
                }
            } else if (item.snippet is Output) {
                val output = item.snippet
                val preview = "${item.name}  ${output.beforeMessage}…${output.afterMessage}"
                val stream = if (output == Output.ERROR) "stderr" else "stdout"
                val print = element.withPresentableText(preview).withTailText("  $stream", true)
                    .withInsertHandler { context, _ ->
                        if (acceptsTemplate(context)) startTemplate(context) {
                            addTextSegment(output.beforeMessage)
                            addVariableSegment("message")
                            addVariable("message", "", "\"\"", true)
                            addTextSegment(output.afterMessage)
                            addEndVariable()
                        }
                    }
                val priority = if (output == Output.LINE) 1.0 else 0.0
                matches.addElement(PrioritizedLookupElement.withPriority(print, priority))
                continue
            } else if (item.snippet == Snippet.EffectValue) {
                val wrapped = "{ " + item.name + " }"
                element = element.withPresentableText(wrapped).withInsertHandler { context, _ ->
                    val from = context.startOffset
                    context.document.replaceString(from, context.tailOffset, wrapped)
                    context.editor.caretModel.moveToOffset(from + wrapped.length)
                }
            } else if (item.snippet == Snippet.EffectKeyword) {
                element = element.withTailText(" { … }", true).withInsertHandler { context, _ ->
                    if (context.completionChar == ' ') context.setAddCompletionChar(false)
                    val end = context.tailOffset
                    context.document.insertString(end, " {  }")
                    context.editor.caretModel.moveToOffset(end + 3)
                    AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
                }
            } else if (item.fillFields.isNotEmpty()) {
                val action = element.withInsertHandler { context, _ -> fillFields(context, item.fillFields) }
                val priority = if (parameters.isAutoPopup) 1.0 else -1.0
                matches.addElement(PrioritizedLookupElement.withPriority(action, priority))
                continue
            } else if (item.initializerField) {
                element = element.withInsertHandler { context, _ ->
                    context.insertAfterName(": ")
                }
            } else if (item.snippet is Snippet.RecordVariant) {
                element = element.withTailText(" { ${item.args} }", true).withInsertHandler { context, _ ->
                    context.insertAfterName(" { ", " }", reuseDelimiter = item.snippet.reuseFields)
                }
            } else if (item.args != null || replaceName) {
                if (item.args != null) element = element.withTailText("(${item.args})", true)
                element = element.withInsertHandler { context, _ ->
                    val end = context.tailOffset
                    if (replaceName) {
                        // Enter can leave the rest of the name before existing arguments.
                        val source = context.document.charsSequence
                        var suffix = end
                        while (suffix < source.length && source[suffix].isNamePart()) suffix++
                        if (suffix > end) context.document.deleteString(end, suffix)
                    }
                    if (item.args == null) return@withInsertHandler
                    if (context.completionChar == '(') context.setAddCompletionChar(false)
                    val text = context.document.charsSequence
                    var open = if (item.snippet == Snippet.Attribute) {
                        // Blood allows comments and line breaks before an attribute's arguments.
                        val lexer = BloodLexer()
                        lexer.start(text, end, text.length, 0)
                        lexer.skipTrivia()
                        lexer.tokenStart
                    } else {
                        CharArrayUtil.shiftForward(text, end, " \t")
                    }
                    if (text.getOrNull(open) != '(') {
                        open = end
                        context.document.insertString(open, "()")
                    }
                    val empty = context.document.charsSequence.getOrNull(open + 1) == ')'
                    val enterArguments = item.snippet == Snippet.Attribute || item.args.isNotEmpty() || !empty
                    context.editor.caretModel.moveToOffset(open + if (enterArguments) 1 else 2)
                    if (item.snippet == Snippet.Attribute) {
                        AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
                    } else if (enterArguments) {
                        AutoPopupController.getInstance(context.project).autoPopupParameterInfo(context.editor, null)
                    }
                }
            }
            matches.addElement(element)
        }
    }

    private fun startTemplate(context: InsertionContext, key: String = "", build: Template.() -> Unit) {
        val start = context.startOffset
        context.document.deleteString(start, context.tailOffset)
        context.editor.caretModel.moveToOffset(start)
        val manager = TemplateManager.getInstance(context.project)
        val template = manager.createTemplate(key, "")
        template.isToReformat = false
        template.setToIndent(false)
        template.build()
        manager.startTemplate(context.editor, template)
    }

    private fun acceptsTemplate(context: InsertionContext) = when (context.completionChar) {
        Lookup.NORMAL_SELECT_CHAR, Lookup.REPLACE_SELECT_CHAR, Lookup.AUTO_INSERT_SELECT_CHAR -> true
        else -> false
    }

    private fun fillFields(context: InsertionContext, fields: List<String>) = startTemplate(context, FIELD_TEMPLATE) {
        val start = context.editor.caretModel.offset
        val document = context.document
        val line = document.getLineNumber(start)
        val text = document.charsSequence
        val prefix = text.subSequence(document.getLineStartOffset(line), start)
        val separator = if (prefix.isBlank()) ",\n$prefix" else ", "
        val suffix = text.subSequence(start, document.getLineEndOffset(line)).trimStart()
        val needsComma = suffix.isNotEmpty() && suffix.first() !in ",}" && !suffix.startsWith("//")
        fields.forEachIndexed { index, name ->
            if (index > 0) addTextSegment(separator)
            addTextSegment("$name: ")
            addVariableSegment("value$index")
            addVariable("value$index", "", "\"\"", true)
        }
        addEndVariable()
        if (needsComma) addTextSegment(",")
    }
}

private fun BloodLexer.skipTrivia() {
    while (tokenType == TokenType.WHITE_SPACE || BloodTokenTypes.COMMENTS.contains(tokenType)) advance()
}

/** Tab replaces the rest of a name. Enter leaves that suffix for us to remove. */
internal fun InsertionContext.insertAfterName(
    beforeCaret: String, afterCaret: String = "", separateValues: Boolean = false, reuseDelimiter: Boolean = true,
) {
    val end = tailOffset
    val text = document.charsSequence
    val lexer = BloodLexer()
    lexer.start(text, startOffset, text.length, 0)
    val nameEnd = lexer.tokenEnd
    lexer.advance()
    lexer.skipTrivia()
    val field = beforeCaret.startsWith(':')
    if (field && completionChar == ':') setAddCompletionChar(false)
    val delimiter = if (field) BloodTokenTypes.COLON else BloodTokenTypes.LBRACE
    if (reuseDelimiter && lexer.tokenType == delimiter) {
        lexer.advance()
        lexer.skipTrivia()
        val value = lexer.tokenStart - (nameEnd - end)
        if (nameEnd > end) document.deleteString(end, nameEnd)
        editor.caretModel.moveToOffset(value)
        return
    }
    val comma = separateValues && lexer.tokenType != null &&
        lexer.tokenType !in setOf(BloodTokenTypes.COMMA, BloodTokenTypes.RBRACE, BloodTokenTypes.RBRACKET) &&
        '\n' !in text.subSequence(nameEnd, lexer.tokenStart)
    val suffix = if (comma) "," else ""
    document.replaceString(end, nameEnd, beforeCaret + afterCaret + suffix)
    editor.caretModel.moveToOffset(end + beforeCaret.length)
}

class BloodAutoPopupHandler : TypedHandlerDelegate() {
    private val effectPrefix = Regex("""\b(?:needs|fails)(?:\s*\{(?:[^{}]*,)?)?\s*$""")

    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (file !is BloodFile) return Result.CONTINUE
        if (file.manifestRoot() != null && charTyped in "\"[") {
            AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
            return Result.STOP
        }
        if (charTyped != '.' && charTyped != '@') {
            if (charTyped !in " {(,") return Result.CONTINUE
            val end = editor.caretModel.offset
            val doc = editor.document
            val start = doc.getLineStartOffset(doc.getLineNumber(end))
            val prefix = doc.charsSequence.subSequence(start, end)
            val trigger = when (charTyped) {
                '{' -> prefix.trimEnd().lastOrNull()?.isNamePart() == true
                ' ' -> (file.manifestRoot() != null && prefix.trimEnd().endsWith(':')) ||
                    effectPrefix.containsMatchIn(prefix) || triggersDerive(editor, end, charTyped)
                else -> triggersDerive(editor, end, charTyped)
            }
            if (!trigger) return Result.CONTINUE
        }
        AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        return Result.STOP
    }

    // A derive list may span lines. Use the editor's tokens without analysing the file on every space.
    private fun triggersDerive(editor: Editor, end: Int, typed: Char): Boolean {
        val text = editor.document.charsSequence
        val last = CharArrayUtil.shiftBackward(text, end - 1, " \t\r\n")
        if (last < 0 || (typed == ' ' && text[last] !in "(,")) return false
        val token = (editor as? EditorEx)?.highlighter?.createIterator(last) ?: return false
        var foundOpen = typed == '('
        while (!token.atEnd()) {
            val kind = token.tokenType
            when {
                kind == TokenType.WHITE_SPACE || kind in BloodTokenTypes.COMMENTS -> Unit
                foundOpen -> return kind == BloodTokenTypes.ATTRIBUTE && text.substring(token.start, token.end) == "@derive"
                kind == BloodTokenTypes.LPAREN -> foundOpen = true
                kind == BloodTokenTypes.COMMA || kind == BloodTokenTypes.DOT || text[token.start].isNamePart() -> Unit
                else -> return false
            }
            token.retreat()
        }
        return false
    }
}
