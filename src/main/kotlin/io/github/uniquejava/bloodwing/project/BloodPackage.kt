package io.github.uniquejava.bloodwing.project

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VFileProperty
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import io.github.uniquejava.bloodwing.lang.syntax.isCompleteRawString
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T

private val sourceKeys = setOf("name", "src", "unloaded", "batches")
internal data class SourceBatch(val include: List<String>, val exclude: List<String>)
private data class SourceLayout(val src: String, val unloaded: List<String>, val batches: List<SourceBatch>)
private data class ManifestRevision(val stamp: Long, val layout: SourceLayout?)
private val manifestRevision = Key.create<ManifestRevision>("bloodwing.package.src")

/** The nearest package owns the file, independently of any surrounding workspace. */
internal fun VirtualFile.bloodSources(): BloodSources? {
    val manifest = generateSequence(parent) { it.parent }.firstNotNullOfOrNull { it.findChild("package.blood") }
        ?: return null
    return manifest.packageSources()?.takeIf { this in it }
}

internal fun VirtualFile.packageSources(): BloodSources? {
    if (isDirectory) return null
    val document = FileDocumentManager.getInstance().getDocument(this) ?: return null
    val stamp = document.modificationStamp
    val revision = document.getUserData(manifestRevision)?.takeIf { it.stamp == stamp }
        ?: ManifestRevision(stamp, readSourceLayout(document.immutableCharSequence)).also { document.putUserData(manifestRevision, it) }
    val layout = revision.layout ?: return null
    val base = parent ?: return null
    val root = if (layout.src.isEmpty()) base else base.findFileByRelativePath(layout.src) ?: return null
    if (generateSequence(root) { it.parent }.takeWhile { it != base }.any { it.hasWorkspaceManifest() }) return null
    // src is package-relative. Pathspecs in a workspace member are checkout-relative.
    // Keep the index scope at the package's source root in both cases.
    val implicit = layout.unloaded.isEmpty() && layout.batches.isEmpty()
    val workspace = if (implicit) null else base.owningWorkspace()
    return BloodSources(base, workspace ?: base, root, layout.unloaded, layout.batches)
}

/** Only list one path segment per request. Never walk above the package directory. */
internal fun VirtualFile.sourceDirectories(prefix: String): List<String> {
    val base = prefix.take(prefix.lastIndexOf('/') + 1)
    if (base.isNotEmpty() && !validSourcePath(base)) return emptyList()
    var directory = parent ?: return emptyList()
    for (segment in base.split('/')) {
        if (segment.isEmpty() || segment == ".") continue
        directory = directory.findChild(segment)?.takeIf { it.isSourceDirectory() } ?: return emptyList()
    }
    return directory.children.mapNotNull { child ->
        (base + child.name).takeIf { child.isSourceDirectory() && validSourcePath(it) }
    }
}

private fun VirtualFile.isSourceDirectory() = isDirectory && !`is`(VFileProperty.SYMLINK)

private fun validSourcePath(path: String) = path.first() !in "/~-" && "//" !in path && ".." !in path.split('/') &&
    path.none { it <= ' ' || it == '\u007f' || it in "\\:,@$\"" }

