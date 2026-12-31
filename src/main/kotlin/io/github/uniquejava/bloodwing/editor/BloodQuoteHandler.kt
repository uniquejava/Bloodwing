package io.github.uniquejava.bloodwing.editor

import com.intellij.codeInsight.editorActions.MultiCharQuoteHandler
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.highlighter.HighlighterIterator
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.util.text.CharArrayUtil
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
            T.OPERATOR, T.COLON, T.COMMA, T.SEMICOLON, T.KEYWORD -> "\"\"\""
            else -> null
        }
    }

    override fun insertClosingQuote(editor: Editor, offset: Int, file: PsiFile, closingQuote: CharSequence) {
        val document = editor.document
        val line = document.getLineNumber(offset)
        val text = document.charsSequence
        val lineEnd = document.getLineEndOffset(line)
        val closer = if (CharArrayUtil.shiftForward(text, offset, " \t") == lineEnd && lineEnd < text.length) {
            existingClosingLine(editor, lineEnd)
        } else null
        if (closer != null && closer > line + 1) return

        // Blood strips the closing margin from the value. Match it exactly, including tabs.
        val start = document.getLineStartOffset(closer ?: line)
        val indent = text.substring(start, CharArrayUtil.shiftForward(text, start, " \t"))
        val closingLine = if (closer == null) "\n$indent$closingQuote" else ""
        document.insertString(offset, "\n$indent$closingLine")
        editor.caretModel.moveToOffset(offset + 1 + indent.length)
    }

    // An incomplete block can swallow code up to another block's delimiter. Only reuse
    // a closer when the body has no bare triple quotes and fits its closing margin.
    private fun existingClosingLine(editor: Editor, lineEnd: Int): Int? {
        val document = editor.document
        val text = document.charsSequence
        val token = editor.highlighter.createIterator(lineEnd)
        var holes = 0
        while (!token.atEnd()) {
            when (token.tokenType) {
                T.INTERPOLATION_START -> holes++
                T.INTERPOLATION_END -> holes--
                T.STRING_END -> if (holes == 0) break
                T.STRING -> if (holes == 0 && token.end < text.length &&
                    CharArrayUtil.indexOf(text, "\"\"\"", token.start, token.end) >= 0
                ) return null
            }
            token.advance()
        }
        if (token.atEnd()) return null

        val closer = document.getLineNumber(token.start)
        val margin = text.substring(document.getLineStartOffset(closer), token.start)
        for (line in document.getLineNumber(lineEnd) + 1 until closer) {
            val start = document.getLineStartOffset(line)
            if (CharArrayUtil.regionMatches(text, start, margin)) continue
            if (CharArrayUtil.shiftForward(text, start, " \t") < document.getLineEndOffset(line)) return null
        }
        return closer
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
