package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.ExecutorAction
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.CapturingProcessAdapter
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.icons.AllIcons
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import io.github.uniquejava.bloodwing.ide.completion.withoutServers
import io.github.uniquejava.bloodwing.toolchain.findBlood
import org.jdom.Element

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
        manager.addConfiguration(saved)
        try {
            val name = myFixture.file.findElementAt(myFixture.caretOffset)!!
            assertSame(saved, ConfigurationContext(name).findExisting())
        } finally {
            manager.removeConfiguration(saved)
        }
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
