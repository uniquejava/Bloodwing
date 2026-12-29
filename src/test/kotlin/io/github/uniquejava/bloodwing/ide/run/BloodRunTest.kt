package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.ExecutorAction
import com.intellij.execution.actions.RunCurrentFileExecutorAction
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.CapturingProcessAdapter
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.advanced.AdvancedSettings
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.ExtensionTestUtil
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.TestActionEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import com.intellij.util.ui.UIUtil
import io.github.uniquejava.bloodwing.ide.completion.withoutServers
import io.github.uniquejava.bloodwing.toolchain.findBlood
import org.jdom.Element
import org.junit.Assert.assertThrows as expectException
import java.nio.file.Path
import javax.swing.JCheckBox

class BloodRunTest : BasePlatformTestCase() {
    override fun createTempDirTestFixture() = IdeaTestFixtureFactory.getFixtureFactory().createTempDirTestFixture()

    override fun setUp() {
        super.setUp()
        withoutServers(testRootDisposable)
    }

    fun testOnlyTopLevelMainGetsARunIcon() {
        myFixture.configureByText("scratch.blood", """
            namespace scratch
            // pub fn main() {}
            service Printer { fn main() }
            fn Student.main() {}
            fn helper() { let text = "fn main() {}"; main() }
            pub fn <caret>main() needs { std.sys.Stdio } fails { std.sys.IoError } {}
        """.trimIndent())

        assertEquals(listOf(AllIcons.RunConfigurations.TestState.Run), myFixture.findGuttersAtCaret().map { it.icon })
        assertEquals(1, myFixture.findAllGutters().size)
    }

    fun testEscapedMainWorksInBothPlaces() {
        val file = myFixture.configureByText("hello.blood", "#!/usr/bin/env blood\nnamespace hello\npub fn <caret>r#main() {}")
        assertEquals(listOf(AllIcons.RunConfigurations.TestState.Run), myFixture.findGuttersAtCaret().map { it.icon })
        assertEquals("hello.blood", ExecutorAction.getRunConfigsForCurrentFile(file, true).single().name)
    }

    fun testGutterUsesNativeSelectionByDefault() {
        withRecordedRuns { manager, launched ->
            manager.selectedConfiguration = null
            myFixture.configureByText("hello.blood", "namespace hello\npub fn <caret>main() {}")
            val run = gutterRunAction()
            run.actionPerformed(editorEvent(run))
            // In unit tests IDEA's native action selects the configuration without starting the process.
            PlatformTestUtil.waitWithEventsDispatching("No gutter action", {
                manager.selectedConfiguration != null || launched.isNotEmpty()
            }, 10)
            assertEquals("hello.blood", manager.selectedConfiguration?.name)
        }
    }

    fun testGutterKeepsCurrentFileWhenSwitchingEditors() {
        withRecordedRuns { manager, launched ->
            manager.selectedConfiguration = null
            myFixture.configureByText("hello.blood", "namespace hello\npub fn <caret>main() {}")
            val run = gutterRunAction()
            toggleKeepToolbarSelection(true)
            runFromGutter(launched, run)
            assertEquals("hello.blood", launched.single().name)
            assertNull(manager.selectedConfiguration)

            myFixture.configureByText("next.blood", "namespace next\npub fn <caret>main() {}")
            val toolbar = RunCurrentFileExecutorAction(DefaultRunExecutor.getRunExecutorInstance())
            val event = editorEvent(toolbar)
            assertTrue(event.presentation.isEnabledAndVisible)
            toolbar.actionPerformed(event)
            PlatformTestUtil.waitWithEventsDispatching("No toolbar run", { launched.size == 2 }, 10)
            assertEquals("next.blood", launched.last().name)
            assertNull(manager.selectedConfiguration)
        }
    }

    fun testGutterPreservesExplicitToolbarSelection() {
        withRecordedRuns { manager, launched ->
            toggleKeepToolbarSelection(true)
            val file = myFixture.addFileToProject("fixed.blood", "pub fn main() {}")
            val fixed = ExecutorAction.getRunConfigsForCurrentFile(file, true).single()
            manager.addConfiguration(fixed)
            manager.selectedConfiguration = fixed
            myFixture.configureByText("other.blood", "pub fn <caret>main() {}")
            val run = gutterRunAction()
            runFromGutter(launched, run)
            runFromGutter(launched, run)
            assertEquals(listOf("other.blood", "other.blood"), launched.map { it.name })
            assertEquals(2, manager.getConfigurationSettingsList(fixed.type).size)
            assertSame(fixed, manager.selectedConfiguration)

            toggleKeepToolbarSelection(false)
            run.actionPerformed(editorEvent(run))
            PlatformTestUtil.waitWithEventsDispatching("Native selection was not restored", {
                manager.selectedConfiguration?.name == "other.blood"
            }, 10)
        }
    }

