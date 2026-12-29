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
import java.io.File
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
    var kind by enum(BloodRunKind.PROGRAM)
}

enum class BloodRunKind(val entryLabel: String?) {
    PROGRAM("Entry or script"),
    TEST("Qualified test name"),
    RELATED("Source file"),
    PACKAGE(null),
}

internal data class BloodRunTarget(val directory: String, val entry: String, val kind: BloodRunKind = BloodRunKind.PROGRAM) {
    val displayName: String
        get() = when (kind) {
            BloodRunKind.PROGRAM -> entry.substringAfterLast('/')
            BloodRunKind.TEST -> "Test $entry"
            BloodRunKind.PACKAGE -> "All tests in ${directory.substringAfterLast('/')}"
            BloodRunKind.RELATED -> "Tests related to ${entry.substringAfterLast('/')}"
        }

    fun validationError(): String? = when {
        directory.isBlank() -> "Specify the working directory."
        kind == BloodRunKind.PROGRAM && (entry.isBlank() || entry.startsWith('-')) -> "Specify a Blood entry or script."
        kind == BloodRunKind.TEST && entry.isEmpty() -> "Specify a Blood test name."
        kind == BloodRunKind.RELATED && !File(entry).run { isAbsolute && isFile && extension == "blood" } ->
            "Specify the absolute path to a Blood source file."
        else -> null
    }

    fun commandLine(
        trusted: Boolean,
        executable: Path?,
        listTests: (GeneralCommandLine) -> String,
    ): GeneralCommandLine {
        if (!trusted) throw ExecutionException("Trust the project to run Blood.")
        if (executable == null) throw ExecutionException("Install the Blood toolchain or add blood to PATH.")
        validationError()?.let { throw ExecutionException(it) }
        fun command() = GeneralCommandLine(executable.toString()).withWorkingDirectory(Path.of(directory))
        when (kind) {
            BloodRunKind.PROGRAM -> return command().withParameters("run", entry)
            BloodRunKind.PACKAGE -> return command().withParameters("test", ".")
            BloodRunKind.RELATED -> return command().withParameters("test", entry)
            BloodRunKind.TEST -> Unit
        }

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
        get() = BloodRunTarget(
            options.directory.orEmpty(), options.entry.orEmpty(),
            if (options.isTest) BloodRunKind.TEST else options.kind,
        )
        set(value) {
            options.directory = value.directory
            options.entry = value.entry
            options.isTest = false // Older single-test configurations used this flag.
            options.kind = value.kind
        }

    override fun suggestedName() = target.displayName
    override fun getConfigurationEditor(): SettingsEditor<BloodRunConfiguration> = BloodRunEditor(target.kind)

    override fun checkConfiguration() {
        target.validationError()?.let { throw RuntimeConfigurationError(it) }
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

private class BloodRunEditor(private val kind: BloodRunKind) : SettingsEditor<BloodRunConfiguration>() {
    private val directory = JBTextField()
    private val entry = JBTextField()

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addLabeledComponent("Working directory", directory)
        .apply { kind.entryLabel?.let { addLabeledComponent(it, entry) } }
        .panel

    override fun resetEditorFrom(configuration: BloodRunConfiguration) {
        directory.text = configuration.target.directory
        entry.text = configuration.target.entry
    }

    override fun applyEditorTo(configuration: BloodRunConfiguration) {
        configuration.target = BloodRunTarget(directory.text, entry.text, kind)
    }
}
