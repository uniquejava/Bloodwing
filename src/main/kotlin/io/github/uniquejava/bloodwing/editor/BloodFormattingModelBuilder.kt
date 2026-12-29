package io.github.uniquejava.bloodwing.editor

import com.intellij.formatting.Block
import com.intellij.formatting.ChildAttributes
import com.intellij.formatting.FormattingContext
import com.intellij.formatting.FormattingModel
import com.intellij.formatting.FormattingModelBuilder
import com.intellij.formatting.FormattingModelProvider
import com.intellij.formatting.Indent
import com.intellij.formatting.Spacing
import com.intellij.lang.ASTNode
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.TextRange
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T

/** A flat model like Blood's PSI. IDEA owns range selection, whitespace edits and undo. */
class BloodFormattingModelBuilder : FormattingModelBuilder, DumbAware {
    override fun createModel(formattingContext: FormattingContext): FormattingModel {
        val file = formattingContext.containingFile
        val settings = formattingContext.codeStyleSettings
        val size = settings.getIndentOptions(file.fileType).INDENT_SIZE
        val root = BloodBlock(file.textRange, children = blocks(file.viewProvider.contents, size))
        val model = FormattingModelProvider.createFormattingModelForPsiFile(file, root, settings)
        return object : FormattingModel by model {
            // Only literal values can span lines inside a leaf. Even the closing margin is significant.
            override fun shiftIndentInsideRange(node: ASTNode?, range: TextRange, indent: Int) = range
        }
    }
}

private class BloodBlock(
    private val range: TextRange,
    private val indent: Indent = Indent.getNoneIndent(),
    private val before: Spacing? = null,
    private val children: List<BloodBlock> = emptyList(),
) : Block {
    override fun getTextRange() = range
    override fun getSubBlocks() = children
    override fun getIndent() = indent
    override fun getSpacing(child1: Block?, child2: Block) = (child2 as BloodBlock).before
    override fun getChildAttributes(newChildIndex: Int) = ChildAttributes(children.getOrNull(newChildIndex)?.indent, null)
    override fun getWrap() = null
    override fun getAlignment() = null
    override fun isIncomplete() = false
    override fun isLeaf() = children.isEmpty()
}

private class Token(
    val type: IElementType,
    val range: TextRange,
    val newLine: Boolean,
    val op: String?,
    val keyword: String?,
) {
    var binary = false
    val endsExpression get() = type in operands || op == "?" || keyword in valueKeywords
    val assignmentTail get() = !binary && (op == ">=" || op == ">>=")
}

private fun blocks(text: CharSequence, size: Int): List<BloodBlock> = buildList {
    val tokens = readTokens(text)
    markOperators(tokens)
    var depth = 0
    for ((i, token) in tokens.withIndex()) {
        val left = tokens.getOrNull(i - 1)
        when (token.type) {
            T.RBRACE, T.RPAREN, T.RBRACKET -> depth = (depth - 1).coerceAtLeast(0)
        }
        // A new line starting with a member call continues the receiver. A leading .Variant
        // in a match arm or argument list already has its own indentation.
        val continued = token.newLine && token.type == T.DOT &&
            (left?.endsExpression == true || left?.type == T.KEYWORD) &&
            tokens.getOrNull(i + 1)?.type == T.FUNCTION_CALL
        val indent = Indent.getSpaceIndent((if (continued) depth + 1 else depth) * size)
        when (token.type) {
            T.LBRACE, T.LPAREN, T.LBRACKET -> depth++
        }
        val before = left?.let { spacing(it, token) }
        // Blood's type_gt consumes only the closing angles in `let v: Vec<T>=[]`.
        if (token.assignmentTail) {
            val equals = token.range.endOffset - 1
            add(BloodBlock(TextRange(token.range.startOffset, equals), indent, before))
            add(BloodBlock(TextRange(equals, equals + 1), indent, fixedSpaces(1)))
        } else {
            add(BloodBlock(token.range, indent, before))
        }
    }
}

