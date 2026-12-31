package io.github.uniquejava.bloodwing.editor

import com.intellij.application.options.CodeStyle
import com.intellij.codeInsight.generation.CommenterDataHolder
import com.intellij.codeInsight.generation.SelfManagingCommenter
import com.intellij.lang.Commenter
import com.intellij.openapi.editor.Document
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T

class BloodCommenter : Commenter, SelfManagingCommenter<BloodCommenter.State> {
    class State(val file: PsiFile, val insideString: Boolean) : CommenterDataHolder() {
        val space = CodeStyle.getLanguageSettings(file, file.language).isLineCommentFollowedWithSpace
        val docs = mutableSetOf<Int>()
    }

    override fun getLineCommentPrefix(): String = "//"
    override fun createLineCommentingState(start: Int, end: Int, document: Document, file: PsiFile): State {
        val offset = document.getLineStartOffset(start)
        val first = file.findElementAt(offset)
        // A selection including the opener can still comment out the whole string.
        return State(file, first?.node?.elementType == T.STRING && first.textRange.startOffset < offset)
    }
    override fun getCommentPrefix(line: Int, document: Document, state: State) = if (state.space) "// " else "//"

    override fun isLineCommented(line: Int, offset: Int, document: Document, state: State): Boolean {
        when (state.file.findElementAt(offset)?.node?.elementType) {
            T.DOC_COMMENT -> state.docs.add(line)
            T.LINE_COMMENT -> Unit
            else -> return false
        }
        return true
    }

    override fun commentLine(line: Int, offset: Int, document: Document, state: State) {
        if (state.insideString) return
        // Keep the outer // distinct when a selection mixes code with existing comments.
        val prefix = if (document.charsSequence.getOrNull(offset) == '/') "// " else getCommentPrefix(line, document, state)
        document.insertString(offset, prefix)
    }

    override fun uncommentLine(line: Int, offset: Int, document: Document, state: State) {
        val doc = line in state.docs
        var end = offset + if (doc) 3 else 2
        val text = document.charsSequence
        if (text.getOrNull(end) == ' ' && (doc || state.space || text.getOrNull(end + 1) == '/')) end++
        document.deleteString(offset, end)
    }

    // Blood has no block comment syntax.
    override fun getBlockCommentPrefix(): String? = null
    override fun getBlockCommentSuffix(): String? = null
    override fun getCommentedBlockCommentPrefix(): String? = null
    override fun getCommentedBlockCommentSuffix(): String? = null
    override fun createBlockCommentingState(start: Int, end: Int, document: Document, file: PsiFile) = null
    override fun getBlockCommentPrefix(start: Int, document: Document, state: State) = null
    override fun getBlockCommentSuffix(end: Int, document: Document, state: State) = null
    override fun getBlockCommentRange(start: Int, end: Int, document: Document, state: State) = null
    override fun insertBlockComment(start: Int, end: Int, document: Document, state: State) = null
    override fun uncommentBlockComment(start: Int, end: Int, document: Document, state: State) = Unit
}
