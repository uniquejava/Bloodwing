package dev.mhartington.blood

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile

class BloodCompletionContributor : CompletionContributor(), DumbAware {
    override fun fillCompletionVariants(parameters: CompletionParameters, result: CompletionResultSet) {
        if (parameters.completionType != CompletionType.BASIC) return
        val token = parameters.position.node.elementType
        if (BloodTokenTypes.COMMENTS.contains(token) || BloodTokenTypes.STRINGS.contains(token)) return
        val source = parameters.editor.document.immutableCharSequence
        val offset = parameters.offset
        var start = offset
        while (start > 0 && source[start - 1].isNamePart()) start--
        if (start == offset && source.getOrNull(start - 1) != '.' && parameters.isAutoPopup) return
        val matches = result.withPrefixMatcher(source.subSequence(start, offset).toString())
        for (item in BloodCompletions(source, start).suggestions()) {
            var element = LookupElementBuilder.create(item.name).withTypeText(item.type, true)
            if (item.initializerField) {
                element = element.withInsertHandler { context, _ ->
                    if (context.completionChar == ':') context.setAddCompletionChar(false)
                    insertFieldSeparator(context.editor, context.tailOffset)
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

    private fun Char.isNamePart() = isLetterOrDigit() || this == '_'

    private fun insertFieldSeparator(editor: Editor, end: Int) {
        val document = editor.document
        val text = document.charsSequence
        // Tab replaces the rest of the identifier. Enter normally leaves it behind.
        var suffix = end
        while (text.getOrNull(suffix)?.isNamePart() == true) suffix++
        if (suffix > end) document.deleteString(end, suffix)

        var value = end
        while (text.getOrNull(value)?.isWhitespace() == true) value++
        if (text.getOrNull(value) == ':') {
            value++
            while (text.getOrNull(value)?.isWhitespace() == true) value++
        } else {
            document.insertString(end, ": ")
            value = end + 2
        }
        editor.caretModel.moveToOffset(value)
    }
}

class BloodDotHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (charTyped != '.' || file !is BloodFile) return Result.CONTINUE
        AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        return Result.STOP
    }
}
