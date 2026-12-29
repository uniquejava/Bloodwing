package dev.mhartington.blood

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import dev.mhartington.blood.BloodTokenTypes as T

private data class SourcePath(val stamp: Long, val path: String?)
private val sourcePath = Key.create<SourcePath>("bloodwing.package.src")

/** The nearest package owns the file, independently of any surrounding workspace. */
internal fun VirtualFile.bloodSources(): VirtualFile? {
    val manifest = generateSequence(parent) { it.parent }.firstNotNullOfOrNull { it.findChild("package.blood") }
        ?: return null
    if (manifest.isDirectory) return null
    val document = FileDocumentManager.getInstance().getDocument(manifest) ?: return null
    val stamp = document.modificationStamp
    val revision = document.getUserData(sourcePath)?.takeIf { it.stamp == stamp }
        ?: SourcePath(stamp, readSourcePath(document.immutableCharSequence)).also { document.putUserData(sourcePath, it) }
    val path = revision.path ?: return null
    val root = if (path.isEmpty()) manifest.parent else manifest.parent.findFileByRelativePath(path) ?: return null
    return root.takeIf { isSourceIn(it) }
}

internal fun VirtualFile.isSourceIn(root: VirtualFile): Boolean {
    if (name == "package.blood" || name == "workspace.blood" || !VfsUtilCore.isAncestor(root, this, true)) return false
    var directory = parent
    while (directory != root) {
        if (directory.name.startsWith('.') || directory.findChild("package.blood") != null) return false
        directory = directory.parent
    }
    return true
}

// Only top-level fields count. A dependency can have its own name and nested path.
private fun readSourcePath(text: CharSequence): String? {
    val lexer = BloodLexer()
    lexer.start(text)
    fun skipTrivia() {
        while (lexer.tokenType == TokenType.WHITE_SPACE || T.COMMENTS.contains(lexer.tokenType)) lexer.advance()
    }
    fun next() {
        lexer.advance()
        skipTrivia()
    }
    skipTrivia()
    if (lexer.tokenType == null || lexer.tokenText != "Package") return null
    next()
    if (lexer.tokenType != T.LBRACE) return null
    var depth = 1
    var named = false
    var src: String? = null
    next()
    while (lexer.tokenType != null) {
        ProgressManager.checkCanceled()
        when (lexer.tokenType) {
            T.LBRACE -> depth++
            T.RBRACE -> if (--depth == 0) break
            T.IDENTIFIER -> if (depth == 1 && (lexer.tokenText == "name" || lexer.tokenText == "src")) {
                val name = lexer.tokenText == "name"
                next()
                if (lexer.tokenType != T.COLON) return null
                next()
                val value = lexer.manifestString() ?: return null
                if (name) {
                    if (named || value.isEmpty()) return null
                    named = true
                } else {
                    if (src != null || value.startsWith('/') || ".." in value.split('/')) return null
                    src = value.split('/').filterNot { it.isEmpty() || it == "." }.joinToString("/")
                }
            }
        }
        next()
    }
    return if (named && depth == 0) src.orEmpty() else null
}

internal fun BloodLexer.manifestString(): String? {
    if (tokenType == T.STRING) {
        val quote = tokenText.indexOf('"')
        if (quote < 1 || tokenText.length <= quote * 2 || !tokenText.endsWith("\"" + "#".repeat(quote - 1))) return null
        return tokenText.substringAfter('"').substringBeforeLast('"')
    }
    if (tokenType != T.STRING_START || !tokenText.startsWith('"')) return null
    val block = tokenText == "\"\"\""
    advance()
    val path = StringBuilder()
    while (tokenType == T.STRING || tokenType == T.STRING_ESCAPE) {
        if (tokenType == T.STRING) path.append(tokenText)
        else path.appendCodePoint(escapeValue(tokenText) ?: return null)
        advance()
    }
    if (tokenType != T.STRING_END) return null
    return if (block) blockValue(path.toString()) else path.toString()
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
