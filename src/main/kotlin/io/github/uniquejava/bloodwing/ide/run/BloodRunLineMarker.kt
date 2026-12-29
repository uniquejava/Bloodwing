package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.mainFunctions
import io.github.uniquejava.bloodwing.lang.analysis.mainNames
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes
import io.github.uniquejava.bloodwing.project.bloodSources

class BloodRunLineMarker : RunLineMarkerContributor(), DumbAware {
    override fun getInfo(element: PsiElement): Info? {
        if (element.node.elementType != BloodTokenTypes.FUNCTION_DECLARATION || element.text !in mainNames) return null
        if (element.textOffset !in element.containingFile.runTargets()) return null
        return withExecutorActions(AllIcons.RunConfigurations.TestState.Run)
    }
}

/** Each gutter action and Current File resolve the same target for a given main name. */
internal fun PsiFile.runTargets(): Map<Int, BloodRunTarget> {
    val source = virtualFile ?: return emptyMap()
    val parent = source.parent ?: return emptyMap()
    val document = viewProvider.document ?: return emptyMap()
    val analysis = BloodAnalysis.current(document, source.url)
    val mains = analysis.mainFunctions()
    if (mains.isEmpty()) return emptyMap()

    // Passing a path runs an isolated script in its leading namespace. Package entries
    // need their qualified name and package directory to see declarations in other files.
    val directory = source.bloodSources()?.packageDir
    return buildMap {
        for ((offset, namespace) in mains) {
            if (directory != null) {
                val entry = if (namespace.isEmpty()) "main" else "$namespace.main"
                put(offset, BloodRunTarget(directory.path, entry))
            } else if (namespace == analysis.sections[0].orEmpty()) {
                put(offset, BloodRunTarget(parent.path, source.path))
            }
        }
    }
}
