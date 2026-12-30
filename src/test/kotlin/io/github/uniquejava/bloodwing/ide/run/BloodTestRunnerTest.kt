package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.execution.process.NopProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.testframework.Printable
import com.intellij.execution.testframework.Printer
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.runner.ui.SMTRunnerConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.util.Disposer
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.fixtures.IdeaTestFixtureFactory
import io.github.uniquejava.bloodwing.ide.completion.withoutServers
import io.github.uniquejava.bloodwing.toolchain.findBlood
import java.io.File
import java.nio.file.Path
import org.junit.Assert.assertThrows as expectException

class BloodTestRunnerTest : BasePlatformTestCase() {
    override fun createTempDirTestFixture() = IdeaTestFixtureFactory.getFixtureFactory().createTempDirTestFixture()

    private val executor get() = DefaultRunExecutor.getRunExecutorInstance()
    private lateinit var result: DefaultExecutionResult
    private lateinit var configuration: BloodRunConfiguration

    override fun setUp() {
        super.setUp()
        withoutServers(testRootDisposable)
        val type = ConfigurationTypeUtil.findConfigurationType(BloodRunConfigurationType::class.java)
        configuration = RunManager.getInstance(project).createConfiguration("Shop", type).configuration as BloodRunConfiguration
        val manifest = myFixture.addFileToProject("my shop/package.blood", """Package { name: "shop", src: "src" }""")
        configuration.target = BloodRunTarget(manifest.virtualFile.parent.path, "", BloodRunKind.PACKAGE)
    }

    private fun runTests(output: String, exitCode: Int = 0, stopped: Boolean = false): SMTRunnerConsoleView {
        val process = object : NopProcessHandler() {
            fun finish() = notifyProcessTerminated(exitCode)
        }
        result = configuration.testResult(executor, process, configuration.target)
        val console = result.executionConsole as SMTRunnerConsoleView
        Disposer.register(testRootDisposable, console)
        process.startNotify()
        for (part in output.chunked(31)) process.notifyTextAvailable(part, ProcessOutputTypes.STDOUT)
        if (stopped) process.putUserData(ProcessHandler.TERMINATION_REQUESTED, true)
        process.finish()
        PlatformTestUtil.waitWithEventsDispatching("No results", { !console.resultsViewer.isRunning }, 5)
        assertEquals(exitCode, process.exitCode)
        return console
    }

    // Blood 0.0.26 receipts with unrelated build and engine metadata removed.
    private val cached = """
        {"choices":[{"name":"shop.invoice.total","path":"src/tests.blood","cases":1,"cached":true,
          "observation":{"stop":"Complete","ran":1,"detail":"","stdout":"","stderr":""}}],
         "exclusions":[],"refusals":[],"picked":1,"executed":0,"cached":1,"passed":1,
         "failed":0,"skipped":0,"refused":0,"omitted":0,"ok":true,"exit_code":0}
    """.trimIndent()

    fun testCachedPassWithZeroExecuted() {
        val viewer = runTests(cached).resultsViewer
        val suite = viewer.testsRootNode.children.single()
        assertEquals("shop.invoice", suite.name)
        val test = suite.children.single()
        assertEquals("shop.invoice.total", test.name)
        assertTrue(test.isPassed)
        assertTrue("Cached pass" in test.consoleText())
        assertEquals(1, viewer.finishedTestCount)
        assertTrue(viewer.testsRootNode.isPassed)
    }

    private val mixed = """
        {"choices":[
         {"name":"shop.total","path":"src/shop tests.blood","cases":1,"cached":false,"observation":{"stop":"Failed","ran":1,
          "detail":"blood failure: assert failed in shop:shop.total (src/shop tests.blood:3)\n2100 != 2101\n",
          "stdout":"checking tea\n","stderr":"diagnostic\n"}},
         {"name":"shop.invoice.total","path":"src/shop tests.blood","cases":1,"cached":false,
          "observation":{"stop":"Complete","ran":1,"detail":"","stdout":"","stderr":""}}],
         "exclusions":[{"name":"shop.offline","why":"no network"}],"refusals":[],
         "picked":2,"executed":2,"cached":0,"passed":1,"failed":1,"skipped":1,"refused":0,
         "omitted":0,"ok":false,"exit_code":1}
    """.trimIndent()

    fun testFailureAndSkipKeepTheirDetailsAndNamespace() {
        val viewer = runTests(mixed, 1).resultsViewer
        val (shop, invoice) = viewer.testsRootNode.children
        assertEquals("shop", shop.name)
        assertTrue(invoice.children.single().isPassed)
        val (failed, skipped) = shop.children
        assertTrue(failed.isDefect)
        assertTrue("2100 != 2101" in failed.errorMessage.orEmpty())
        assertTrue(skipped.isIgnored)
        assertTrue("no network" in skipped.consoleText())
        val text = failed.consoleText()
        assertTrue(text, "checking tea" in text && "diagnostic" in text && "2100 != 2101" in text)
        assertEquals(1, viewer.failedTestCount)
        assertEquals(1, viewer.ignoredTestCount)
        assertEquals(3, viewer.finishedTestCount)
    }

