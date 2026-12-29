package dev.mhartington.blood

import com.intellij.codeInsight.hints.declarative.HintFormat
import com.intellij.codeInsight.hints.declarative.InlayHintsProvider
import com.intellij.codeInsight.hints.declarative.InlayTreeSink
import com.intellij.codeInsight.hints.declarative.InlineInlayPosition
import com.intellij.codeInsight.hints.declarative.OwnBypassCollector
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiFile

class BloodTypeHintsProvider : InlayHintsProvider, DumbAware {
    override fun createCollector(file: PsiFile, editor: Editor) = object : OwnBypassCollector {
        override fun collectHintsForFile(file: PsiFile, sink: InlayTreeSink) {
            val document = editor.document
            if ("let" !in document.immutableCharSequence) return
            val analysis = BloodAnalysis.current(document, file.virtualFile?.url ?: file.name)
            BloodScope(analysis, file, analysis.words.size, startsLine = false).scanBindings { offset, type ->
                sink.addPresentation(InlineInlayPosition(offset, relatedToPrevious = true), hintFormat = HintFormat.default) {
                    text(": $type")
                }
            }
        }
    }
}
