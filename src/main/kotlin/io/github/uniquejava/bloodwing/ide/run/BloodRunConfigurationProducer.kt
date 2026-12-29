package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import io.github.uniquejava.bloodwing.lang.syntax.BloodFile

class BloodRunConfigurationProducer : LazyRunConfigurationProducer<BloodRunConfiguration>(), DumbAware {
    override fun getConfigurationFactory() =
        ConfigurationTypeUtil.findConfigurationType(BloodRunConfigurationType::class.java)

    // Current File requests a fresh configuration on each run. Copy matching settings
    // so the IDE can tag the per-file run without changing the user's saved configuration.
    override fun cloneTemplateConfiguration(context: ConfigurationContext): RunnerAndConfigurationSettings {
        if (context.psiLocation is BloodFile) {
            val saved = findExistingConfiguration(context)
            if (saved != null) return context.runManager.createConfiguration(saved.configuration.clone(), configurationFactory)
        }
        return super.cloneTemplateConfiguration(context)
    }

    override fun setupConfigurationFromContext(
        configuration: BloodRunConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean {
        val target = target(context) ?: return false
        if (configuration.target != target || configuration.name.isBlank()) {
            configuration.target = target
            configuration.setGeneratedName()
        }
        return true
    }

    override fun isConfigurationFromContext(configuration: BloodRunConfiguration, context: ConfigurationContext) =
        configuration.target == target(context)

    private fun target(context: ConfigurationContext): BloodRunTarget? {
        val location = context.psiLocation ?: return null
        val file = location.containingFile as? BloodFile ?: return null
        if (location !is BloodFile) file.testTarget(location.textOffset)?.let { return it }
        val mains = file.mainTargets()
        return mains.values.singleOrNull() ?: mains[location.textOffset]
    }
}