    fun testLocalScopeReportsOmittedTestsWithoutCountingThemAsSkipped() {
        val viewer = runTests(cached.replace("\"omitted\":0", "\"omitted\":2")).resultsViewer
        assertTrue(viewer.testsRootNode.isPassed)
        assertEquals(1, viewer.finishedTestCount)
        assertEquals(0, viewer.ignoredTestCount)
        assertTrue("omitted=2" in viewer.testsRootNode.consoleText())
    }

    fun testCrashBeforeFirstCaseStillAppearsAsAFailedTest() {
        val output = mixed.replace("\"Failed\",\"ran\":1", "\"Crash\",\"ran\":0")
            .replace("\"executed\":2", "\"executed\":1")
        val viewer = runTests(output, 1).resultsViewer
        assertTrue(viewer.testsRootNode.allTests.single { it.name == "shop.total" }.isDefect)
        assertEquals(1, viewer.failedTestCount)
        assertTrue("executed=1" in viewer.testsRootNode.consoleText())
    }

    fun testIncompleteOrInconsistentReceiptsNeverPass() {
        for (output in listOf(
            cached.dropLast(1), cached + " junk", "{}", "[]", "null",
            cached.replace("\"cases\":1", "\"cases\":2"), cached.replace("\"passed\":1", "\"passed\":2"),
            cached.replace("Complete", "Unknown"), cached.replace("\"ran\":1", "\"ran\":0"),
            cached.replace("\"cached\":true", "\"cached\":false"), cached.replace("\"ok\":true", "\"ok\":false"),
        )) {
            val root = runTests(output).resultsViewer.testsRootNode
            assertTrue(output, root.isDefect)
            assertTrue(root.children.single().errorMessage.orEmpty().contains("Invalid Blood test output"))
        }
    }

    fun testRefusalProcessFailureAndCancellationAreDistinct() {
        fun error(output: String, exit: Int, stopped: Boolean = false): String {
            val root = runTests(output, exit, stopped).resultsViewer.testsRootNode
            assertTrue(root.isDefect)
            return root.children.single().errorMessage.orEmpty()
        }
        val refused = """{"choices":[],"exclusions":[],"refusals":[{"name":"request","why":"no matching tests"}],
            "picked":0,"executed":0,"cached":0,"passed":0,"failed":0,"skipped":0,"refused":1,"omitted":0,"ok":false,"exit_code":2}"""
        assertTrue("no matching tests" in error(refused, 2))
        assertTrue("unbound_name" in error(refused.replace("no matching tests", "[load] rejected unbound_name: typo"), 2))
        assertTrue("exit code 9" in error(cached, 9))
        assertTrue("cancelled" in error(cached, 0, true))
    }

    fun testNavigationUsesAssertionThenDeclarationEvenForDottedTitlesAndSpaces() {
        val source = myFixture.addFileToProject("my shop/src/shop tests.blood", """
            namespace shop
            test "total.v2 (sale)" {
                assert false
            }
            namespace shop.invoice
            test "total" {}
        """.trimIndent())
        fun checkLine(output: String, line: Int) {
            val console = runTests(output.replace("shop.total", "shop.total.v2 (sale)"), 1)
            val suite = console.resultsViewer.testsRootNode.children.first()
            assertEquals("shop", suite.name)
            val failed = suite.children.first()
            val location = failed.getLocation(project, GlobalSearchScope.allScope(project))!!
            val descriptor = failed.getDescriptor(location, console.properties) as OpenFileDescriptor
            assertEquals(source.virtualFile, descriptor.file)
            assertEquals(line, source.viewProvider.document!!.getLineNumber(descriptor.offset) + 1)
        }
        checkLine(mixed, 3)
        checkLine(mixed.replace(":3)", ":999)"), 2)
        checkLine(mixed.replace(" (src/shop tests.blood:3)", ""), 2)
    }

