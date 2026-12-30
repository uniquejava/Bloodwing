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
        val items = file.outline()
        val item = items.lastOrNull { it.start <= offset } ?: return null
        if (item.kind != Kind.NAMESPACE) return item
        return items.first { it.kind == Kind.NAMESPACE && it.namespace == item.namespace }
    }
}

private fun PsiFile.outline(): List<OutlineItem> {
    if (!isValid) return emptyList()
    val document = viewProvider.document ?: return emptyList()
    return BloodAnalysis.current(document, virtualFile?.url ?: name).outline
}

private class Node(
    private val file: PsiFile,
    private val item: OutlineItem? = null,
    private val label: String = item?.name ?: file.name,
) : StructureViewTreeElement, ItemPresentation {
    private val members = mutableListOf<Node>()

    override fun getValue() = item ?: file
    override fun getPresentation() = this
    override fun getPresentableText() = label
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
    private val target = file.virtualFile?.let { OpenFileDescriptor(file.project, it, item?.offset ?: 0) }
    override fun canNavigate() = file.isValid && target?.canNavigate() == true && target.rangeMarker?.isValid != false
    override fun canNavigateToSource() = canNavigate()
    override fun navigate(requestFocus: Boolean) {
        if (canNavigate()) target?.navigate(requestFocus)
    }

    override fun getChildren(): Array<Node> {
        if (item != null) return members.toTypedArray()
        val roots = mutableListOf<Node>()
        for ((_, entries) in file.outline().groupBy { it.namespace }) {
            val section = entries.firstOrNull { it.kind == Kind.NAMESPACE }
            val top = if (section == null) roots else Node(file, section).also { roots.add(it) }.members
            val types = entries.filter { it.kind in listOf(Kind.STRUCT, Kind.ENUM, Kind.TYPE) }.associateBy { it.name }
            val nodes = entries.filter { it.kind in listOf(Kind.STRUCT, Kind.ENUM, Kind.TYPE, Kind.SERVICE, Kind.LAYER) }
                .associate { it.start to Node(file, it) }
            for (entry in entries) {
                if (entry.kind == Kind.NAMESPACE) continue
                val owner = entry.parent ?: when (entry.kind) {
                    Kind.METHOD, Kind.CONSTANT -> types[entry.name.substringBeforeLast('.', "")]?.start
                    else -> null
                }
                val parent = nodes[owner]
                val name = if (parent != null) entry.name.substringAfterLast('.') else entry.name
                (parent?.members ?: top).add(nodes[entry.start] ?: Node(file, entry, name))
            }
        }
        return roots.toTypedArray()
    }
}
