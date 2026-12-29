package dev.mhartington.blood

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.codeInsight.template.TemplateManager
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType

class BloodCompletionContributor : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        if (parameters.completionType != CompletionType.BASIC) return
        val token = parameters.position.node.elementType
        if (BloodTokenTypes.COMMENTS.contains(token) || BloodTokenTypes.STRINGS.contains(token)) return
        val source = parameters.editor.document.immutableCharSequence
        val offset = parameters.offset
        var start = offset
        while (start > 0 && (source[start - 1].isLetterOrDigit() || source[start - 1] == '_')) start--
        if (start == offset && source.getOrNull(start - 1) != '.' && parameters.isAutoPopup) return
        val matches = result.withPrefixMatcher(source.subSequence(start, offset).toString())
        for (item in BloodCompletions(source, start).suggestions(allowFill = start == offset)) {
            var element = LookupElementBuilder.create(item.name).withTypeText(item.type, true)
            if (item.fillFields.isNotEmpty()) {
                val action = element.withInsertHandler { context, _ -> fillFields(context, item.fillFields) }
                matches.addElement(PrioritizedLookupElement.withPriority(action, -1.0))
                continue
            } else if (item.initializerField) {
                element = element.withInsertHandler { context, _ ->
                    if (context.completionChar == ':') context.setAddCompletionChar(false)
                    insertFieldSeparator(context)
                }
            } else if (item.args != null) {
                element = element.withTailText("(${item.args})", true).withInsertHandler { context, _ ->
                    val end = context.tailOffset
                    if (context.completionChar == '(') context.setAddCompletionChar(false)
                    val existing = context.document.charsSequence.getOrNull(end) == '('
                    if (!existing) context.document.insertString(end, "()")
                    val empty = context.document.charsSequence.getOrNull(end + 1) == ')'
                    context.editor.caretModel.moveToOffset(end + if (item.args.isEmpty() && empty) 2 else 1)
                }
            }
            matches.addElement(element)
        }
    }

    private fun fillFields(context: InsertionContext, fields: List<String>) {
        val start = context.startOffset
        val document = context.document
        document.deleteString(start, context.tailOffset)
        context.editor.caretModel.moveToOffset(start)
        val line = document.getLineNumber(start)
        val text = document.charsSequence
        val prefix = text.subSequence(document.getLineStartOffset(line), start)
        val separator = if (prefix.isBlank()) ",\n$prefix" else ", "
        val suffix = text.subSequence(start, document.getLineEndOffset(line)).trimStart()
        val needsComma = suffix.isNotEmpty() && suffix.first() !in ",}" && !suffix.startsWith("//")
        val manager = TemplateManager.getInstance(context.project)
        val template = manager.createTemplate("", "")
        template.isToReformat = false
        template.setToIndent(false)
        fields.forEachIndexed { index, name ->
            if (index > 0) template.addTextSegment(separator)
            template.addTextSegment("$name: ")
            template.addVariableSegment("value$index")
            template.addVariable("value$index", "", "\"\"", true)
        }
        template.addEndVariable()
        if (needsComma) template.addTextSegment(",")
        manager.startTemplate(context.editor, template)
    }

    private fun insertFieldSeparator(context: InsertionContext) {
        val document = context.document
        val end = context.tailOffset
        val lexer = BloodLexer()
        lexer.start(document.charsSequence, context.startOffset, document.textLength, 0)
        fun nextToken() {
            do {
                lexer.advance()
            } while (lexer.tokenType == TokenType.WHITE_SPACE || BloodTokenTypes.COMMENTS.contains(lexer.tokenType))
        }

        // Tab replaces the rest of the identifier. Enter normally leaves it behind.
        val nameEnd = lexer.tokenEnd
        nextToken()
        if (lexer.tokenType == BloodTokenTypes.COLON) {
            nextToken()
            val value = lexer.tokenStart - (nameEnd - end)
            if (nameEnd > end) document.deleteString(end, nameEnd)
            context.editor.caretModel.moveToOffset(value)
        } else {
            document.replaceString(end, nameEnd, ": ")
            context.editor.caretModel.moveToOffset(end + 2)
        }
    }
}

class BloodDotHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped != '.' || file !is BloodFile) return Result.CONTINUE
        AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        return Result.STOP
    }
}
