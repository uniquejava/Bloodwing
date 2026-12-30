package io.github.uniquejava.bloodwing.lsp

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.extensions.ExtensionPointName
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspServer
import com.intellij.platform.lsp.api.LspServerDescriptor
import com.intellij.platform.lsp.api.LspServerManager
import com.intellij.platform.lsp.api.LspServerManagerListener
import com.intellij.platform.lsp.api.LspServerState
import com.intellij.platform.lsp.api.LspServerSupportProvider
import com.intellij.psi.PsiManager
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.PsiTestUtil
import com.intellij.testFramework.fixtures.impl.CodeInsightTestFixtureImpl
import io.github.uniquejava.bloodwing.toolchain.findBlood
import io.github.uniquejava.bloodwing.toolchain.installedBlood
import org.eclipse.lsp4j.HoverParams
import org.eclipse.lsp4j.Position
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean

class BloodLspTest : HeavyPlatformTestCase() {
    private fun file(path: String, text: String = ""): VirtualFile {
        val directory = VfsUtil.createDirectories("${project.basePath}/$path".substringBeforeLast('/'))
        return WriteAction.compute<VirtualFile, Throwable> {
            directory.findOrCreateChildData(this, path.substringAfterLast('/')).also { VfsUtil.saveText(it, text) }
        }
    }

    fun testProviderIsRegistered() {
        assertTrue(
            ExtensionPointName<LspServerSupportProvider>("com.intellij.platform.lsp.serverSupportProvider")
                .extensionList.any { it is BloodLspServerSupportProvider },
        )
    }

    fun testRoots() {
        val loose = file("loose.blood")
        file("one/package.blood")
        val one = file("one/src/main.blood")
        file("ws/workspace.blood", """Workspace { members: ["pkg"] }""")
        file("ws/pkg/package.blood")
        val inWorkspace = file("ws/pkg/main.blood")
        assertNull(bloodRoot(project, loose))
        assertNull(bloodRoot(project, file("ws/scratch/main.blood")))
        assertEquals(one.parent.parent, bloodRoot(project, one))
        assertEquals(inWorkspace.parent.parent, bloodRoot(project, inWorkspace))
        val outside = Files.createTempFile("outside", ".blood")
        assertNull(bloodRoot(project, LocalFileSystem.getInstance().refreshAndFindFileByNioFile(outside)!!))
        Files.delete(outside)
    }

    fun testWorkspaceMembershipUsesPackagePaths() {
        val manifest = file("ws/workspace.blood", """
            Workspace {
                // members: ["**"]
                members: [
                    "./tools/cli/" // "tools/other"
                    "modules/*", "extra/**", r"raw"
                    "lib/./\x61", ".hidden"
                ]
                default: ["tools/other"]
            }
        """.trimIndent())
        fun source(path: String): VirtualFile {
            file("ws/$path/package.blood")
            return file("ws/$path/src/lib.blood")
        }
        for (path in listOf("tools/cli", "modules/ui", "extra/a", "extra/b/c", "raw", "lib/a", ".hidden")) {
            assertEquals(path, manifest.parent, bloodRoot(project, source(path)))
        }
        for (path in listOf("tools/other", "tools/cli/examples", "modules/ui/demo", "extra", "extras/b", "extra/.tmp/a")) {
            val f = source(path)
            assertEquals(path, f.parent.parent, bloodRoot(project, f))
        }
        val other = source("tools/other")
        file("ws/workspace.blood", """Workspace { members: ["tools/other"] }""")
        assertEquals(manifest.parent, bloodRoot(project, other))
        file("ws/workspace.blood", """Workspace { members: ["tools/other" """)
        assertEquals(other.parent.parent, bloodRoot(project, other))
    }

    fun testNestedWorkspaceAndRootPatterns() {
        file("ws/workspace.blood", """Workspace { members: ["*"] }""")
        val nested = file("ws/inner/workspace.blood", """Workspace { members: ["**"] }""")
        file("ws/app/package.blood")
        file("ws/inner/group/lib/package.blood")
        val app = file("ws/app/main.blood")
        val lib = file("ws/inner/group/lib/main.blood")
        assertEquals(nested.parent.parent, bloodRoot(project, app))
        assertEquals(nested.parent, bloodRoot(project, lib))
    }

    fun testMemberStringAndWildcardBoundaries() {
        file("ws/apps/demo/package.blood")
        val source = file("ws/apps/demo/main.blood")
        fun root(member: String): VirtualFile? {
            file("ws/workspace.blood", "Workspace { members: [$member] }")
            return bloodRoot(project, source)
        }
        val workspace = source.parent.parent.parent
        assertEquals(source.parent, root("\"Apps/demo\""))
        assertEquals(source.parent, root("\"Apps/*\""))
        assertEquals(workspace, root("\"\"\"\n    apps/demo\n    \"\"\""))
        assertEquals(source.parent, root("\"\"\"\n    apps/demo\n  \"\"\""))
        assertEquals(source.parent, root("\"apps/*/\""))
        assertEquals(source.parent, root("\"apps/**/.\""))
        assertEquals(source.parent, root("\"apps/demo\", \"\\x80\""))
    }

