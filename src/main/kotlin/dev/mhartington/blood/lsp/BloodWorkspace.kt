package dev.mhartington.blood.lsp

import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import dev.mhartington.blood.BloodLexer
import dev.mhartington.blood.BloodTokenTypes as T
import java.io.IOException

private val MEMBERS = Key.create<Pair<Long, List<String>>>("bloodwing.workspace.members")

/** Each active descriptor checks the same file. Parse once per saved manifest revision. */
internal fun VirtualFile.includesPackage(directory: VirtualFile): Boolean {
    if (isDirectory) return false
    val path = VfsUtilCore.getRelativePath(directory, parent, '/') ?: return false
    val stamp = modificationStamp
    val cached = getUserData(MEMBERS)?.takeIf { (revision, _) -> revision == stamp }
    val members = cached?.second ?: try {
        memberPaths(VfsUtilCore.loadText(this)).also { putUserData(MEMBERS, stamp to it) }
    } catch (_: IOException) {
        return false
    }
    return members.any { matchesMember(it, path) }
}

// blood lsp matches document URIs by exact case, even on case-insensitive file systems.
private fun matchesMember(pattern: String, path: String): Boolean {
    val glob = pattern.substringAfterLast('/')
    if (glob != "*" && glob != "**") return path == pattern
    val prefix = pattern.removeSuffix(glob)
    if (!path.startsWith(prefix)) return false
    val rest = path.substring(prefix.length)
    // Blood skips hidden directories when expanding a wildcard. Explicit paths can name them.
    if (rest.isEmpty() || rest.startsWith('.') || "/." in rest) return false
    return glob == "**" || '/' !in rest
}

/** Read only the members array. Comments, default targets and grants can also contain paths. */
private fun memberPaths(text: String): List<String> {
    val lexer = BloodLexer()
    lexer.start(text)
    fun next() {
        do {
            lexer.advance()
        } while (lexer.tokenType == TokenType.WHITE_SPACE || T.COMMENTS.contains(lexer.tokenType))
    }
    while (lexer.tokenType != null && !(lexer.tokenType == T.IDENTIFIER && lexer.tokenText == "members")) {
        next()
    }
    if (lexer.tokenType == null) return emptyList()
    next()
    if (lexer.tokenType != T.COLON) return emptyList()
    next()
    if (lexer.tokenType != T.LBRACKET) return emptyList()

    val paths = mutableListOf<String>()
    next()
    while (lexer.tokenType != T.RBRACKET) {
        when (lexer.tokenType) {
            T.STRING_START -> {
                val block = lexer.tokenText == "\"\"\""
                next()
                val path = StringBuilder()
                while (lexer.tokenType == T.STRING || lexer.tokenType == T.STRING_ESCAPE) {
                    if (lexer.tokenType == T.STRING) path.append(lexer.tokenText)
                    else path.appendCodePoint(escapeValue(lexer.tokenText) ?: return emptyList())
                    next()
                }
                if (lexer.tokenType != T.STRING_END) return emptyList()
                val value = path.toString()
                paths += if (block) blockValue(value) else value
            }
            T.STRING -> paths += lexer.tokenText.substringAfter('"').substringBeforeLast('"') // raw string
            T.COMMA -> Unit
            else -> return emptyList()
        }
        next()
    }
    return paths.mapNotNull { path ->
        val normalized = path.trimEnd('/').split('/').filterNot { it == "." }.joinToString("/")
        // Only a terminal * or ** is a glob. Normalizing "apps/*/" must not create one.
        normalized.takeUnless { it.endsWith('*') && !path.endsWith('*') }
    }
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
