package io.github.uniquejava.bloodwing.lang.syntax

import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T

/** Leave the lexer on the closing token. Only test titles treat interpolation as literal text. */
internal fun BloodLexer.stringValue(literalHoles: Boolean = false): String? {
    if (tokenType == T.STRING) {
        if (!tokenText.isCompleteRawString()) return null
        return tokenText.substringAfter('"').substringBeforeLast('"')
    }
    if (tokenType != T.STRING_START || !tokenText.startsWith('"')) return null
    val block = tokenText == "\"\"\""
    advance()
    val value = StringBuilder()
    var depth = 0
    while (tokenType != null) {
        when {
            literalHoles && tokenType == T.INTERPOLATION_START -> depth++
            depth > 0 -> if (tokenType == T.INTERPOLATION_END) depth--
            tokenType == T.STRING_END -> break
            tokenType == T.STRING_ESCAPE -> {
                value.appendCodePoint(escapeValue(tokenText) ?: return null)
                advance()
                continue
            }
            tokenType != T.STRING && !(literalHoles && tokenType == T.INTERPOLATION_NAME) -> return null
        }
        value.append(tokenText)
        advance()
    }
    if (tokenType == null) return null
    return if (block) blockValue(value.toString()) else value.toString()
}

private fun blockValue(value: String): String {
    val indent = value.substringAfterLast('\n')
    return value.substringAfter('\n').substringBeforeLast('\n').lines()
        .joinToString("\n") { it.removePrefix(indent) }
}

private fun escapeValue(escape: String): Int? = when (val c = escape[1]) {
    'x' -> escape.drop(2).toIntOrNull(16)?.takeIf { it < 128 }
    'u' -> escape.substringAfter('{').dropLast(1).removePrefix("+").toIntOrNull(16)?.takeIf(Character::isValidCodePoint)
    'n' -> '\n'.code
    't' -> '\t'.code
    'r' -> '\r'.code
    '0' -> 0
    else -> c.code
}
