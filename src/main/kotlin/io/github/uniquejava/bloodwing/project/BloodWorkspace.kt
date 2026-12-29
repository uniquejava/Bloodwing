package io.github.uniquejava.bloodwing.project

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import io.github.uniquejava.bloodwing.lang.syntax.BloodLexer
import java.io.IOException
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes as T

private val MEMBERS = Key.create<Pair<Long, List<String>>>("bloodwing.workspace.members")

/** A workspace owns its root pin even when the root package isn't listed as a member. */
internal fun VirtualFile.workspaceOwnsPin(): Boolean {
    val directory = parent ?: return false
    val root = generateSequence(directory) { it.parent }.firstOrNull { it.hasWorkspaceManifest() } ?: return false
    return directory == root || root.findChild("workspace.blood")?.includesPackage(directory, useEditor = true) == true
}

// A nested workspace.blood can also be an ordinary module. Only a Workspace value starts a boundary.
internal fun VirtualFile.hasWorkspaceManifest(): Boolean {
    val file = findChild("workspace.blood") ?: return false
    if (file.isDirectory) return false
    val document = FileDocumentManager.getInstance().getDocument(file) ?: return false
    val lexer = BloodLexer()
    lexer.start(document.immutableCharSequence)
    return lexer.readManifestHeader("Workspace")
}

/** Completion sees pending edits. Server descriptors continue to use the saved workspace. */
internal fun VirtualFile.includesPackage(directory: VirtualFile, useEditor: Boolean = false): Boolean {
    if (isDirectory) return false
    val path = VfsUtilCore.getRelativePath(directory, parent, '/') ?: return false
    val editor = if (useEditor) FileDocumentManager.getInstance().getCachedDocument(this) else null
    val holder = editor ?: this
    val stamp = editor?.modificationStamp ?: modificationStamp
    val cached = holder.getUserData(MEMBERS)?.takeIf { (revision, _) -> revision == stamp }
    val members = cached?.second ?: try {
        memberPaths(editor?.immutableCharSequence ?: VfsUtilCore.loadText(this)).also { holder.putUserData(MEMBERS, stamp to it) }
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
private fun memberPaths(text: CharSequence): List<String> {
    val lexer = BloodLexer()
    lexer.start(text)
    fun next() {
        lexer.advance()
        lexer.skipManifestTrivia()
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
            T.STRING_START, T.STRING -> paths += lexer.manifestString() ?: return emptyList()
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
