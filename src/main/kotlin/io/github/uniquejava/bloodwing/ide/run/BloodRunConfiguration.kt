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
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.SimpleConfigurationType
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ProgramRunner
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.runReadAction
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.openapi.util.ThrowableComputable
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import io.github.uniquejava.bloodwing.BloodFileType
import io.github.uniquejava.bloodwing.project.owningWorkspace
import io.github.uniquejava.bloodwing.project.packageSources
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
    SINGLE_TEST("Qualified test name"),
    RELATED("Source file"),
    PACKAGE(null),
}

internal data class BloodRunTarget(
    val directory: String,
    val entry: String,
    val kind: BloodRunKind = BloodRunKind.PROGRAM,
    val failures: List<BloodTestId> = emptyList(),
) {
    val displayName: String
        get() = when (kind) {
            BloodRunKind.PROGRAM -> entry.substringAfterLast('/')
            BloodRunKind.SINGLE_TEST -> "Test $entry"
            BloodRunKind.PACKAGE -> "All tests in ${directory.substringAfterLast('/')}"
            BloodRunKind.RELATED -> "Tests related to ${entry.substringAfterLast('/')}"
        }

    fun validationError(): String? = when {
        directory.isBlank() -> "Specify the working directory."
        kind == BloodRunKind.PROGRAM && (entry.isBlank() || entry.startsWith('-')) -> "Specify a Blood entry or script."
        kind == BloodRunKind.SINGLE_TEST && entry.isEmpty() -> "Specify a Blood test name."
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
            BloodRunKind.PACKAGE -> if (failures.isEmpty()) return packageTests(::command, listTests)
            BloodRunKind.RELATED -> if (failures.isEmpty()) return command().withParameters("test", entry)
            BloodRunKind.SINGLE_TEST -> Unit
        }

        val names = if (failures.isEmpty()) listOf(entry) else failures.map { it.name }.distinct()
        fun test(selectors: List<String>) = command().withParameters("test").withParameters(selectors)
            .withParameters("--exact").withParameters(names.flatMap(::testFilter))
        fun matches(selectors: List<String>) =
            listedTests(listTests(test(selectors).withParameters("--list", "--json")), includeSkipped = true)

        val directorySelector = listOf(".")
        val selected = matches(directorySelector)
        if (failures.isNotEmpty()) {
            fun exact(tests: List<BloodTestId>) = tests.size == failures.size && tests.toSet() == failures.toSet()
            if (exact(selected)) return test(directorySelector)
            // A nested workspace member can have the very same qualified name.
            val files = runReadAction {
                val base = LocalFileSystem.getInstance().findFileByPath(directory)
                val root = base?.owningWorkspace() ?: base
                failures.mapNotNull { it.path?.let { path -> root?.findFileByRelativePath(path)?.path } }.distinct()
            }
            if (files.isNotEmpty() && exact(matches(files))) return test(files)
            if (names.none { it.startsWith('-') } && exact(matches(names))) return test(names)
            throw ExecutionException("Cannot uniquely select the failed Blood tests in $directory.")
        }

        // Without an explicit directory, Blood also searches sibling workspace members.
        // Recheck the full name even on rerun, since --exact accepts dotted suffixes.
        val local = selected.map { it.name }
        if (local.singleOrNull() == entry) return test(directorySelector)
        // A positional target gives the full name precedence over other suffix matches.
        if (local.count { it == entry } == 1 && !entry.startsWith('-') && matches(names).singleOrNull()?.name == entry) {
            return test(names)
        }
        throw ExecutionException("Cannot uniquely select Blood test '$entry'. Check the name and run it from the gutter.")
    }

    private fun packageTests(
        command: () -> GeneralCommandLine,
        listTests: (GeneralCommandLine) -> String,
    ): GeneralCommandLine {
        val (sources, workspace) = runReadAction {
            val dir = LocalFileSystem.getInstance().findFileByPath(directory)
            val sources = dir?.findChild("package.blood")?.packageSources()
                ?: throw ExecutionException("Cannot find a Blood package in $directory.")
            sources to sources.packageDir.owningWorkspace()
        }
        fun all() = command().withParameters("test", ".")
        if (workspace == null) return all()

        // A directory selector also picks nested members and can reach callers in other packages.
        // Blood reports workspace-relative paths, including for a member below the workspace root.
        fun choices(cmd: GeneralCommandLine) = listedTests(listTests(cmd.withParameters("--list", "--json")))
        val candidates = choices(all())
        val local = runReadAction {
            candidates.filter { test ->
                val file = test.path?.let { workspace.findFileByRelativePath(it) }
                    ?: throw ExecutionException("Cannot locate the source of Blood test '${test.name}'.")
                file in sources
            }
        }
        if (local.size == candidates.size) return all()
        if (local.isEmpty()) throw ExecutionException("No matching tests in $directory.")

        // Limit both the source files and names. Even --exact accepts dotted suffixes.
        fun narrowed(): GeneralCommandLine {
            val files = local.map { "${workspace.path}/${it.path}" }.distinct()
            val cmd = command().withParameters("test").withParameters(files).withParameters("--exact")
            return cmd.withParameters(local.flatMap { testFilter(it.name) })
        }
        if (choices(narrowed()).toSet() != local.toSet()) {
            throw ExecutionException("Cannot isolate Blood tests in $directory.")
        }
        return narrowed()
    }
}

