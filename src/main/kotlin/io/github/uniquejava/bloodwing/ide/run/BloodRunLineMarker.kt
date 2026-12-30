package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.RunContextAction
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.lineMarker.ExecutorAction
import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.execution.runners.ExecutionUtil
import com.intellij.icons.AllIcons
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.entryName
import io.github.uniquejava.bloodwing.lang.analysis.mainDeclarations
import io.github.uniquejava.bloodwing.lang.analysis.mainNames
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes
import io.github.uniquejava.bloodwing.project.bloodSources

class BloodRunLineMarker : RunLineMarkerContributor(), DumbAware {
    override fun getInfo(element: PsiElement): Info? {
        when (element.node.elementType) {
            BloodTokenTypes.FUNCTION_DECLARATION -> {
                if (element.text !in mainNames || element.textOffset !in element.containingFile.mainTargets()) return null
            }
            BloodTokenTypes.KEYWORD -> {
                if (!element.textMatches("test") || element.containingFile.testTarget(element.textOffset) == null) return null
            }
            else -> return null
        }
        val actions = ExecutorAction.getActions(1)
        for ((index, action) in actions.withIndex()) {
            if (action is ExecutorAction && action.executor.id == DefaultRunExecutor.EXECUTOR_ID) {
                actions[index] = BloodGutterRunAction()
            }
        }
        return Info(AllIcons.RunConfigurations.TestState.Run, actions, RUN_TEST_TOOLTIP_PROVIDER)
    }
}

private class BloodGutterRunAction : RunContextAction(DefaultRunExecutor.getRunExecutorInstance()) {
    override fun perform(settings: RunnerAndConfigurationSettings, context: ConfigurationContext) {
        if (!service<BloodRunSettings>().state.keepToolbarSelection) {
            super.perform(settings, context)
            return
        }

        val manager = context.runManager
        // A new temporary entry can evict the selected one when IDEA's recent list is full.
        if (!manager.hasSettings(settings) && manager.selectedConfiguration?.isTemporary != true) {
            // setTemporaryConfiguration also selects the new target, taking the toolbar out of Current File.
            settings.isTemporary = true
            manager.setUniqueNameIfNeeded(settings)
            manager.addConfiguration(settings)
        }
        ExecutionUtil.doRunConfiguration(settings, executor, null, null, context.defaultDataContext)
    }
}

// Resolve one keyword directly. Building a map of every test for each marker is quadratic.
internal fun PsiFile.testTarget(offset: Int): BloodRunTarget? {
    val source = virtualFile ?: return null
    val document = viewProvider.document ?: return null
    val test = BloodAnalysis.current(document, source.url).tests[offset] ?: return null
    if (findElementAt(offset)?.textMatches("test") != true) return null
    val directory = source.bloodSources()?.packageDir ?: return null
    return BloodRunTarget(directory.path, test.qualifiedName, BloodRunKind.SINGLE_TEST)
}

internal fun PsiFile.mainTargets(): Map<Int, BloodRunTarget> {
    val source = virtualFile ?: return emptyMap()
    val parent = source.parent ?: return emptyMap()
    val document = viewProvider.document ?: return emptyMap()
    val analysis = BloodAnalysis.current(document, source.url)
    val mains = analysis.mainDeclarations()
    if (mains.isEmpty()) return emptyMap()

    // Passing a path runs an isolated script in its leading namespace. Package entries
    // need their qualified name and package directory to see declarations in other files.
    val directory = source.bloodSources()?.packageDir
    return buildMap {
        for (main in mains) {
            val offset = analysis.offsetOf(analysis.wordAt(main.offset) + 1)
            if (directory != null) {
                put(offset, BloodRunTarget(directory.path, main.entryName))
            } else if (main.namespace == analysis.sections[0].orEmpty()) {
                put(offset, BloodRunTarget(parent.path, source.path))
            }
        }
    }
}
