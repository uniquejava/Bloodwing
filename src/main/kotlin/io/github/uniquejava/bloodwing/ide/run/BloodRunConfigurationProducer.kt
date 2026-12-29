package io.github.uniquejava.bloodwing.ide.run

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

    override fun setupConfigurationFromContext(
        configuration: BloodRunConfiguration,
        context: ConfigurationContext,
        sourceElement: Ref<PsiElement>,
    ): Boolean {
        val target = target(context) ?: return false
        configuration.directory = target.directory
        configuration.entry = target.entry
        configuration.setGeneratedName()
        return true
    }

    override fun isConfigurationFromContext(configuration: BloodRunConfiguration, context: ConfigurationContext): Boolean {
        val target = target(context) ?: return false
        return configuration.directory == target.directory && configuration.entry == target.entry
    }

    private fun target(context: ConfigurationContext): BloodRunTarget? {
        val location = context.psiLocation ?: return null
        val file = location.containingFile as? BloodFile ?: return null
        val targets = file.runTargets()
        return targets.singleOrNull() ?: targets.singleOrNull { it.offset == location.textOffset }
    }
}
