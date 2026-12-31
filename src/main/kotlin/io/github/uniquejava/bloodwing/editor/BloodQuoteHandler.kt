package io.github.uniquejava.bloodwing.editor

import com.intellij.codeInsight.editorActions.MultiCharQuoteHandler
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.util.text.CharArrayUtil
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T

class BloodQuoteHandler : MultiCharQuoteHandler {
    override fun getClosingQuote(iterator: HighlighterIterator, offset: Int): CharSequence? {
        // The iterator can point to the text after the character just typed.
        if (iterator.start == offset) iterator.retreat()
        if (iterator.atEnd() || iterator.tokenType != T.STRING_START || iterator.start != offset - 3) return null
        if (iterator.start == 0) return "\"\"\""
        iterator.retreat()
        return when (iterator.tokenType) {
            TokenType.WHITE_SPACE, T.LPAREN, T.LBRACKET, T.LBRACE, T.INTERPOLATION_START,
            T.OPERATOR, T.COLON, T.COMMA, T.KEYWORD -> "\"\"\""
            else -> null
        }
    }

    override fun insertClosingQuote(editor: Editor, offset: Int, file: PsiFile, closingQuote: CharSequence) {
        val document = editor.document
        val line = document.getLineNumber(offset)
        val start = document.getLineStartOffset(line)
        val text = document.charsSequence
        // Blood strips the closing margin from the value. Match it exactly, including tabs.
        val indent = text.substring(start, CharArrayUtil.shiftForward(text, start, " \t"))
        val closer = if (offset == document.getLineEndOffset(line)) existingCloser(text, offset) else null
        if (closer != null && document.getLineNumber(closer) > line + 1) return
        val end = if (closer == null) "\n$indent$closingQuote" else ""
        document.insertString(offset, "\n$indent$end")
        editor.caretModel.moveToOffset(offset + 1 + indent.length)
    }

    // After typing the opener, the highlighter can mistake a later block for our closer.
    // Read the suffix as it was before the edit. Only reuse a lone delimiter on its own line.
    private fun existingCloser(text: CharSequence, offset: Int): Int? {
        if (text.indexOf("\"\"\"", offset) < 0) return null
        val lexer = BloodLexer()
        lexer.start(text, offset, text.length, 0)
        var candidate: Int? = null
        while (lexer.tokenType != null) {
            if (lexer.tokenEnd - lexer.tokenStart == 3) {
                when (lexer.tokenType) {
                    T.STRING_START -> {
                        val before = CharArrayUtil.shiftBackward(text, lexer.tokenStart - 1, " \t")
                        if (before < 0 || text[before] != '\n') return null
                        candidate = lexer.tokenStart
                    }
                    T.STRING_END -> return null
                }
            }
            lexer.advance()
        }
        return candidate
    }

    override fun isOpeningQuote(iterator: HighlighterIterator, offset: Int): Boolean = when (iterator.tokenType) {
        T.STRING_START -> !iterator.text().endsWith("\"\"\"") && offset == iterator.end - 1
        T.STRING -> iterator.text().startsWith("r\"") && offset == iterator.start + 1
        TokenType.BAD_CHARACTER, T.CHAR -> iterator.text()[0] == '\'' && offset == iterator.start
        else -> false
    }

    override fun isClosingQuote(iterator: HighlighterIterator, offset: Int): Boolean = when (iterator.tokenType) {
        T.STRING_END -> iterator.end - iterator.start == 1
        T.STRING -> iterator.text().startsWith("r\"") && offset == iterator.end - 1 && offset > iterator.start + 1
        T.CHAR -> offset == iterator.end - 1
        // The second quote of an empty `''`.
        TokenType.BAD_CHARACTER -> offset > 0 && iterator.text() == "'" && iterator.document.charsSequence[offset - 1] == '\''
        else -> false
    }

    /**
     * A string may span lines, so an unclosed one swallows the file up to the next quote and looks closed.
     * Go by what follows the caret instead.
     */
    override fun hasNonClosedLiteral(editor: Editor, iterator: HighlighterIterator, offset: Int): Boolean {
        val next = editor.document.charsSequence.getOrNull(offset + 1) ?: return true
        return next.isWhitespace() || next in ")]},;:."
    }

    override fun isInsideLiteral(iterator: HighlighterIterator): Boolean = iterator.tokenType in T.STRINGS

    private fun HighlighterIterator.text(): String = document.charsSequence.subSequence(start, end).toString()
}
