package io.github.uniquejava.bloodwing.ide.structure

import com.intellij.icons.AllIcons
import com.intellij.ide.structureView.StructureViewModelBase
import com.intellij.ide.structureView.StructureViewTreeElement
import com.intellij.ide.structureView.TreeBasedStructureViewBuilder
import com.intellij.lang.PsiStructureViewFactory
import com.intellij.navigation.ItemPresentation
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiFile
import io.github.uniquejava.bloodwing.lang.analysis.BloodAnalysis
import io.github.uniquejava.bloodwing.lang.analysis.BloodOutline
import io.github.uniquejava.bloodwing.lang.analysis.OutlineItem
import io.github.uniquejava.bloodwing.lang.analysis.OutlineItem.Kind

class BloodStructureViewFactory : PsiStructureViewFactory, DumbAware {
    override fun getStructureViewBuilder(psiFile: PsiFile) = object : TreeBasedStructureViewBuilder() {
        override fun isRootNodeShown() = false
        override fun createStructureViewModel(editor: Editor?) = BloodStructureModel(psiFile, editor)
    }
}

private class BloodStructureModel(private val file: PsiFile, editor: Editor?) :
    StructureViewModelBase(file, editor, Node(file)) {
    override fun getCurrentEditorElement(): Any? {
        val offset = editor?.caretModel?.offset ?: return null
        return file.outline()?.at(offset)
    }
}

private fun PsiFile.outline(): BloodOutline? {
    if (!isValid) return null
    val document = viewProvider.document ?: return null
    return BloodAnalysis.current(document, virtualFile?.url ?: name).outline
}

private class Node(
    private val file: PsiFile,
    private val item: OutlineItem? = null,
    private val members: Array<Node>? = null,
) : StructureViewTreeElement, ItemPresentation {
    override fun getValue() = item ?: file
    override fun getPresentation() = this
    override fun getPresentableText() = item?.name ?: file.name
    override fun getIcon(unused: Boolean) = when (item?.kind) {
        null -> file.fileType.icon
        Kind.NAMESPACE -> AllIcons.Nodes.Package
        Kind.CONSTANT -> AllIcons.Nodes.Constant
        Kind.ENUM -> AllIcons.Nodes.Enum
        Kind.TYPE -> AllIcons.Nodes.Type
        Kind.STRUCT -> AllIcons.Nodes.Class
        Kind.SERVICE -> AllIcons.Nodes.Interface
        Kind.LAYER -> AllIcons.Nodes.Class
        Kind.FIELD -> AllIcons.Nodes.Field
        Kind.FUNCTION -> AllIcons.Nodes.Function
        Kind.METHOD -> AllIcons.Nodes.Method
        Kind.TEST -> AllIcons.Nodes.Test
    }

    // The platform can skip a tree refresh for whitespace edits. Its range marker follows the name.
    private val target = file.virtualFile?.let { OpenFileDescriptor(file.project, it, item?.nameStart ?: 0) }
    override fun canNavigate() = file.isValid && target?.canNavigate() == true && target.rangeMarker?.isValid != false
    override fun canNavigateToSource() = canNavigate()
    override fun navigate(requestFocus: Boolean) {
        if (canNavigate()) target?.navigate(requestFocus)
    }

    override fun getChildren(): Array<Node> {
        if (members != null) return members
        val outline = file.outline() ?: return emptyArray()
        fun nodes(parent: OutlineItem?): Array<Node> = outline.childrenOf(parent).map {
            Node(file, it, nodes(it))
        }.toTypedArray()
        return nodes(null)
    }
}
