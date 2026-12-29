package io.github.uniquejava.bloodwing.lsp

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspServerDescriptor
import com.intellij.platform.lsp.api.LspServerSupportProvider
import com.intellij.platform.lsp.api.LspServerSupportProvider.LspServerStarter
import io.github.uniquejava.bloodwing.BloodFileType
import io.github.uniquejava.bloodwing.project.includesPackage
import io.github.uniquejava.bloodwing.toolchain.findBlood
import java.nio.file.Path

/** Runs `blood lsp` for diagnostics, hover, go to definition and symbols. Does nothing without a `blood` executable. */
class BloodLspServerSupportProvider : LspServerSupportProvider {
    override fun fileOpened(project: Project, file: VirtualFile, serverStarter: LspServerStarter) {
        if (file.fileType != BloodFileType.INSTANCE || !TrustedProjects.isProjectTrusted(project)) return
        val root = bloodRoot(project, file) ?: return
        val executable = findBlood() ?: return
        serverStarter.ensureServerStarted(BloodLspServerDescriptor(project, root, executable))
    }
}

private class BloodLspServerDescriptor(project: Project, private val root: VirtualFile, private val executable: Path) :
    LspServerDescriptor(project, "Blood", root) {

    override fun isSupportedFile(file: VirtualFile): Boolean =
        file.fileType == BloodFileType.INSTANCE && bloodRoot(project, file) == root

    override fun getLanguageId(file: VirtualFile): String = "blood"

    override fun createCommandLine(): GeneralCommandLine =
        GeneralCommandLine(executable.toString(), "lsp").withWorkingDirectory(root.toNioPath())
}

/** Only declared members share a workspace server. Other packages run from their own directory. */
internal fun bloodRoot(project: Project, file: VirtualFile): VirtualFile? {
    val projectDir = project.guessProjectDir() ?: return null
    val parents = generateSequence(file.parent) { if (it == projectDir) null else it.parent }.toList()
    if (parents.lastOrNull() != projectDir) return null
    val packageDir = parents.firstOrNull { it.findChild("package.blood")?.isDirectory == false } ?: return null
    return parents.lastOrNull { directory ->
        directory.findChild("workspace.blood")?.includesPackage(packageDir) == true
    } ?: packageDir
}
