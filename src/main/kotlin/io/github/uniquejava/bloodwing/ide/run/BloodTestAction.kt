package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.project.DumbAwareAction
import io.github.uniquejava.bloodwing.lang.syntax.BloodFile
import io.github.uniquejava.bloodwing.project.bloodSources

internal class RunRelatedTestsAction : BloodTestAction(BloodRunKind.RELATED)
internal class RunAllPackageTestsAction : BloodTestAction(BloodRunKind.PACKAGE)

internal abstract class BloodTestAction(private val kind: BloodRunKind) : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        e.presentation.isEnabledAndVisible = target(e) != null
    }

    private fun target(e: AnActionEvent): BloodRunTarget? {
        val file = e.getData(CommonDataKeys.PSI_FILE) as? BloodFile ?: return null
        val source = file.virtualFile ?: return null
        val directory = source.bloodSources()?.packageDir ?: return null
        return BloodRunTarget(directory.path, if (kind == BloodRunKind.RELATED) source.path else "", kind)
    }

    override fun actionPerformed(e: AnActionEvent) {
        val target = target(e) ?: return
        val manager = RunManager.getInstance(e.project ?: return)
        val type = ConfigurationTypeUtil.findConfigurationType(BloodRunConfigurationType::class.java)
        val settings = manager.getConfigurationSettingsList(type).firstOrNull {
            (it.configuration as BloodRunConfiguration).target == target
        } ?: manager.createConfiguration(target.displayName, type).also {
            (it.configuration as BloodRunConfiguration).target = target
            manager.setUniqueNameIfNeeded(it)
            manager.setTemporaryConfiguration(it)
        }
        ExecutionUtil.doRunConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance(), null, null, e.dataContext)
    }
}
