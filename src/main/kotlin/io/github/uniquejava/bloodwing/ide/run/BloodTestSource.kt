package io.github.uniquejava.bloodwing.ide.run

import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.project.owningWorkspace

internal data class BloodTestSource(val namespace: String, val url: String?)

private val assertion = Regex("""\((.+\.blood):(\d+)(?::\d+)?\)""")

internal fun testSources(directory: String, tests: List<BloodTest>): Map<String, BloodTestSource> = runReadAction {
    val base = LocalFileSystem.getInstance().findFileByPath(directory)
    val workspace = base?.owningWorkspace()
    fun resolve(path: String): VirtualFile? {
        if (path.isEmpty() || '\u0000' in path) return null
        return if (path.startsWith('/')) LocalFileSystem.getInstance().findFileByPath(path)
        else workspace?.findFileByRelativePath(path) ?: base?.findFileByRelativePath(path)
    }

    // A title itself can contain dots. Use its declaring namespace when we have the source.
    val declarations = mutableMapOf<String, BloodTestSource>()
    for (path in tests.mapNotNull { it.path }.distinct()) {
        val file = resolve(path) ?: continue
        val document = FileDocumentManager.getInstance().getDocument(file) ?: continue
        val analysis = BloodAnalysis.current(document, file.url)
        for ((offset, name) in analysis.testNames) {
            val section = analysis.sections.entries.lastOrNull { analysis.offsetOf(it.key) <= offset }
            declarations[name] = BloodTestSource(section?.value ?: "Tests", "${file.url}:${document.getLineNumber(offset) + 1}")
        }
    }
    tests.associate { test ->
        val declaration = declarations[test.name] ?: BloodTestSource(test.name.substringBeforeLast('.', "Tests"), null)
        val match = if (test.failed) assertion.find(test.detail) else null
        val file = match?.groupValues?.get(1)?.let(::resolve)
        val line = match?.groupValues?.get(2)?.toIntOrNull()
        val lines = file?.let { FileDocumentManager.getInstance().getDocument(it) }?.lineCount ?: 0
        val source = if (file != null && line != null && line in 1..lines) {
            declaration.copy(url = "${file.url}:$line")
        } else declaration
        test.name to source
    }
}
