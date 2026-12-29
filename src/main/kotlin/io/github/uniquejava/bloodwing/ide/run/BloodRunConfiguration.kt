package io.github.uniquejava.bloodwing.ide.run

import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.LocatableRunConfigurationOptions
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.SimpleConfigurationType
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import io.github.uniquejava.bloodwing.BloodFileType
import io.github.uniquejava.bloodwing.toolchain.findBlood
import java.nio.file.Path

class BloodRunConfigurationType : SimpleConfigurationType(
    "BloodRun", "Blood", "Run a Blood program or test", NotNullLazyValue.lazy { BloodFileType.INSTANCE.icon },
), DumbAware {
    override fun createTemplateConfiguration(project: Project) = BloodRunConfiguration(project, this)
    override fun getOptionsClass() = BloodRunOptions::class.java
}

class BloodRunOptions : LocatableRunConfigurationOptions() {
    var directory by string()
    var entry by string()
    var isTest by property(false)
}

internal data class BloodRunTarget(val directory: String, val entry: String, val isTest: Boolean = false) {
    fun commandLine(
        trusted: Boolean,
        executable: Path?,
        listTests: (GeneralCommandLine) -> String,
    ): GeneralCommandLine {
        if (!trusted) throw ExecutionException("Trust the project to run Blood.")
        if (executable == null) throw ExecutionException("Install the Blood toolchain or add blood to PATH.")
        fun command() = GeneralCommandLine(executable.toString()).withWorkingDirectory(Path.of(directory))
        if (!isTest) return command().withParameters("run", entry)

        val filter = if (entry.startsWith('-')) listOf("-k=$entry") else listOf("-k", entry)
        fun test(selector: String) = command().withParameters("test", selector, "--exact").withParameters(filter)
        fun matches(selector: String) = listedNames(listTests(test(selector).withParameters("--list", "--json")))

        // Without an explicit directory, Blood also searches sibling workspace members.
        // Recheck the full name even on rerun, since --exact accepts dotted suffixes.
        val local = matches(".")
        if (local.singleOrNull() == entry) return test(".")
        // A positional target gives the full name precedence over other suffix matches.
        if (local.count { it == entry } == 1 && !entry.startsWith('-') && matches(entry).singleOrNull() == entry) {
            return test(entry)
        }
        throw ExecutionException("Cannot uniquely select Blood test '$entry'. Check the name and run it from the gutter.")
    }
}

private fun listedNames(listing: String): List<String> {
    val result = try {
        JsonParser.parseString(listing)
    } catch (_: JsonParseException) {
        return emptyList()
    }
    if (!result.isJsonObject || result.asJsonObject["ok"] != JsonPrimitive(true)) return emptyList()
    // A skipped test appears in exclusions. Let the Run console show Blood's reason.
    val names = mutableListOf<String>()
    for (key in listOf("choices", "exclusions")) {
        val rows = result.asJsonObject[key] ?: continue
        if (!rows.isJsonArray) return emptyList()
        for (row in rows.asJsonArray) {
            if (!row.isJsonObject) return emptyList()
            val name = row.asJsonObject["name"]
            if (name?.isJsonPrimitive != true || !name.asJsonPrimitive.isString) return emptyList()
            names.add(name.asString)
        }
    }
    return names
}

class BloodRunConfiguration(project: Project, factory: ConfigurationFactory) :
    LocatableConfigurationBase<BloodRunOptions>(project, factory, "") {
    override fun getOptions() = super.getOptions() as BloodRunOptions

    internal var target: BloodRunTarget
        get() = BloodRunTarget(options.directory.orEmpty(), options.entry.orEmpty(), options.isTest)
        set(value) {
            options.directory = value.directory
            options.entry = value.entry
            options.isTest = value.isTest
        }

    override fun suggestedName() = if (target.isTest) "Test ${target.entry}" else target.entry.substringAfterLast('/')
    override fun getConfigurationEditor(): SettingsEditor<BloodRunConfiguration> = BloodRunEditor(target.isTest)

    override fun checkConfiguration() {
        val (directory, entry, isTest) = target
        if (directory.isBlank()) throw RuntimeConfigurationError("Specify the working directory.")
        if (isTest) {
            if (entry.isEmpty()) throw RuntimeConfigurationError("Specify a Blood test name.")
        } else if (entry.isBlank() || entry.startsWith('-')) {
            throw RuntimeConfigurationError("Specify a Blood entry or script.")
        }
    }

    private fun listTests(command: GeneralCommandLine): String {
        val progress = ProgressManager.getInstance()
        return progress.runProcessWithProgressSynchronously(ThrowableComputable<String, ExecutionException> {
            val handler = CapturingProcessHandler(command)
            val output = handler.runProcessWithProgressIndicator(progress.progressIndicator)
            ProgressManager.checkCanceled()
            if (output.exitCode != 0) {
                throw ExecutionException(output.stderr.trim().ifEmpty {
                    "Cannot find Blood test '${target.entry}'. Check the name and run it from the gutter."
                })
            }
            output.stdout
        }, "Selecting Blood Test", true, project)
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment) = object : CommandLineState(environment) {
        override fun startProcess(): ProcessHandler {
            val command = target.commandLine(TrustedProjects.isProjectTrusted(project), findBlood(), ::listTests)
            return ProcessHandlerFactory.getInstance().createColoredProcessHandler(command).also {
                ProcessTerminatedListener.attach(it)
            }
        }
    }
}

private class BloodRunEditor(private val isTest: Boolean) : SettingsEditor<BloodRunConfiguration>() {
    private val directory = JBTextField()
    private val entry = JBTextField()

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addLabeledComponent("Working directory", directory)
        .addLabeledComponent(if (isTest) "Qualified test name" else "Entry or script", entry)
        .panel

    override fun resetEditorFrom(configuration: BloodRunConfiguration) {
        directory.text = configuration.target.directory
        entry.text = configuration.target.entry
    }

    override fun applyEditorTo(configuration: BloodRunConfiguration) {
        configuration.target = BloodRunTarget(directory.text, entry.text, isTest)
    }
}
