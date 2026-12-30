package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.ExecutorAction
import com.intellij.execution.actions.RunCurrentFileExecutorAction
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunnerSettings
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.process.CapturingProcessAdapter
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ProgramRunner
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.icons.AllIcons
import com.intellij.ide.DataManager
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.components.service
import com.intellij.openapi.editor.markup.GutterIconRenderer
import com.intellij.openapi.options.Configurable
import com.intellij.openapi.options.advanced.AdvancedSettings
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VfsUtil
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

    private fun editorAction(id: String): AnAction {
        val menu = ActionManager.getInstance().getAction("EditorPopupMenu") as ActionGroup
        return menu.getChildren(null).single { ActionManager.getInstance().getId(it) == id }
    }

    fun testRelatedTestsFromSourceWithoutTestsUseItsPath() {
        withRecordedRuns { manager, launched ->
            val manifest = myFixture.addFileToProject("my shop/package.blood", """Package { name: "shop", src: "src" }""")
            val file = myFixture.addFileToProject("my shop/src/item prices.blood", "namespace shop")
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            val action = editorAction("Bloodwing.RunRelatedTests")
            val event = editorEvent(action)
            assertEquals("Run Related Tests", event.presentation.text)
            assertTrue(event.presentation.isEnabledAndVisible)
            runAction(launched, action)
            val config = launched.single() as BloodRunConfiguration
            val xml = Element("configuration")
            config.writeExternal(xml)
            val other = myFixture.addFileToProject("my shop/src/other.blood", "namespace shop")
            myFixture.configureFromExistingVirtualFile(other.virtualFile)
            val saved = manager.createConfiguration("Prices", config.factory!!).configuration as BloodRunConfiguration
            saved.readExternal(xml)
            saved.checkConfiguration()
            val command = saved.target.commandLine(true, Path.of("blood")) { error("CLI selects related tests") }
            assertEquals(manifest.virtualFile.parent.path, command.workDirectory.path)
            assertEquals(listOf("test", file.virtualFile.path), command.parametersList.list)
        }
    }

    fun testPackageRunStaysInOneWorkspaceMemberAfterSwitchingEditors() {
        withRecordedRuns { manager, launched ->
            myFixture.addFileToProject("workspace.blood", """Workspace { members: ["shop", "other"] }""")
            val manifest = myFixture.addFileToProject("shop/package.blood", """Package { name: "shop" }""")
            val source = myFixture.addFileToProject("shop/app.blood", """
                namespace shop
                pub fn main() {}
                test "main" {}
            """.trimIndent())
            myFixture.addFileToProject("other/package.blood", """Package { name: "other" }""")
            val other = myFixture.addFileToProject("other/app.blood", "namespace other")
            myFixture.configureFromExistingVirtualFile(source.virtualFile)
            val main = ExecutorAction.getRunConfigsForCurrentFile(source, true).single()
            val single = ConfigurationContext(source.findElementAt(source.text.indexOf("test "))!!).configuration!!
            manager.addConfiguration(main)
            manager.addConfiguration(single)
            val action = editorAction("Bloodwing.RunAllPackageTests")
            assertEquals("Run All Package Tests", editorEvent(action).presentation.text)
            for (run in listOf(editorAction("Bloodwing.RunRelatedTests"), action)) {
                assertTrue(editorEvent(run).presentation.isEnabledAndVisible)
                runAction(launched, run)
                val target = (launched.last() as BloodRunConfiguration).target
                expectException(ExecutionException::class.java) {
                    target.commandLine(false, Path.of("blood")) { error("Untrusted") }
                }
                expectException(ExecutionException::class.java) {
                    target.commandLine(true, null) { error("Not installed") }
                }
            }
            val pkg = launched.last() as BloodRunConfiguration
            val xml = Element("configuration")
            pkg.writeExternal(xml)
            myFixture.configureFromExistingVirtualFile(other.virtualFile)
            runAction(launched, action)
            val saved = manager.createConfiguration("Shop tests", main.factory).configuration as BloodRunConfiguration
            saved.readExternal(xml)
            saved.checkConfiguration()
            val command = saved.target.commandLine(true, Path.of("blood")) { listing ->
                assertEquals(listOf("test", ".", "--list", "--json"), listing.parametersList.list)
                """{"choices":[{"name":"shop.main","path":"shop/app.blood"}],"ok":true}"""
            }
            assertEquals(manifest.virtualFile.parent.path, command.workDirectory.path)
            assertEquals(listOf("test", "."), command.parametersList.list)
            assertEquals(5, (launched + main.configuration + single.configuration)
                .map { (it as BloodRunConfiguration).target }.distinct().size)
            myFixture.configureFromExistingVirtualFile(source.virtualFile)
            runAction(launched, action)
            assertSame(pkg, launched.last())
        }
    }

    fun testRelatedConfigurationCannotBecomeAnUnrestrictedRun() {
        withRecordedRuns { _, launched ->
            myFixture.addFileToProject("shop/package.blood", """Package { name: "shop" }""")
            val source = myFixture.addFileToProject("shop/prices.blood", "namespace shop")
            myFixture.configureFromExistingVirtualFile(source.virtualFile)
            runAction(launched, editorAction("Bloodwing.RunRelatedTests"))
            val saved = launched.single() as BloodRunConfiguration
            val target = saved.target
            for (invalid in listOf(".", target.directory, "", "--help")) {
                saved.target = target.copy(entry = invalid)
                expectException(RuntimeConfigurationError::class.java) { saved.checkConfiguration() }
                expectException(ExecutionException::class.java) {
                    saved.target.commandLine(true, Path.of("blood")) { error("No lookup") }
                }
            }
        }
    }

    fun testPackageActionsHiddenOutsidePackageSources() {
        val actions = listOf(editorAction("Bloodwing.RunRelatedTests"), editorAction("Bloodwing.RunAllPackageTests"))
        val manifest = myFixture.addFileToProject("shop/package.blood", """
            Package { name: "shop", src: "src", unloaded: ["src/excluded.blood"] }
        """.trimIndent())
        val files = listOf(manifest) + listOf("script.blood", "shop/tool.blood", "shop/src/excluded.blood", "shop/src/other.txt")
            .map { myFixture.addFileToProject(it, "namespace shop") }
        for (file in files) {
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            for (action in actions) {
                assertFalse(file.name, editorEvent(action).presentation.isVisible)
            }
        }
    }

    fun testExistingSingleTestConfigurationKeepsItsExactSelection() {
        val type = ConfigurationTypeUtil.findConfigurationType(BloodRunConfigurationType::class.java)
        val saved = RunManager.getInstance(project).createConfiguration("Shop test", type)
        // Before scope selection, a single-test configuration only stored the isTest flag.
        val xml = Element("configuration")
        for ((key, value) in mapOf("directory" to "/shop", "entry" to "shop.main", "test" to "true")) {
            xml.addContent(Element("option").setAttribute("name", key).setAttribute("value", value))
        }
        val config = saved.configuration as BloodRunConfiguration
        config.readExternal(xml)
        val command = config.target.commandLine(true, Path.of("blood")) {
            """{"choices":[{"name":"shop.main"}],"ok":true}"""
        }
        assertEquals(listOf("test", ".", "--exact", "-k", "shop.main"), command.parametersList.list)
    }

    fun testPackageRunExcludesNestedWorkspaceMember() {
        withRecordedRuns { manager, launched ->
            myFixture.addFileToProject("workspace.blood", """Workspace { members: [".", "child"] }""")
            myFixture.addFileToProject("package.blood", """Package { name: "parent" }""")
            myFixture.addFileToProject("child/package.blood", """Package { name: "child" }""")
            myFixture.addFileToProject("child/app.blood", """
                namespace child
                test "two" { assert false }
            """.trimIndent())
            val source = myFixture.addFileToProject("app.blood", """
                namespace parent
                test "one" { assert true }
            """.trimIndent())
            myFixture.configureFromExistingVirtualFile(source.virtualFile)
            runAction(launched, editorAction("Bloodwing.RunAllPackageTests"))
            val config = launched.single() as BloodRunConfiguration
            if (findBlood() != null) {
                val output = runOutput(manager.allSettings.single { it.configuration === config })
                assertTrue(output, "picked=1 " in output && "passed=1 " in output)
            }
            val local = """{"name":"parent.one","path":"app.blood"}"""
            val nested = """{"name":"child.two","path":"child/app.blood"}"""
            val both = """{"choices":[$local,$nested],"ok":true}"""
            val command = config.target.commandLine(true, Path.of("blood")) { listing ->
                if ("--exact" in listing.parametersList.list) """{"choices":[$local],"ok":true}""" else both
            }
            assertEquals(listOf("test", source.virtualFile.path, "--exact", "-k", "parent.one"), command.parametersList.list)
            expectException(ExecutionException::class.java) {
                config.target.commandLine(true, Path.of("blood")) { both }
            }
            expectException(ExecutionException::class.java) {
                config.target.commandLine(true, Path.of("blood")) { """{"choices":[$nested],"ok":true}""" }
            }
        }
    }

    fun testEditorShowsOnlyFieldsForTheSelectedScope() {
        withRecordedRuns { _, launched ->
            myFixture.addFileToProject("shop/package.blood", """Package { name: "shop" }""")
            val file = myFixture.addFileToProject("shop/prices.blood", "namespace shop")
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            for (id in listOf("Bloodwing.RunRelatedTests", "Bloodwing.RunAllPackageTests")) {
                runAction(launched, editorAction(id))
                val config = launched.last() as BloodRunConfiguration
                val editor = config.configurationEditor
                Disposer.register(testRootDisposable, editor)
                val panel = editor.component
                editor.resetFrom(config)
                val fields = UIUtil.findComponentsOfType(panel, javax.swing.JTextField::class.java)
                val expected = if (id == "Bloodwing.RunRelatedTests") {
                    listOf(file.virtualFile.parent.path, file.virtualFile.path)
                } else listOf(file.virtualFile.parent.path)
                assertEquals(expected, fields.map { it.text })
                val original = config.target
                editor.applyTo(config)
                assertEquals(original, config.target)
            }
        }
    }

    fun testSingleTestInMixedFileKeepsCurrentFileForMain() {
        val manifest = myFixture.addFileToProject("my shop/package.blood", """Package { name: "shop", src: "src" }""")
        val file = myFixture.addFileToProject("my shop/src/shop tests.blood", """
            namespace shop
            pub fn main() {}
            test "too many is refused" {}
            test "too many is refused again" {}
            namespace shop.invoice
            test "too many is refused" {}
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEquals(4, myFixture.findAllGutters().size)
        assertEquals("shop.main", ExecutorAction.getRunConfigsForCurrentFile(file, true).single().name)
        for ((offset, name) in listOf(
            file.text.indexOf("test ") to "shop.too many is refused",
            file.text.lastIndexOf("test ") to "shop.invoice.too many is refused",
        )) {
            val selected = ConfigurationContext(file.findElementAt(offset)!!).configuration!!
            val config = selected.configuration as BloodRunConfiguration
            config.checkConfiguration()
            val command = config.target.commandLine(true, Path.of("blood")) {
                """{"choices":[{"name":"$name"}],"ok":true}"""
            }
            assertEquals(manifest.virtualFile.parent.path, command.workDirectory.path)
            assertEquals(listOf("test", ".", "--exact", "-k", name), command.parametersList.list)
        }
    }

    fun testQuotedTitlesUseTheCompilerSpelling() {
        myFixture.addFileToProject("titles/package.blood", """Package { name: "titles" }""")
        val file = myFixture.addFileToProject("titles/spec.blood", """
            namespace titles.r#type.view
            test "say \"hi\" \\ \u{2603} $$ ${'$'}name ${'$'}{value}"(seed: u64) { assert seed == seed }
            test r#"say "hi""# provide { Clock.Fake } { assert true }
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEquals(2, myFixture.findAllGutters().size)
        assertEmpty(ExecutorAction.getRunConfigsForCurrentFile(file, true))
        val names = Regex("test ").findAll(file.text).map {
            val settings = ConfigurationContext(file.findElementAt(it.range.first)!!).configuration!!
            (settings.configuration as BloodRunConfiguration).target.entry
        }.toList()
        assertEquals(listOf("titles.type.view.say \"hi\" \\ ☃ $ \$name \${value}", "titles.type.view.say \"hi\""), names)
    }

    fun testOnlyCompleteTopLevelPackageTestsGetGutters() {
        myFixture.addFileToProject("pkg/package.blood", """
            Package { name: "pkg", src: "src", unloaded: ["src/disabled.blood"] }
        """.trimIndent())
        for (path in listOf("script.blood", "pkg/outside.blood", "pkg/src/disabled.blood")) {
            val excluded = myFixture.addFileToProject(path, """namespace pkg test "ignored" {}""")
            myFixture.configureFromExistingVirtualFile(excluded.virtualFile)
            assertEmpty(myFixture.findAllGutters())
        }
        val file = myFixture.addFileToProject("pkg/src/items.blood", """
            test "no namespace" {}
            namespace pkg
            // test "comment" {}
            const NOTE: str = r#"test "quoted" {}"#
            fn outer() { test "nested" {} }
            test "" {}
            test "missing layer" provide {} {}
            test "missing body"
            test "missing closing brace" {
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEquals(1, myFixture.findAllGutters().size)
        val settings = ConfigurationContext(file.findElementAt(0)!!).configuration!!
        assertEquals("no namespace", (settings.configuration as BloodRunConfiguration).target.entry)
        assertEmpty(ExecutorAction.getRunConfigsForCurrentFile(file, true))

        val halfTyped = myFixture.addFileToProject("pkg/src/partial.blood", "namespace pkg\ntest \"unfinished")
        myFixture.configureFromExistingVirtualFile(halfTyped.virtualFile)
        assertEmpty(myFixture.findAllGutters())
    }

    fun testSavedTestRefusesAmbiguousOrStaleSelectionsOnRerun() {
        myFixture.addFileToProject("sample/package.blood", """Package { name: "sample" }""")
        val file = myFixture.addFileToProject("sample/tests.blood", """
            namespace sample
            test "hello" {}
        """.trimIndent())
        val keyword = file.findElementAt(file.text.indexOf("test "))!!
        val selected = ConfigurationContext(keyword).configuration!!
        val saved = RunManager.getInstance(project).createConfiguration("My test", selected.factory)
        val xml = Element("configuration")
        selected.configuration.writeExternal(xml)
        saved.configuration.readExternal(xml)
        val target = (saved.configuration as BloodRunConfiguration).target
        val blood = Path.of("blood")
        expectException(ExecutionException::class.java) { target.commandLine(false, blood) { error("Untrusted") } }
        expectException(ExecutionException::class.java) { target.commandLine(true, null) { error("Not installed") } }

        val command = target.commandLine(true, blood) { listing ->
            assertEquals(listOf("test", ".", "--exact", "-k", "sample.hello", "--list", "--json"), listing.parametersList.list)
            """{"choices":[{"name":"sample.hello"}],"ok":true}"""
        }
        assertEquals(listOf("test", ".", "--exact", "-k", "sample.hello"), command.parametersList.list)
        for (listing in listOf(
            """{"choices":[{"name":"other.sample.hello"},{"name":"sample.hello"}],"ok":true}""",
            // After renaming sample.hello, --exact can still pick the other namespace by suffix.
            """{"choices":[{"name":"other.sample.hello"}],"ok":true}""",
            """{"choices":[],"ok":false}""",
            "invalid output",
        )) {
            expectException(ExecutionException::class.java) { target.commandLine(true, blood) { listing } }
        }
    }

    fun testGutterReusesSavedTestWithTemporaryToolbarSelection() {
        withRecordedRuns { manager, launched ->
            toggleKeepToolbarSelection(true)
            myFixture.addFileToProject("mixed/package.blood", """Package { name: "mixed" }""")
            val file = myFixture.addFileToProject("mixed/app.blood", """
                namespace mixed
                pub fn main() {}
                test "main" {}
                <caret>test "go" {}
            """.trimIndent())
            myFixture.configureFromExistingVirtualFile(file.virtualFile)
            val main = ExecutorAction.getRunConfigsForCurrentFile(myFixture.file, true).single()
            manager.setTemporaryConfiguration(main)
            manager.selectedConfiguration = main
            val keyword = myFixture.file.findElementAt(myFixture.caretOffset)!!
            val saved = ConfigurationContext(keyword).configuration!!
            saved.name = "My test"
            manager.addConfiguration(saved)
            val run = gutterRunAction()
            repeat(2) {
                runAction(launched, run)
                assertSame(saved.configuration, launched.last())
                assertSame(main, manager.selectedConfiguration)
            }
            val sameName = file.findElementAt(file.text.indexOf("test "))!!
            val test = ConfigurationContext(sameName).configuration!!.configuration as BloodRunConfiguration
            assertEquals("mixed.main", test.target.entry)
            assertEquals(BloodRunKind.SINGLE_TEST, test.target.kind)
        }
    }

    fun testInstalledBloodRunsOnlyTheSelectedTestAndRefusesARenamedTarget() {
        if (findBlood() == null) return
        myFixture.addFileToProject("workspace.blood", """Workspace { members: ["my shop", "other"] }""")
        myFixture.addFileToProject("other/package.blood", """Package { name: "other" }""")
        val other = myFixture.addFileToProject("other/tests.blood", """
            namespace shop.invoice
            test "say \"bye\"" { assert true }
        """.trimIndent())
        myFixture.addFileToProject("my shop/package.blood", """Package { name: "shop" }""")
        val file = myFixture.addFileToProject("my shop/shop_tests.blood", """
            namespace shop
            test "say \"hi\"" { assert false }
            namespace shop.invoice
            test "say \"hi\"" { assert true }
            test "say \"hi\" again" { assert false }
        """.trimIndent())
        val keyword = file.findElementAt(file.text.indexOf("test ", file.text.indexOf("namespace shop.invoice")))!!
        val selected = ConfigurationContext(keyword).configuration!!
        val output = runOutput(selected)
        assertTrue(output, "picked=1 " in output && "passed=1 " in output)
        runWriteAction {
            VfsUtil.saveText(file.virtualFile, file.text.replace("hi", "new"))
            VfsUtil.saveText(other.virtualFile, other.text.replace("bye", "hi"))
        }
        val error = expectException(ExecutionException::class.java) { runOutput(selected) }
        assertTrue(error.message.orEmpty(), "exit code 2" in error.message.orEmpty())
    }

    fun testUnqualifiedTitleStartingWithDashIsAFilterValue() {
        myFixture.addFileToProject("flags/package.blood", """Package { name: "flags" }""")
        val file = myFixture.addFileToProject("flags/tests.blood", """test "--help" { assert true }""")
        val selected = ConfigurationContext(file.findElementAt(0)!!).configuration!!
        val config = selected.configuration as BloodRunConfiguration
        config.checkConfiguration()
        val command = config.target.commandLine(true, Path.of("blood")) {
            """{"ok":true,"choices":[{"name":"--help"}]}"""
        }
        assertEquals(listOf("test", ".", "--exact", "-k=--help"), command.parametersList.list)
    }

    fun testTitleHolesAreLiteralEvenWhenTheyContainDeclarationKeywords() {
        myFixture.addFileToProject("holes/package.blood", """Package { name: "holes" }""")
        val file = myFixture.addFileToProject("holes/tests.blood", """
            namespace shop
            test "uses ${'$'}{namespace}" {}
            test "second" {}
        """.trimIndent())
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        assertEquals(2, myFixture.findAllGutters().size)
        val keyword = file.findElementAt(file.text.lastIndexOf("test "))!!
        val selected = ConfigurationContext(keyword).configuration!!
        assertEquals("shop.second", (selected.configuration as BloodRunConfiguration).target.entry)
    }

    fun testBlockTitlesStripOnlyPhysicalIndentationAndRequireUnicodeScalars() {
        myFixture.addFileToProject("block/package.blood", """Package { name: "block" }""")
        val file = myFixture.addFileToProject("block/tests.blood",
            "namespace shop\ntest \"\"\"\n    a\\n    b\\rC\n    \"\"\" {}\ntest \"\\u{D800}\" {}")
        myFixture.configureFromExistingVirtualFile(file.virtualFile)
        val selected = ConfigurationContext(file.findElementAt(file.text.indexOf("test "))!!).configuration!!
        assertEquals("shop.a\n    b\rC", (selected.configuration as BloodRunConfiguration).target.entry)
        assertEquals(1, myFixture.findAllGutters().size)
    }

    fun testDottedSuffixCollisionNeedsAUniquePositionalMatch() {
        myFixture.addFileToProject("collision/package.blood", """Package { name: "shop" }""")
        val file = myFixture.addFileToProject("collision/spec.blood", """
            namespace shop
            test "hello" { assert true }
            namespace other
            test "shop.hello" { assert false }
        """.trimIndent())
        val selected = ConfigurationContext(file.findElementAt(file.text.indexOf("test "))!!).configuration!!
        val config = selected.configuration as BloodRunConfiguration
        val command = config.target.commandLine(true, Path.of("blood")) {
            if (it.parametersList.list[1] == ".") {
                """{"choices":[{"name":"other.shop.hello"},{"name":"shop.hello"}],"ok":true}"""
            } else {
                """{"choices":[{"name":"shop.hello"}],"ok":true}"""
            }
        }
        assertEquals(listOf("test", "shop.hello", "--exact", "-k", "shop.hello"), command.parametersList.list)
        if (findBlood() != null) assertTrue("picked=1 " in runOutput(selected))
    }

    fun testSkippedSelectionCanReportItsReasonInTheConsole() {
        myFixture.addFileToProject("skip/package.blood", """Package { name: "shop" }""")
        val file = myFixture.addFileToProject("skip/spec.blood", """
            namespace shop
            @skip("wip") test "skip me" { assert false }
        """.trimIndent())
        val selected = ConfigurationContext(file.findElementAt(file.text.indexOf("test "))!!).configuration!!
        val config = selected.configuration as BloodRunConfiguration
        val command = config.target.commandLine(true, Path.of("blood")) {
            """{"choices":[],"exclusions":[{"name":"shop.skip me","why":"wip"}],"ok":true}"""
        }
        assertEquals(listOf("test", ".", "--exact", "-k", "shop.skip me"), command.parametersList.list)
        if (findBlood() != null) {
            val output = runOutput(selected)
            assertTrue(output, "skipped=1 " in output && "wip" in output)
        }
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
            runAction(launched, run)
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
            runAction(launched, run)
            runAction(launched, run)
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
                runAction(launched, gutterRunAction())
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

    private fun runAction(launched: List<RunProfile>, run: AnAction) {
        val count = launched.size
        run.actionPerformed(editorEvent(run))
        PlatformTestUtil.waitWithEventsDispatching("No run launched", { launched.size > count }, 10)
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
            config.target.commandLine(trusted = false, executable = Path.of("blood")) { error("Not a test") }
        }
        assertTrue(trust.message.orEmpty().contains("Trust"))
        val missing = expectException(ExecutionException::class.java) {
            config.target.commandLine(trusted = true, executable = null) { error("Not a test") }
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
        if (findBlood() != null) assertEquals("Hello from scratch", runOutput(current))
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
        if (findBlood() != null) assertEquals("From another file", runOutput(selected))
    }

    private fun runOutput(settings: RunnerAndConfigurationSettings): String {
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
            if ((settings.configuration as BloodRunConfiguration).target.kind != BloodRunKind.PROGRAM) {
                val viewer = (result.executionConsole as SMTRunnerConsoleView).resultsViewer
                PlatformTestUtil.waitWithEventsDispatching("Test tree still running", { !viewer.isRunning }, 5)
                assertEquals(capture.output.stdout, 0, viewer.failedTestCount)
                assertEquals(1, viewer.finishedTestCount)
                return viewer.testsRootNode.consoleText()
            }
            return capture.output.stdout.trim()
        } finally {
            if (!process.isProcessTerminated) process.destroyProcess()
        }
    }
}
