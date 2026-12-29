package io.github.uniquejava.bloodwing.ide.hints

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.lang.parameterInfo.CreateParameterInfoContext
import com.intellij.lang.parameterInfo.ParameterInfoContext
import com.intellij.lang.parameterInfo.ParameterInfoHandler
import com.intellij.lang.parameterInfo.ParameterInfoUIContext
import com.intellij.lang.parameterInfo.UpdateParameterInfoContext
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import io.github.uniquejava.bloodwing.index.siblingDeclarations
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.argumentIndex
import io.github.uniquejava.bloodwing.lang.analysis.callAt
import io.github.uniquejava.bloodwing.lang.resolve.BloodScope

internal class BloodParameterInfoHandler : ParameterInfoHandler<PsiElement, BloodParameterInfoHandler.Hint>, DumbAware {
    class Hint(@Volatile var symbol: BloodSymbol)

    private fun ParameterInfoContext.analysis() =
        BloodAnalysis.current(editor.document, file.virtualFile?.url ?: file.name)

    private fun ParameterInfoContext.resolve(open: Int): BloodSymbol? {
        val scope = BloodScope(analysis(), file::siblingDeclarations, open, false)
        scope.scanBindings()
        return scope.callable(open)
    }

    override fun findElementForParameterInfo(context: CreateParameterInfoContext): PsiElement? {
        val call = context.analysis().callAt(context.offset) ?: return null
        context.itemsToShow = arrayOf(Hint(context.resolve(call.open) ?: return null))
        return context.file.findElementAt(call.anchor)
    }

    override fun showParameterInfo(element: PsiElement, context: CreateParameterInfoContext) {
        context.showHint(element, element.textOffset, this)
    }

    override fun findElementForUpdatingParameterInfo(context: UpdateParameterInfoContext): PsiElement? {
        val file = context.analysis()
        val call = file.callAt(context.offset) ?: return null
        if (call.anchor != context.parameterListStart) return null
        return context.file.findElementAt(file.offsetOf(call.open))
    }

    override fun processFoundElementForUpdatingParameterInfo(element: PsiElement?, context: UpdateParameterInfoContext) {
        // IDEA checks the owner before calling updateParameterInfo, including after a reparse.
        if (element != null) context.parameterOwner = element
    }

    override fun updateParameterInfo(element: PsiElement, context: UpdateParameterInfoContext) {
        val file = context.analysis()
        val open = file.wordAt(element.textOffset)
        val hint = context.objectsToView.single() as Hint
        hint.symbol = context.resolve(open) ?: return context.removeHint()
        context.setCurrentParameter(file.argumentIndex(open, context.offset))
    }

    override fun updateUI(hint: Hint, context: ParameterInfoUIContext) {
        val symbol = hint.symbol
        val full = CodeInsightSettings.getInstance().SHOW_FULL_SIGNATURES_IN_PARAMETER_INFO
        var start = -1
        var end = -1
        val text = buildString {
            if (full) {
                symbol.owner?.let { append(it).append('.') }
                append(symbol.name).append('(')
            }
            symbol.args.orEmpty().forEachIndexed { i, argument ->
                if (i > 0) append(", ")
                if (i == context.currentParameterIndex) {
                    start = length
                    end = start + argument.length
                }
                append(argument)
            }
            if (full) {
                append(")")
                if (symbol.type.isNotEmpty() && !symbol.type.startsWith("fails ")) append(" ->")
                if (symbol.type.isNotEmpty()) append(" ${symbol.type}")
                if (symbol.effects.isNotEmpty()) append(" ${symbol.effects}")
            }
        }.ifEmpty { "()" }
        context.setupUIComponentPresentation(text, start, end, false, false, false, context.defaultParameterColor)
    }
}