internal class BloodSources(
    val packageDir: VirtualFile,
    private val pathBase: VirtualFile,
    val root: VirtualFile,
    private val unloaded: List<String>,
    private val batches: List<SourceBatch>,
) {
    operator fun contains(file: VirtualFile): Boolean {
        if (file.name.startsWith('.') || file.name == "package.blood") return false
        if (file.name == "workspace.blood" && file.parent.hasWorkspaceManifest()) return false
        if (!VfsUtilCore.isAncestor(root, file, true)) return false
        var directory = file.parent
        while (directory != root) {
            if (directory.name.startsWith('.') || directory.findChild("package.blood") != null ||
                directory.hasWorkspaceManifest()
            ) return false
            directory = directory.parent
        }
        if (unloaded.isEmpty() && batches.isEmpty()) return true
        val path = VfsUtilCore.getRelativePath(file, pathBase, '/') ?: return false
        if (unloaded.any { matches(it, path) }) return false
        // Like blood check, include test batches. Excludes apply only within their own batch.
        return batches.isEmpty() || batches.any { batch ->
            batch.include.any { matches(it, path) } && batch.exclude.none { matches(it, path) }
        }
    }

    // Blood's * crosses slashes. A whole **/ segment consumes zero or more directories.
    private fun matches(pattern: String, path: String): Boolean {
        if ('*' !in pattern) return path == pattern || path.startsWith(pattern.trimEnd('/') + "/")
        var p = 0
        var i = 0
        var resume = -1
        var matched = 0
        var directories = false
        while (i < path.length || p < pattern.length) {
            when {
                pattern.getOrNull(p) == '*' -> {
                    directories = (p == 0 || pattern[p - 1] == '/') && pattern.startsWith("**/", p)
                    p += if (directories) 3 else 1
                    resume = p
                    matched = i
                }
                i < path.length && pattern.getOrNull(p) == path[i] -> {
                    p++
                    i++
                }
                resume < 0 || matched == path.length -> return false
                else -> {
                    // Retry after the last wildcard, extending it by one character or directory.
                    matched = if (directories) path.indexOf('/', matched) + 1 else matched + 1
                    if (matched == 0) return false
                    i = matched
                    p = resume
                }
            }
        }
        return true
    }
}

// Only top-level fields count. A dependency can have its own name and nested path.
private fun readSourceLayout(text: CharSequence): SourceLayout? {
    val lexer = BloodLexer()
    lexer.start(text)
    fun next() {
        ProgressManager.checkCanceled()
        lexer.advance()
        lexer.skipManifestTrivia()
    }
    fun patterns(): List<String>? {
        if (lexer.tokenType != T.LBRACKET) return null
        next()
        val result = mutableListOf<String>()
        while (lexer.tokenType != T.RBRACKET) {
            if (lexer.tokenType != T.COMMA) {
                val pattern = lexer.manifestString() ?: return null
                var start = 0
                while (pattern.startsWith("./", start)) {
                    start += 2
                    while (pattern.getOrNull(start) == '/') start++
                }
                result.add(pattern.substring(start))
            }
            next()
        }
        return result
    }
    fun readBatches(): List<SourceBatch>? {
        if (lexer.tokenType != T.LBRACKET) return null
        next()
        val result = mutableListOf<SourceBatch>()
        while (lexer.tokenType != T.RBRACKET) {
            if (!lexer.readManifestHeader("Batch")) return null
            next()
            var include = emptyList<String>()
            var exclude = emptyList<String>()
            while (lexer.tokenType != T.RBRACE) {
                if (lexer.tokenType == null) return null
                if (lexer.tokenType == T.IDENTIFIER && (lexer.tokenText == "include" || lexer.tokenText == "exclude")) {
                    val key = lexer.tokenText
                    next()
                    if (lexer.tokenType != T.COLON) return null
                    next()
                    val paths = patterns() ?: return null
                    if (key == "include") include = paths else exclude = paths
                }
                next()
            }
            result.add(SourceBatch(include, exclude))
            next()
            if (lexer.tokenType == T.COMMA) next()
        }
        return result
    }
    if (!lexer.readManifestHeader("Package")) return null
    var depth = 1
    var named = false
    var src: String? = null
    var unloaded = emptyList<String>()
    var batches = emptyList<SourceBatch>()
    next()
    while (lexer.tokenType != null) {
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
                    "unloaded" -> unloaded = patterns() ?: return null
                    "batches" -> batches = readBatches() ?: return null
                }
            }
        }
        next()
    }
    return if (named && depth == 0) SourceLayout(src.orEmpty(), unloaded, batches) else null
}

internal fun BloodLexer.skipManifestTrivia() {
    while (tokenType == TokenType.WHITE_SPACE || T.COMMENTS.contains(tokenType)) advance()
}

// Both Tag { ... } and .Tag { ... } are valid manifest values. Leave the lexer on the brace.
internal fun BloodLexer.readManifestHeader(tag: String): Boolean {
    skipManifestTrivia()
    if (tokenType == T.DOT) {
        advance()
        skipManifestTrivia()
    }
    if (tokenType == null || tokenText != tag) return false
    advance()
    skipManifestTrivia()
    return tokenType == T.LBRACE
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