    fun testOnlyOpenedPackagesStartServersAndMembersShareOne() {
        if (findBlood() == null) return
        val manifest = file("studio/workspace.blood", """Workspace { members: ["apps/*"] }""")
        fun source(path: String, name: String, extra: String = ""): VirtualFile {
            file("studio/$path/package.blood", """Package { name: "$name" }""")
            return file("studio/$path/main.blood", "namespace $name\n\npriv struct Item { id: u64 }\n$extra")
        }
        val first = source("apps/first", "first")
        val second = source("apps/second", "second")
        val demo = source("examples/demo", "first")
        val invalid = "let count: u64 = 1\n"
        val lab = source("examples/lab", "lab", invalid)
        val sibling = file("studio/examples/demo/more.blood", "namespace first\n")
        PsiTestUtil.addContentRoot(module, manifest.parent)
        val manager = LspServerManager.getInstance(project)
        val provider = BloodLspServerSupportProvider::class.java
        val received = AtomicBoolean()
        manager.addLspServerManagerListener(object : LspServerManagerListener {
            override fun diagnosticsReceived(lspServer: LspServer, file: VirtualFile) {
                if (file == lab && lspServer.descriptor.roots.single() == lab.parent) received.set(true)
            }
        }, testRootDisposable, false)
        fun running() = manager.getServersForProvider(provider).filter { it.state == LspServerState.Running }
        val editors = FileEditorManager.getInstance(project)
        fun checkRoots(vararg expected: VirtualFile) {
            PlatformTestUtil.waitWithEventsDispatching("missing servers for ${expected.toList()}", {
                running().map { it.descriptor.roots.single() }.toSet() == expected.toSet()
            }, 20)
            assertEquals(expected.size, running().size)
        }
        try {
            editors.openFile(first, true)
            editors.openFile(second, true)
            checkRoots(manifest.parent)
            editors.openFile(demo, true)
            editors.openFile(sibling, true)
            editors.openFile(lab, true)
            checkRoots(manifest.parent, demo.parent, lab.parent)
            PlatformTestUtil.waitWithEventsDispatching("no diagnostics for top-level let", { received.get() }, 20)
            val document = FileDocumentManager.getInstance().getDocument(lab)!!
            val psi = PsiManager.getInstance(project).findFile(lab)!!
            val editor = editors.selectedTextEditor!!
            val start = document.textLength - invalid.length
            val errors = CodeInsightTestFixtureImpl.instantiateAndRun(psi, editor, intArrayOf(), false)
                .filter { it.severity == HighlightSeverity.ERROR }
            assertTrue("expected error on let, got $errors", errors.any {
                it.startOffset == start && it.endOffset == start + 3
            })
            WriteCommandAction.runWriteCommandAction(project) {
                document.deleteString(start, document.textLength)
            }
            for (f in listOf(first, second, demo, lab)) {
                val server = running().single { it.descriptor.isSupportedFile(f) }
                PlatformTestUtil.waitWithEventsDispatching("no Item hover in $f", {
                    server.sendRequestSync(5_000) {
                        it.textDocumentService.hover(HoverParams(server.getDocumentIdentifier(f), Position(2, 13)))
                    }?.toString()?.contains("Item") == true
                }, 20)
            }
        } finally {
            editors.openFiles.forEach(editors::closeFile)
            manager.stopServers(provider)
        }
    }

    fun testInstalledExecutable() {
        val home = FileUtil.createTempDirectory("home", null).toPath()
        assertNull(installedBlood(home))
        val executable = Files.createDirectories(home.resolve(".blood/bin")).resolve("blood")
        Files.createFile(executable)
        assertNull("not executable", installedBlood(home))
        executable.toFile().setExecutable(true)
        assertEquals(executable, installedBlood(home))
    }

    fun testOnlyPackageSourcesStartTheServer() {
        val started = mutableListOf<LspServerDescriptor>()
        val starter = object : LspServerSupportProvider.LspServerStarter {
            override fun ensureServerStarted(descriptor: LspServerDescriptor) { started += descriptor }
        }
        val provider = BloodLspServerSupportProvider()
        file("demo/package.blood")
        provider.fileOpened(project, file("demo/notes.txt"), starter)
        provider.fileOpened(project, file("scratch/main.blood"), starter)
        assertEmpty(started)
        provider.fileOpened(project, file("demo/main.blood"), starter)
        assertEquals(if (findBlood() == null) 0 else 1, started.size)
    }

    /** Opening a file must start the installed `blood lsp`, which then answers requests. Passes trivially without `blood`. */
    fun testServerAnswersHover() {
        if (findBlood() == null) return
        file("demo/package.blood", "Package {\n    name: \"demo\"\n}\n")
        val source = file("demo/main.blood", "namespace demo\n\nfn answer() -> u8 {\n    42\n}\n")
        PsiTestUtil.addContentRoot(module, source.parent)
        val editor = FileEditorManager.getInstance(project).openFile(source, true).first()

        val manager = LspServerManager.getInstance(project)
        try {
            fun running() = manager.getServersForProvider(BloodLspServerSupportProvider::class.java)
                .firstOrNull { it.state == LspServerState.Running }
            PlatformTestUtil.waitWithEventsDispatching("blood lsp did not start", { running() != null }, 20)
            val server = running()!!
            fun hover() = server.sendRequestSync(5_000) {
                it.textDocumentService.hover(HoverParams(server.getDocumentIdentifier(source), Position(2, 4)))
            }
            // Null until the server has checked the package.
            PlatformTestUtil.waitWithEventsDispatching("no hover", { hover()?.toString()?.contains("answer") == true }, 20)

            // Even with the server answering requests, the editor must offer a single local outline.
            val view = editor.structureViewBuilder!!.createStructureView(editor, project)
            try {
                val namespace = view.treeModel.root.children.single()
                assertEquals("demo", namespace.presentation.presentableText)
                assertEquals(listOf("answer"), namespace.children.map { it.presentation.presentableText })
            } finally {
                Disposer.dispose(view)
            }
        } finally {
            manager.stopServers(BloodLspServerSupportProvider::class.java)
        }
    }
}
