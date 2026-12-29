package dev.mhartington.blood

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import dev.mhartington.blood.BloodTokenTypes as T

private val sourceKeys = setOf("name", "src", "unloaded")
private data class SourceLayout(val src: String, val unloaded: List<String>)
private data class ManifestRevision(val stamp: Long, val layout: SourceLayout?)
private val manifestRevision = Key.create<ManifestRevision>("bloodwing.package.src")

/** The nearest package owns the file, independently of any surrounding workspace. */
internal fun VirtualFile.bloodSources(): BloodSources? {
    val manifest = generateSequence(parent) { it.parent }.firstNotNullOfOrNull { it.findChild("package.blood") }
        ?: return null
    if (manifest.isDirectory) return null
    val document = FileDocumentManager.getInstance().getDocument(manifest) ?: return null
    val stamp = document.modificationStamp
    val revision = document.getUserData(manifestRevision)?.takeIf { it.stamp == stamp }
        ?: ManifestRevision(stamp, readSourceLayout(document.immutableCharSequence)).also { document.putUserData(manifestRevision, it) }
    val layout = revision.layout ?: return null
    val base = manifest.parent
    val root = if (layout.src.isEmpty()) base else base.findFileByRelativePath(layout.src) ?: return null
    return BloodSources(base, root, layout.unloaded).takeIf { this in it }
}

internal class BloodSources(private val base: VirtualFile, val root: VirtualFile, private val unloaded: List<String>) {
    operator fun contains(file: VirtualFile): Boolean {
        if (file.name == "package.blood" || file.name == "workspace.blood") return false
        if (!VfsUtilCore.isAncestor(root, file, true)) return false
        var directory = file.parent
        while (directory != root) {
            if (directory.name.startsWith('.') || directory.findChild("package.blood") != null) return false
            directory = directory.parent
        }
        if (unloaded.isEmpty()) return true
        val path = VfsUtilCore.getRelativePath(file, base, '/') ?: return false
        return unloaded.none { matches(it, path) }
    }

    // Blood's * can cross directories. A plain directory path includes its descendants.
    private fun matches(pattern: String, path: String): Boolean {
        if ('*' !in pattern) return path == pattern || path.startsWith(pattern.trimEnd('/') + "/")
        val parts = pattern.split('*')
        if (!path.startsWith(parts.first()) || !path.endsWith(parts.last())) return false
        var offset = parts.first().length
        for (i in 1 until parts.lastIndex) {
            val found = path.indexOf(parts[i], offset)
            if (found < 0) return false
            offset = found + parts[i].length
        }
        return offset <= path.length - parts.last().length
    }
}

// Only top-level fields count. A dependency can have its own name and nested path.
private fun readSourceLayout(text: CharSequence): SourceLayout? {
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
    val unloaded = mutableListOf<String>()
    next()
    while (lexer.tokenType != null) {
        ProgressManager.checkCanceled()
        when (lexer.tokenType) {
            T.LBRACE, T.LBRACKET -> depth++
            T.RBRACKET -> depth--
            T.RBRACE -> if (--depth == 0) break
            T.IDENTIFIER -> if (depth == 1 && lexer.tokenText in sourceKeys) {
                val key = lexer.tokenText
                next()
                if (lexer.tokenType != T.COLON) return null
                next()
                when (key) {
                    "name" -> {
                        if (named || lexer.manifestString().isNullOrEmpty()) return null
                        named = true
                    }
                    "src" -> {
                        val value = lexer.manifestString() ?: return null
                        if (src != null || value.startsWith('/') || ".." in value.split('/')) return null
                        src = value.split('/').filterNot { it.isEmpty() || it == "." }.joinToString("/")
                    }
                    "unloaded" -> {
                        if (lexer.tokenType != T.LBRACKET) return null
                        next()
                        while (lexer.tokenType != T.RBRACKET) {
                            if (lexer.tokenType != T.COMMA) {
                                val pattern = lexer.manifestString() ?: return null
                                unloaded.add(pattern.removePrefix("./"))
                            }
                            next()
                        }
                    }
                }
            }
        }
        next()
    }
    return if (named && depth == 0) SourceLayout(src.orEmpty(), unloaded) else null
}

internal fun BloodLexer.manifestString(): String? {
    if (tokenType == T.STRING) {
        if (!tokenText.isCompleteRawString()) return null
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