private fun readTokens(text: CharSequence): List<Token> {
    val tokens = mutableListOf<Token>()
    val lexer = BloodLexer()
    lexer.start(text)
    var newLine = true
    while (lexer.tokenType != null) {
        var type = lexer.tokenType!!
        if (type == TokenType.WHITE_SPACE) {
            newLine = '\n' in lexer.tokenSequence
            lexer.advance()
            continue
        }
        val start = lexer.tokenStart
        val op = if (type == T.OPERATOR) lexer.tokenText else null
        val keyword = if (type == T.KEYWORD) lexer.tokenText else null
        // Keep the explicit type argument marker in f::<T>() together.
        if (type == T.COLON && text.getOrNull(lexer.tokenEnd) == ':') {
            lexer.advance()
            type = T.OPERATOR
        }
        // Treat a whole string, including nested interpolation and any unfinished tail, as one leaf.
        var strings = 0
        do {
            when (lexer.tokenType) {
                T.STRING_START -> strings++
                T.STRING_END -> strings--
            }
            lexer.advance()
        } while (strings > 0 && lexer.tokenType != null)
        tokens += Token(type, TextRange(start, lexer.tokenStart), newLine, op, keyword)
        newLine = false
    }

    return tokens
}

private val binaryOperators = setOf(
    "=", "->", "=>", "==", "!=", "<", ">", "<=", ">=", "<<", ">>", "&&", "??",
    "+=", "-=", "*=", "/=", "%=", "&=", "|=", "^=", "<<=", ">>=", "+", "*", "/", "%", "&", "^",
)

private fun markOperators(tokens: List<Token>) {
    // A matched pair may be a type application, including nested Vec<Vec<T>>. Leave such angles alone.
    val angles = ArrayDeque<Int>()
    for ((i, token) in tokens.withIndex()) {
        val op = token.op
        if (op == null) {
            if (token.type == T.LBRACE || token.type == T.RBRACE) angles.clear()
            continue
        }
        val left = tokens.getOrNull(i - 1)
        token.binary = when (op) {
            "-" -> !token.newLine && left?.endsExpression == true
            "||" -> tokens.getOrNull(i + 1)?.op != "->" && left?.endsExpression == true
            else -> op in binaryOperators
        }
        when (op) {
            "<" -> angles.addLast(i)
            ">", ">=", ">>", ">>=" -> {
                val count = if (op.startsWith(">>")) 2 else 1
                if (angles.size < count) continue
                val outer = angles[angles.size - count]
                // A colon alone can also introduce a named argument containing a comparison.
                val letType = tokens.getOrNull(outer - 2)?.type == T.COLON &&
                    tokens.getOrNull(outer - 4)?.keyword == "let"
                if (op.endsWith('=') && !letType) {
                    angles.clear()
                    continue
                }
                repeat(count) { tokens[angles.removeLast()].binary = false }
                token.binary = false
            }
            "->", "|", "+" -> Unit
            else -> angles.clear()
        }
    }
}

private val valueKeywords = setOf("true", "false", "self")
private val operands = setOf(
    T.IDENTIFIER, T.TYPE_NAME, T.CONSTANT, T.VARIANT, T.NUMBER, T.CHAR, T.STRING, T.STRING_START,
    T.RPAREN, T.RBRACKET, T.RBRACE,
)

// Always keep line breaks, including blank lines separating statements.
private fun spacing(left: Token, right: Token): Spacing? {
    if (right.newLine) return null
    val a = left.type
    val b = right.type
    val spaces = when {
        b in T.COMMENTS -> if (left.range.endOffset == right.range.startOffset) 1 else return null
        a == T.COLON && b == T.COLON -> return null
        b == T.COMMA || b == T.SEMICOLON || b == T.COLON -> 0
        a == T.LBRACE && b == T.RBRACE -> 0
        a == T.LBRACE || b == T.RBRACE -> 1
        a == T.LPAREN || a == T.LBRACKET || b == T.RPAREN || b == T.RBRACKET -> 0
        a == T.COMMA || a == T.SEMICOLON || a == T.COLON -> 1
        b == T.LBRACE && a != T.DOT -> 1
        a == T.RBRACE && b == T.KEYWORD -> 1
        left.binary || right.binary || left.assignmentTail -> 1
        else -> return null
    }
    return fixedSpaces(spaces)
}

private fun fixedSpaces(n: Int) = Spacing.createSpacing(n, n, 0, true, 0)
