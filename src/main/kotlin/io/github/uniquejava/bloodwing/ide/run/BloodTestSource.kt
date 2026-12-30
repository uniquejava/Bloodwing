package io.github.uniquejava.bloodwing.ide.run

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.project.owningWorkspace
import io.github.uniquejava.bloodwing.project.packageSources

internal data class BloodTestSource(val namespace: String, val url: String?)

private val location = Regex("""(.+\.blood):(\d+)(?::\d+)?""")

// Blood ends the assertion header with a balanced location. Both title and path may contain parentheses.
private fun assertionLocation(detail: String): MatchResult? {
    val header = detail.lineSequence().first()
    if (!header.endsWith(')')) return null
    var depth = 0
    for (i in header.indices.reversed()) {
        when (header[i]) {
            ')' -> depth++
            '(' -> if (--depth == 0) return location.matchEntire(header.substring(i + 1, header.lastIndex))
        }
    }
    return null
}

internal fun testSources(directory: String, tests: List<BloodTestResult>): Map<BloodTestId, BloodTestSource> = runReadAction {
    val base = LocalFileSystem.getInstance().findFileByPath(directory)
    val workspace = base?.owningWorkspace()
    fun resolve(path: String): VirtualFile? {
        if (path.isEmpty() || '\u0000' in path) return null
        return if (path.startsWith('/')) LocalFileSystem.getInstance().findFileByPath(path)
        else workspace?.findFileByRelativePath(path) ?: base?.findFileByRelativePath(path)
    }

    // A title itself can contain dots. Use its declaring namespace when we have the source.
    val declarations = mutableMapOf<BloodTestId, BloodTestSource>()
    fun collect(file: VirtualFile, path: String?) {
        val document = FileDocumentManager.getInstance().getDocument(file) ?: return
        val analysis = BloodAnalysis.current(document, file.url)
        for ((offset, test) in analysis.tests) {
            val url = "${file.url}:${document.getLineNumber(offset) + 1}"
            val source = BloodTestSource(test.namespace.ifEmpty { "Tests" }, url)
            declarations[BloodTestId(test.qualifiedName, path)] = source
            declarations[BloodTestId(test.qualifiedName, null)] = source
        }
    }
    val files = tests.mapNotNull { it.id.path }.distinct().associateWith(::resolve)
    for ((path, file) in files) if (file != null) collect(file, path)
    // @skip exclusions have no path. Only consult other package files for unresolved titles.
    val missing = tests.map { it.id }.filterTo(mutableSetOf()) { it.path == null && it !in declarations }
    val sources = base?.findChild("package.blood")?.packageSources()
    if (missing.isNotEmpty() && sources != null) {
        val visited = files.values.toSet()
        VfsUtilCore.iterateChildrenRecursively(sources.root, { file ->
            !file.name.startsWith('.') && (file.isDirectory || file.extension == "blood")
        }) { file ->
            if (!file.isDirectory && file !in visited && file in sources) {
                collect(file, null)
                missing.removeAll(declarations.keys)
            }
            missing.isNotEmpty()
        }
    }
    tests.associate { test ->
        val declaration = declarations[test.id]
            ?: BloodTestSource(test.id.name.substringBeforeLast('.', "Tests"), null)
        val match = if (test.failed) assertionLocation(test.detail) else null
        val file = match?.groupValues?.get(1)?.let(::resolve)
        val line = match?.groupValues?.get(2)?.toIntOrNull()
        val lines = file?.let { FileDocumentManager.getInstance().getDocument(it) }?.lineCount ?: 0
        val source = if (file != null && line != null && line in 1..lines) {
            declaration.copy(url = "${file.url}:$line")
        } else declaration
        test.id to source
    }
}
