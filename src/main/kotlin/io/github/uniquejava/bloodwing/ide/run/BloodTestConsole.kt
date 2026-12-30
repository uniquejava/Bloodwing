package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.DefaultExecutionResult
import com.intellij.execution.Executor
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessOutputType
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.testframework.TestConsoleProperties
import com.intellij.execution.testframework.actions.AbstractRerunFailedTestsAction
import com.intellij.execution.testframework.sm.SMCustomMessagesParsing
import com.intellij.execution.testframework.sm.SMTestRunnerConnectionUtil
import com.intellij.execution.testframework.sm.runner.OutputToGeneralTestEventsConverter
import com.intellij.execution.testframework.sm.runner.SMTRunnerConsoleProperties
import com.intellij.execution.testframework.sm.runner.events.TestFailedEvent
import com.intellij.execution.testframework.sm.runner.events.TestFinishedEvent
import com.intellij.execution.testframework.sm.runner.events.TestIgnoredEvent
import com.intellij.execution.testframework.sm.runner.events.TestOutputEvent
import com.intellij.execution.testframework.sm.runner.events.TestStartedEvent
import com.intellij.execution.testframework.sm.runner.events.TestSuiteFinishedEvent
import com.intellij.execution.testframework.sm.runner.events.TestSuiteStartedEvent
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.module.Module
import com.intellij.openapi.util.Key

internal fun BloodRunConfiguration.testResult(
    executor: Executor,
    process: ProcessHandler,
    target: BloodRunTarget,
): DefaultExecutionResult {
    val properties = BloodTestProperties(this, executor, process, target.directory)
    val console = SMTestRunnerConnectionUtil.createConsole(properties)
    console.attachToProcess(process)
    val retry = object : AbstractRerunFailedTestsAction(console) {
        override fun isActive(e: AnActionEvent) = properties.failures.isNotEmpty() && super.isActive(e)

        override fun getRunProfile(environment: ExecutionEnvironment): MyRunProfile? {
            val failures = properties.failures.takeIf { it.isNotEmpty() } ?: return null
            val selection = target.copy(failures = failures)
            return object : MyRunProfile(this@testResult) {
                override fun getModules() = emptyArray<Module>()
                override fun getState(executor: Executor, environment: ExecutionEnvironment) =
                    BloodTestState(this@testResult, selection)
            }
        }
    }
    retry.init(properties)
    retry.setModel(console.resultsViewer)
    return DefaultExecutionResult(console, process).apply { setRestartActions(retry) }
}

private class BloodTestProperties(
    configuration: BloodRunConfiguration,
    executor: Executor,
    val process: ProcessHandler,
    val directory: String,
) : SMTRunnerConsoleProperties(configuration, "Blood", executor), SMCustomMessagesParsing {
    @Volatile var failures: List<BloodTestId> = emptyList()

    override fun createTestEventsConverter(name: String, properties: TestConsoleProperties) =
        BloodTestConverter(name, this)
}

private class BloodTestConverter(name: String, private val run: BloodTestProperties) :
    OutputToGeneralTestEventsConverter(name, run) {
    private val stdout = StringBuilder()

    override fun process(text: String, outputType: Key<*>) {
        if (ProcessOutputType.isStdout(outputType)) stdout.append(text)
        else processor.onUncapturedOutput(text, outputType)
    }

    override fun flushBufferOnProcessTermination(exitCode: Int) {
        val output = stdout.toString()
        val report = try {
            require(run.process.getUserData(ProcessHandler.TERMINATION_REQUESTED) != true && exitCode !in listOf(130, 143)) {
                "Blood tests cancelled"
            }
            readTestReport(output, exitCode)
        } catch (e: IllegalArgumentException) {
            showProblem("${e.message} (exit code $exitCode)", output)
            return
        }
        processor.onUncapturedOutput(report.summary + "\n", ProcessOutputTypes.STDOUT)
        run.failures = report.tests.filter { it.failed }.map { it.id }
        val sources = testSources(run.directory, report.tests)
        for ((namespace, tests) in report.tests.groupBy { sources.getValue(it.id).namespace }) {
            processor.onSuiteStarted(TestSuiteStartedEvent(namespace, null))
            for (test in tests) show(test, sources.getValue(test.id).url)
            processor.onSuiteFinished(TestSuiteFinishedEvent(namespace))
        }
        if (report.problem.isNotEmpty()) showProblem(report.problem, null)
    }

    private fun showProblem(message: String, output: String?) {
        val name = "Blood test run"
        processor.onTestStarted(TestStartedEvent(name, null).apply { setConfig(true) })
        processor.onTestFailure(TestFailedEvent(name, message, output, true, null, null))
        processor.onTestFinished(TestFinishedEvent(name, null))
    }

    private fun show(test: BloodTestResult, url: String?) {
        val name = test.id.name
        processor.onTestStarted(TestStartedEvent(name, url))
        if (test.cached) {
            val message = if (test.outcome == TestOutcome.PASSED) "Cached pass" else "Cached result"
            processor.onTestOutput(TestOutputEvent(name, "$message\n", true))
        }
        if (test.stdout.isNotEmpty()) processor.onTestOutput(TestOutputEvent(name, test.stdout, true))
        if (test.stderr.isNotEmpty()) processor.onTestOutput(TestOutputEvent(name, test.stderr, false))
        when (test.outcome) {
            TestOutcome.PASSED -> Unit
            TestOutcome.SKIPPED -> processor.onTestIgnored(TestIgnoredEvent(name, test.detail, null))
            TestOutcome.FAILED, TestOutcome.ERROR, TestOutcome.REFUSED ->
                processor.onTestFailure(TestFailedEvent(name, test.detail, null, test.outcome == TestOutcome.ERROR, null, null))
        }
        processor.onTestFinished(TestFinishedEvent(name, null))
    }
}
