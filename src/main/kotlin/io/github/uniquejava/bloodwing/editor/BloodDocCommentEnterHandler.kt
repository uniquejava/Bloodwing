package io.github.uniquejava.bloodwing.editor

import com.intellij.codeInsight.editorActions.enter.EnterHandlerDelegate
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.actionSystem.EditorActionHandler
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.lang.syntax.BloodFile
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes

class BloodDocCommentEnterHandler : EnterHandlerDelegate {
    override fun preprocessEnter(
        file: PsiFile,
        editor: Editor,
        caretOffset: Ref<Int>,
        caretAdvance: Ref<Int>,
        dataContext: DataContext,
        originalHandler: EditorActionHandler?,
    ): EnterHandlerDelegate.Result {
        val offset = caretOffset.get()
        if (file !is BloodFile || offset < 3) return EnterHandlerDelegate.Result.Continue
        val token = editor.highlighter.createIterator(offset - 1)
        if (token.atEnd() || token.tokenType != BloodTokenTypes.DOC_COMMENT || offset < token.start + 3) {
            return EnterHandlerDelegate.Result.Continue
        }
        val document = editor.document
        val start = document.getLineStartOffset(document.getLineNumber(offset))
        val indent = document.charsSequence.substring(start, token.start)
        if (indent.isNotBlank()) return EnterHandlerDelegate.Result.Continue
        val continuation = "\n$indent/// "
        val suffix = if (document.charsSequence.getOrNull(offset) == ' ') offset + 1 else offset
        document.replaceString(offset, suffix, continuation)
        editor.caretModel.moveToOffset(offset + continuation.length)
        return EnterHandlerDelegate.Result.Stop
    }
}