    fun testGutterDoesNotEvictSelectedTemporaryConfiguration() {
        withRecordedRuns { manager, launched ->
            toggleKeepToolbarSelection(true)
            val file = myFixture.addFileToProject("fixed.blood", "pub fn main() {}")
            val fixed = ExecutorAction.getRunConfigsForCurrentFile(file, true).single()
            manager.setTemporaryConfiguration(fixed)
            manager.selectedConfiguration = fixed
            repeat(AdvancedSettings.getInt("temporary.configurations.limit")) { index ->
                myFixture.configureByText("lesson$index.blood", "pub fn <caret>main() {}")
                runFromGutter(launched, gutterRunAction())
                assertSame(fixed, manager.selectedConfiguration)
            }
        }
    }

    private fun toggleKeepToolbarSelection(enabled: Boolean) {
        val entry = Configurable.APPLICATION_CONFIGURABLE.extensionList.single { it.id == "bloodwing" }
        assertEquals("language", entry.parentId)
        assertEquals("Blood", entry.displayName)
        val page = entry.createConfigurable()!!
        try {
            val component = page.createComponent()!!
            page.reset()
            val toggle = UIUtil.findComponentOfType(component, JCheckBox::class.java)!!
            assertEquals("Keep toolbar selection when running from the gutter", toggle.text)
            assertEquals(!enabled, toggle.isSelected)
            toggle.isSelected = enabled
            assertTrue(page.isModified)
            page.apply()
            assertFalse(page.isModified)
        } finally {
            page.disposeUIResources()
        }
    }

    private fun editorEvent(action: AnAction) =
        TestActionEvent.createTestEvent(action, DataManager.getInstance().getDataContext(myFixture.editor.contentComponent))
            .also { action.update(it) }

    private fun gutterRunAction(): AnAction {
        val gutter = myFixture.findGuttersAtCaret().single() as GutterIconRenderer
        return gutter.popupMenuActions!!.getChildren(null).first { action ->
            val presentation = editorEvent(action).presentation
            presentation.isEnabledAndVisible && presentation.icon == DefaultRunExecutor.getRunExecutorInstance().icon
        }
    }

    private fun runFromGutter(launched: List<RunProfile>, run: AnAction) {
        val count = launched.size
        run.actionPerformed(editorEvent(run))
        PlatformTestUtil.waitWithEventsDispatching("No gutter run", { launched.size > count }, 10)
    }

    private fun withRecordedRuns(test: (RunManager, List<RunProfile>) -> Unit) {
        val preferences = service<BloodRunSettings>().state
        val keepToolbarSelection = preferences.keepToolbarSelection
        val manager = RunManager.getInstance(project)
        val original = manager.allSettings.toSet()
        val selected = manager.selectedConfiguration
        val launched = mutableListOf<RunProfile>()
        val runner = object : ProgramRunner<RunnerSettings> {
            override fun getRunnerId() = "BloodTestRunner"
            override fun canRun(executorId: String, profile: RunProfile) =
                executorId == DefaultRunExecutor.EXECUTOR_ID && profile is BloodRunConfiguration
            override fun execute(environment: ExecutionEnvironment) {
                launched.add(environment.runProfile)
                Disposer.register(testRootDisposable, environment)
            }
        }
        ExtensionTestUtil.maskExtensions(ProgramRunner.PROGRAM_RUNNER_EP, listOf(runner), testRootDisposable)
        try {
            test(manager, launched)
        } finally {
            preferences.keepToolbarSelection = keepToolbarSelection
            manager.allSettings.filterNot { it in original }.forEach(manager::removeConfiguration)
            manager.selectedConfiguration = selected
        }
    }

