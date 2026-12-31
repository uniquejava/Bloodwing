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
        val addSpace = CodeStyle.getLanguageSettings(file, file.language).isLineCommentFollowedWithSpace
        val docLines = mutableSetOf<Int>()
    }

    override fun getLineCommentPrefix(): String = "//"

    override fun createLineCommentingState(start: Int, end: Int, document: Document, file: PsiFile): State {
        val offset = document.getLineStartOffset(start)
        // The preceding newline belongs to the literal even when this line starts with a hole or closer.
        return State(file, offset > 0 && file.findElementAt(offset - 1)?.node?.elementType == T.STRING)
    }

    override fun getCommentPrefix(line: Int, document: Document, state: State) = if (state.addSpace) "// " else "//"

    override fun isLineCommented(line: Int, offset: Int, document: Document, state: State): Boolean {
        when (state.file.findElementAt(offset)?.node?.elementType) {
            T.DOC_COMMENT -> state.docLines.add(line)
            T.LINE_COMMENT -> Unit
            else -> return false
        }
        return true
    }

    override fun commentLine(line: Int, offset: Int, document: Document, state: State) {
        if (state.insideString) return
        // Before a slash the result will lex as a doc comment. Add exactly what the next toggle removes.
        val prefix = when {
            !state.addSpace && document.charsSequence.getOrNull(offset) == '/' -> "///"
            else -> getCommentPrefix(line, document, state)
        }
        document.insertString(offset, prefix)
    }

    override fun uncommentLine(line: Int, offset: Int, document: Document, state: State) {
        val doc = line in state.docLines
        var end = offset + if (doc) 3 else 2
        val text = document.charsSequence
        if ((doc || state.addSpace) && text.getOrNull(end) == ' ') end++
        val lineEnd = document.getLineEndOffset(line)
        if (!doc && text.subSequence(end, lineEnd).isBlank()) {
            document.deleteString(document.getLineStartOffset(line), lineEnd)
        } else {
            document.deleteString(offset, end)
        }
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