    fun testRerunUsesOnlyFailedIdentitiesFromTheOriginalPackage() {
        val original = configuration.target
        runTests(mixed, 1)
        configuration.target = original.copy(directory = "/other")
        val retry = retrySelection()
        val blood = Path.of("blood")
        val command = retry.commandLine(true, blood) {
            assertEquals(listOf("test", ".", "--exact", "-k", "shop.total", "--list", "--json"), it.parametersList.list)
            """{"ok":true,"choices":[{"name":"shop.total","path":"src/shop tests.blood"}]}"""
        }
        assertEquals(original.directory, command.workDirectory.path)
        assertEquals(listOf("test", ".", "--exact", "-k", "shop.total"), command.parametersList.list)
        assertEquals("/other", configuration.target.directory)
        expectException(ExecutionException::class.java) {
            retry.commandLine(false, blood) { error("Untrusted") }
        }
        expectException(ExecutionException::class.java) {
            retry.commandLine(true, blood) {
                """{"ok":true,"choices":[{"name":"shop.total","path":"sibling/tests.blood"}]}"""
            }
        }
    }

    fun testMultipleFailuresRetryWithPositionalNamesWhenSuffixesCollide() {
        val output = mixed.replace("Complete", "Timeout").replace("\"passed\":1", "\"passed\":0")
            .replace("\"failed\":1", "\"failed\":2")
        runTests(output, 1)
        val command = retrySelection().commandLine(true, Path.of("blood")) {
            val extra = if (it.parametersList.list[1] == ".") """,{"name":"other.shop.total","path":"other.blood"}""" else ""
            """{"ok":true,"choices":[{"name":"shop.total","path":"src/shop tests.blood"},
              {"name":"shop.invoice.total","path":"src/shop tests.blood"}$extra]}"""
        }
        assertEquals(listOf("test", "shop.total", "shop.invoice.total", "--exact", "-k", "shop.total",
            "-k", "shop.invoice.total"), command.parametersList.list)
    }

    fun testCompileErrorDoesNotHideOtherResultsOrBecomeARetryTarget() {
        val receipt = mixed.replace("\"refusals\":[]", """
            "refusals":[{"name":"shop.bad","why":"[check] rejected untyped_literal"}]
        """.trimIndent()).replace("\"choices\":[", """
            "choices":[{"name":"shop.bad","path":"src/shop tests.blood","cached":false,
                        "refusal":"[check] rejected untyped_literal","observation":null},
        """.trimIndent()).replace("\"picked\":2", "\"picked\":3").replace("\"refused\":0", "\"refused\":1")
        val root = runTests(receipt, 1).resultsViewer.testsRootNode
        val failed = root.allTests.single { it.name == "shop.total" }
        assertTrue("2100 != 2101" in failed.consoleText())
        assertTrue("untyped_literal" in root.consoleText())
        assertEquals(listOf("shop.total"), retrySelection().failures.map { it.name })
    }

    fun testSkippedOnlyUsesTheDeclaringNamespaceWithoutAReportedPath() {
        val source = myFixture.addFileToProject("my shop/src/tests.blood", """
            namespace shop
            @skip("wip") test "invoice.total" {}
        """.trimIndent())
        val output = """{"choices":[],"refusals":[],"exclusions":[{"name":"shop.invoice.total","why":"wip"}],
            "picked":0,"executed":0,"cached":0,"passed":0,"failed":0,"skipped":1,"refused":0,"omitted":0,"ok":true,"exit_code":0}"""
        val suite = runTests(output).resultsViewer.testsRootNode.children.single()
        assertEquals("shop", suite.name)
        val test = suite.children.single()
        assertTrue(test.isIgnored)
        assertEquals(source.virtualFile, test.getLocation(project, GlobalSearchScope.allScope(project))!!.virtualFile)
    }

    fun testWorkspaceRetryDisambiguatesSameNameByFile() {
        myFixture.addFileToProject("workspace.blood", """Workspace { members: ["my shop", "child"] }""")
        val own = myFixture.addFileToProject("my shop/src/shop tests.blood", "namespace shop\ntest \"total\" {}")
        myFixture.addFileToProject("child/package.blood", """Package { name: "child" }""")
        val other = myFixture.addFileToProject("child/spec.blood", "namespace shop\ntest \"total\" {}")
        val output = mixed.replace("src/shop tests.blood", "my shop/src/shop tests.blood")
            .replace("shop.invoice.total\",\"path\":\"my shop/src/shop tests.blood", "shop.total\",\"path\":\"child/spec.blood")
            .replace(":3)", ":2)")
        val suite = runTests(output, 1).resultsViewer.testsRootNode.children.single()
        val results = suite.children.filter { it.name == "shop.total" }
        assertEquals(listOf(own.virtualFile, other.virtualFile), results.map {
            it.getLocation(project, GlobalSearchScope.allScope(project))?.virtualFile
        })
        val command = retrySelection().commandLine(true, Path.of("blood")) {
            val local = """{"name":"shop.total","path":"my shop/src/shop tests.blood"}"""
            if (own.virtualFile.path in it.parametersList.list) """{"ok":true,"choices":[$local]}"""
            else """{"ok":true,"choices":[$local,{"name":"shop.total","path":"child/spec.blood"}]}"""
        }
        assertEquals(listOf("test", own.virtualFile.path, "--exact", "-k", "shop.total"), command.parametersList.list)
    }

