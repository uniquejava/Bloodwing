package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.LocatableConfigurationBase
import com.intellij.execution.configurations.LocatableRunConfigurationOptions
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.SimpleConfigurationType
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessHandlerFactory
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.NotNullLazyValue
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.FormBuilder
import io.github.uniquejava.bloodwing.BloodFileType
import io.github.uniquejava.bloodwing.toolchain.findBlood
import java.nio.file.Path

class BloodRunConfigurationType : SimpleConfigurationType(
    "BloodRun", "Blood", "Run a Blood program", NotNullLazyValue.lazy { BloodFileType.INSTANCE.icon },
), DumbAware {
    override fun createTemplateConfiguration(project: Project) = BloodRunConfiguration(project, this)
    override fun getOptionsClass() = BloodRunOptions::class.java
}

class BloodRunOptions : LocatableRunConfigurationOptions() {
    var directory by string()
    var entry by string()
}

internal data class BloodRunTarget(val directory: String, val entry: String) {
    fun commandLine(trusted: Boolean, executable: Path?): GeneralCommandLine {
        if (!trusted) throw ExecutionException("Trust the project to run Blood.")
        if (executable == null) throw ExecutionException("Install the Blood toolchain or add blood to PATH.")
        return GeneralCommandLine(executable.toString(), "run", entry).withWorkingDirectory(Path.of(directory))
    }
}

class BloodRunConfiguration(project: Project, factory: ConfigurationFactory) :
    LocatableConfigurationBase<BloodRunOptions>(project, factory, "") {
    override fun getOptions() = super.getOptions() as BloodRunOptions

    internal var target: BloodRunTarget
        get() = BloodRunTarget(options.directory.orEmpty(), options.entry.orEmpty())
        set(value) {
            options.directory = value.directory
            options.entry = value.entry
        }

    override fun suggestedName() = target.entry.substringAfterLast('/')
    override fun getConfigurationEditor(): SettingsEditor<BloodRunConfiguration> = BloodRunEditor()

    override fun checkConfiguration() {
        val (directory, entry) = target
        if (directory.isBlank()) throw RuntimeConfigurationError("Specify the working directory.")
        if (entry.isBlank() || entry.startsWith('-')) throw RuntimeConfigurationError("Specify a Blood entry or script.")
    }

    override fun getState(executor: Executor, environment: ExecutionEnvironment) = object : CommandLineState(environment) {
        override fun startProcess(): ProcessHandler {
            val command = target.commandLine(TrustedProjects.isProjectTrusted(project), findBlood())
            return ProcessHandlerFactory.getInstance().createColoredProcessHandler(command).also {
                ProcessTerminatedListener.attach(it)
            }
        }
    }
}

private class BloodRunEditor : SettingsEditor<BloodRunConfiguration>() {
    private val directory = JBTextField()
    private val entry = JBTextField()

    override fun createEditor() = FormBuilder.createFormBuilder()
        .addLabeledComponent("Working directory", directory)
        .addLabeledComponent("Entry or script", entry)
        .panel

    override fun resetEditorFrom(configuration: BloodRunConfiguration) {
        directory.text = configuration.target.directory
        entry.text = configuration.target.entry
    }

    override fun applyEditorTo(configuration: BloodRunConfiguration) {
        configuration.target = BloodRunTarget(directory.text, entry.text)
    }
}