    fun testInvalidEntrySignaturesHaveNoRunIcon() {
        myFixture.addFileToProject("app/package.blood", """Package { name: "app" }""")
        val file = myFixture.addFileToProject("app/scratch.blood", """
            namespace a
            priv fn main() {}
            namespace b
            fn main(x: u64) {}
            namespace c
            pub fn main<T>() {}
            namespace d
            fn outer() { fn main() {} }
            namespace e
            fn main()
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEmpty(myFixture.findAllGutters())
        assertEmpty(ExecutorAction.getRunConfigsForCurrentFile(file, true))
    }

    fun testExportedFunctionIsNotAProgramEntry() {
        myFixture.addFileToProject("ffi/package.blood", """Package { name: "ffi" }""")
        val file = myFixture.addFileToProject("ffi/export.blood", """
            namespace ffi
            @export("entry")
            @inline
            pub fn main() {}
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEmpty(myFixture.findAllGutters())
        assertEmpty(ExecutorAction.getRunConfigsForCurrentFile(file, true))
    }

    fun testToolbarAndGutterShareThePackageConfiguration() {
        myFixture.addFileToProject("shop/package.blood", """Package { name: "shop", src: "src" }""")
        val source = myFixture.addFileToProject("shop/src/app.blood", """
            namespace shop.invoice
            fn subtotal() {}
            namespace shop
            pub fn <caret>main() needs { std.sys.Stdio } fails { std.sys.IoError } {}
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(source.virtualFile)
        val current = ExecutorAction.getRunConfigsForCurrentFile(myFixture.file, true).single()
        assertEquals("shop.main", current.name)
        assertNotNull(ProgramRunner.getRunner(DefaultRunExecutor.EXECUTOR_ID, current.configuration))
        val manager = RunManager.getInstance(project)
        val persisted = Element("configuration")
        current.configuration.writeExternal(persisted)
        val saved = manager.createConfiguration("My shop", current.factory)
        saved.configuration.readExternal(persisted)
        (saved.configuration as BloodRunConfiguration).isShowConsoleOnStdOut = true
        manager.addConfiguration(saved)
        try {
            val name = myFixture.file.findElementAt(myFixture.caretOffset)!!
            assertSame(saved, ConfigurationContext(name).findExisting())
            val rerun = ExecutorAction.getRunConfigsForCurrentFile(myFixture.file, true).single()
            assertEquals("My shop", rerun.name)
            assertTrue((rerun.configuration as BloodRunConfiguration).isShowConsoleOnStdOut)
            assertEquals(listOf(saved), manager.getConfigurationSettingsList(current.type))
        } finally {
            manager.removeConfiguration(saved)
        }
    }

    fun testIncompleteSettingsAndCliFlagsAreRejected() {
        val file = myFixture.addFileToProject("check.blood", "fn main() {}")
        val config = ExecutorAction.getRunConfigsForCurrentFile(file, true).single().configuration as BloodRunConfiguration
        val script = config.target
        for (invalid in listOf(script.copy(directory = ""), script.copy(entry = ""), script.copy(entry = "--help"))) {
            config.target = invalid
            expectException(RuntimeConfigurationError::class.java) { config.checkConfiguration() }
        }
    }

    fun testCommandRequiresTrustAndToolchain() {
        val file = myFixture.addFileToProject("app.blood", "pub fn main() {}")
        val config = ExecutorAction.getRunConfigsForCurrentFile(file, true).single().configuration as BloodRunConfiguration
        val trust = expectException(ExecutionException::class.java) {
            config.target.commandLine(trusted = false, executable = Path.of("blood"))
        }
        assertTrue(trust.message.orEmpty().contains("Trust"))
        val missing = expectException(ExecutionException::class.java) {
            config.target.commandLine(trusted = true, executable = null)
        }
        assertTrue(missing.message.orEmpty().contains("PATH"))
    }

    fun testRunStandaloneScriptFromToolbar() {
        val file = myFixture.addFileToProject("my scripts/-hello world.blood", """
            namespace scratch
            pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {
                std.sys.Stdio.write_out("Hello from scratch\n")?
            }
        """.trimIndent())
        val current = ExecutorAction.getRunConfigsForCurrentFile(file, true).single()
        assertEquals("-hello world.blood", current.name)
        current.configuration.checkConfiguration()
        if (findBlood() != null) assertOutput(current, "Hello from scratch")
    }

    fun testStandaloneScriptCannotLaunchAMainInALaterNamespace() {
        val file = myFixture.configureByText("tools.blood", """
            namespace tools
            fn helper() {}
            namespace other
            pub fn main() {}
        """.trimIndent())
        assertEmpty(myFixture.findAllGutters())
        assertEmpty(ExecutorAction.getRunConfigsForCurrentFile(file, true))
    }

    fun testGutterSelectsOneOfTwoMainsAndRunsWithSiblingSources() {
        myFixture.addFileToProject("my shop/package.blood", """
            Package { name: "shop", src: "src", entry: "shop.main" }
        """.trimIndent())
        myFixture.addFileToProject("my shop/src/message.blood", """
            namespace shop.tool
            fn message() -> str { "From another file" }
        """.trimIndent())
        val file = myFixture.addFileToProject("my shop/src/app.blood", """
            namespace shop
            pub fn main() {}
            namespace shop.tool
            pub fn main() needs { std.sys.Stdio } fails { std.sys.IoError } {
                std.sys.Stdio.write_out(message())?
            }
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEquals(2, myFixture.findAllGutters().size)
        assertEmpty(ExecutorAction.getRunConfigsForCurrentFile(file, true))
        val name = file.findElementAt(file.text.lastIndexOf("main()"))!!
        val selected = ConfigurationContext(name).configuration!!
        assertEquals("shop.tool.main", selected.name)
        if (findBlood() != null) assertOutput(selected, "From another file")
    }

    private fun assertOutput(settings: RunnerAndConfigurationSettings, expected: String) {
        settings.configuration.checkConfiguration()
        val executor = DefaultRunExecutor.getRunExecutorInstance()
        val environment = ExecutionEnvironmentBuilder.create(executor, settings).build()
        Disposer.register(testRootDisposable, environment)
        val result = environment.state!!.execute(executor, environment.runner)!!
        Disposer.register(testRootDisposable, result.executionConsole!!)
        val process = result.processHandler!!
        val capture = CapturingProcessAdapter()
        process.addProcessListener(capture)
        process.startNotify()
        try {
            PlatformTestUtil.waitWithEventsDispatching("blood run did not finish", { process.isProcessTerminated }, 60)
            assertEquals(capture.output.stderr, 0, process.exitCode)
            assertEquals(expected, capture.output.stdout.trim())
        } finally {
            if (!process.isProcessTerminated) process.destroyProcess()
        }
    }
}
