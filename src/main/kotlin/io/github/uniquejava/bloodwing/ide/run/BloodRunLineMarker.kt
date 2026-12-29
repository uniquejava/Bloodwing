package io.github.uniquejava.bloodwing.ide.run

import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration
import io.github.uniquejava.bloodwing.lang.syntax.BloodTokenTypes
import io.github.uniquejava.bloodwing.project.bloodSources

class BloodRunLineMarker : RunLineMarkerContributor(), DumbAware {
    override fun getInfo(element: PsiElement): Info? {
        if (element.node.elementType != BloodTokenTypes.FUNCTION_DECLARATION || !element.textMatches("main")) return null
        if (element.containingFile.runTargets().none { it.offset == element.textOffset }) return null
        return withExecutorActions(AllIcons.RunConfigurations.TestState.Run)
    }
}

internal data class BloodRunTarget(val directory: String, val entry: String, val offset: Int)

internal fun PsiFile.runTargets(): List<BloodRunTarget> {
    val source = virtualFile ?: return emptyList()
    val parent = source.parent ?: return emptyList()
    val document = viewProvider.document ?: return emptyList()
    val analysis = BloodAnalysis.current(document, source.url)
    val mains = analysis.namespaces.values.asSequence().flatten().filter {
        it.kind == BloodDeclaration.Kind.FUNCTION && it.name == "main" && !it.isPrivate &&
            it.parameters.isEmpty() && it in analysis.functionBodies.values && !analysis.isExported(it)
    }.toList()
    if (mains.isEmpty()) return emptyList()

    // Passing a path runs an isolated script in its leading namespace. Package entries
    // need their qualified name and package directory to see declarations in other files.
    val directory = source.bloodSources()?.packageDir
    return mains.mapNotNull { declaration ->
        val nameIndex = analysis.wordAt(declaration.offset) + 1
        val offset = analysis.offsetOf(nameIndex)
        val namespace = declaration.namespace
        if (directory == null) {
            if (namespace != analysis.sections[0].orEmpty()) return@mapNotNull null
            BloodRunTarget(parent.path, source.path, offset)
        } else {
            val entry = if (namespace.isEmpty()) "main" else "$namespace.main"
            BloodRunTarget(directory.path, entry, offset)
        }
    }
}

// @export gives the function a C symbol, which excludes it from Blood program entries.
private fun BloodAnalysis.isExported(function: BloodDeclaration): Boolean {
    var i = wordAt(function.offset) - 1
    if (word(i) == "pub") i--
    while (i >= 0) {
        if (word(i) == ")") i = enclosingDelimiter(i) - 1
        if (!word(i).startsWith('@')) break
        if (word(i) == "@export") return true
        i--
    }
    return false
}