private fun testFilter(name: String) = if (name.startsWith('-')) listOf("-k=$name") else listOf("-k", name)

internal data class BloodTestId(val name: String, val path: String?)

private fun listedTests(listing: String, includeSkipped: Boolean = false): List<BloodTestId> {
    fun invalid(): Nothing = throw ExecutionException("Cannot read the Blood test selection.")
    val result = try {
        JsonParser.parseString(listing)
    } catch (_: JsonParseException) {
        invalid()
    }
    if (!result.isJsonObject || result.asJsonObject["ok"] != JsonPrimitive(true)) invalid()
    // A skipped test appears in exclusions. Let the Run console show Blood's reason.
    val tests = mutableListOf<BloodTestId>()
    val keys = if (includeSkipped) listOf("choices", "exclusions") else listOf("choices")
    for (key in keys) {
        val rows = result.asJsonObject[key]
        if (key == "exclusions" && rows == null) continue
        if (rows?.isJsonArray != true) invalid()
        for (row in rows.asJsonArray) {
            if (!row.isJsonObject) invalid()
            val name = row.asJsonObject["name"]
            if (name?.isJsonPrimitive != true || !name.asJsonPrimitive.isString) invalid()
            val path = row.asJsonObject["path"]
            if (path != null && (!path.isJsonPrimitive || !path.asJsonPrimitive.isString)) invalid()
            tests.add(BloodTestId(name.asString, path?.asString))
        }
    }
    return tests
}

class BloodRunConfiguration(project: Project, factory: ConfigurationFactory) :
    LocatableConfigurationBase<BloodRunOptions>(project, factory, "") {
    override fun getOptions() = super.getOptions() as BloodRunOptions

    internal var target: BloodRunTarget
        get() = BloodRunTarget(
            options.directory.orEmpty(), options.entry.orEmpty(),
            if (options.isTest) BloodRunKind.SINGLE_TEST else options.kind,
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
                val reason = try {
                    JsonParser.parseString(output.stdout).takeIf { it.isJsonObject }?.asJsonObject?.refusalText()
                } catch (_: JsonParseException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
                val details = listOf(
                    "Blood test selection failed (exit code ${output.exitCode})",
                    reason?.takeIf { it.isNotBlank() } ?: output.stdout.trim(),
                    output.stderr.trim(),
                )
                throw ExecutionException(details.filter { it.isNotEmpty() }.joinToString("\n"))
            }
            output.stdout
        }, "Selecting Blood Tests", true, project)
    }

    internal fun start(selection: BloodRunTarget): ProcessHandler {
        val command = selection.commandLine(TrustedProjects.isProjectTrusted(project), findBlood(), ::listTests)
        val factory = ProcessHandlerFactory.getInstance()
        val process = if (selection.kind == BloodRunKind.PROGRAM) factory.createColoredProcessHandler(command)
        else factory.createProcessHandler(command.withParameters("--json"))
        ProcessTerminatedListener.attach(process)
        return process
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
        val selection = target
        if (selection.kind != BloodRunKind.PROGRAM) return BloodTestState(this, selection)
        return object : CommandLineState(environment) {
            override fun startProcess() = start(selection)
        }
    }
}

internal class BloodTestState(
    private val configuration: BloodRunConfiguration,
    val selection: BloodRunTarget,
) : RunProfileState {
    override fun execute(executor: Executor, runner: ProgramRunner<*>) =
        configuration.testResult(executor, configuration.start(selection), selection)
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