    private fun retrySelection(): BloodRunTarget {
        val environment = ExecutionEnvironmentBuilder.create(executor, configuration).build()
        Disposer.register(testRootDisposable, environment)
        val action = result.restartActions.filterIsInstance<AbstractRerunFailedTestsAction>().single()
        val profile = action.getRunProfileTestAccessor(environment)!!
        return (profile.getState(executor, environment) as BloodTestState).selection
    }

    fun testPropertyFailureWithoutAssertionLocationFallsBackToDeclaration() {
        val file = myFixture.addFileToProject("my shop/src/shop tests.blood", """
            namespace shop
            prop "total" (seed: u64) { assert false }
        """.trimIndent())
        val viewer = runTests(mixed.replace(" (src/shop tests.blood:3)", ""), 1).resultsViewer
        val failed = viewer.testsRootNode.allTests.single { it.name == "shop.total" }
        val location = failed.getLocation(project, GlobalSearchScope.allScope(project))!!
        assertEquals(file.virtualFile, location.virtualFile)
        assertEquals(file.text.indexOf("prop"), location.psiElement.textOffset)
    }

    fun testEngineRefusalKeepsTheOtherFailureAndItsOwnOutput() {
        val receipt = mixed.replace("\"Complete\"", "\"Gap\"")
            .replace("\"passed\":1", "\"passed\":0").replace("\"refused\":0", "\"refused\":1")
            .replace("\"refusals\":[]", """"refusals":[{"name":"shop.invoice.total","why":"engine gap"}]""")
            .replace("\"stdout\":\"\"", "\"stdout\":\"partial output\"")
        val root = runTests(receipt, 1).resultsViewer.testsRootNode
        assertTrue("engine gap" in root.consoleText())
        assertTrue("partial output" in root.consoleText())
        assertEquals(listOf("shop.total"), retrySelection().failures.map { it.name })
    }

    fun testInstalledBloodShopFailureAndRetry() {
        if (findBlood() == null) return
        val example = File("test-project")
        for (path in listOf("package.blood", "src/shop.blood", "src/prices.blood", "src/fixed_prices.blood")) {
            myFixture.addFileToProject("copy/$path", example.resolve(path).readText())
        }
        val path = "src/shop_tests.blood"
        val source = example.resolve(path).readText().replace("== 2_100", "== 2_101")
        val file = myFixture.addFileToProject("copy/$path", source)
        configuration.target = BloodRunTarget(file.virtualFile.parent.parent.path, file.virtualFile.path, BloodRunKind.RELATED)
        val environment = ExecutionEnvironmentBuilder.create(executor, configuration).build()
        Disposer.register(testRootDisposable, environment)

        fun execute(state: RunProfileState, expected: Int) {
            result = state.execute(executor, environment.runner) as DefaultExecutionResult
            val console = result.executionConsole as SMTRunnerConsoleView
            Disposer.register(testRootDisposable, console)
            val process = result.processHandler!!
            process.startNotify()
            val viewer = console.resultsViewer
            try {
                PlatformTestUtil.waitWithEventsDispatching("Shop tests did not finish", {
                    process.isProcessTerminated && !viewer.isRunning
                }, 60)
                assertEquals(1, process.exitCode)
                assertEquals(expected, viewer.finishedTestCount)
                assertEquals(1, viewer.failedTestCount)
                val failure = viewer.testsRootNode.children.single().children.single { it.isDefect }
                assertEquals("shop.totals use the provided prices", failure.name)
                assertTrue("2100 != 2101" in failure.errorMessage.orEmpty())
                val location = failure.getLocation(project, GlobalSearchScope.allScope(project))!!
                assertEquals(file.virtualFile, location.virtualFile)
                val document = file.viewProvider.document!!
                assertEquals(document.getLineNumber(source.indexOf("== 2_101")), document.getLineNumber(location.psiElement.textOffset))
            } finally {
                if (!process.isProcessTerminated) process.destroyProcess()
            }
        }

        execute(environment.state!!, 5)
        val action = result.restartActions.filterIsInstance<AbstractRerunFailedTestsAction>().single()
        execute(action.getRunProfileTestAccessor(environment)!!.getState(executor, environment)!!, 1)
    }
}

internal fun Printable.consoleText() = buildString {
    printOn(object : Printer {
        override fun print(text: String, type: ConsoleViewContentType) { append(text) }
        override fun printHyperlink(text: String, info: HyperlinkInfo?) { append(text) }
        override fun onNewAvailable(printable: Printable) = printable.printOn(this)
        override fun mark() = Unit
    })
}
