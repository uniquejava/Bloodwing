package io.github.uniquejava.bloodwing.lang.analysis

import io.github.uniquejava.bloodwing.lang.analysis.OutlineItem.Kind

/** All positions are document offsets. A field or service member has a lexical owner. */
internal data class OutlineItem(
    val namespace: String,
    val kind: Kind,
    val name: String,
    val declarationStart: Int,
    val nameStart: Int = declarationStart,
    val ownerStart: Int? = null,
) {
    enum class Kind { NAMESPACE, CONSTANT, STRUCT, FIELD, ENUM, TYPE, FUNCTION, METHOD, SERVICE, LAYER, TEST }
}

/** Keep source order for caret tracking even when several sections share one tree branch. */
internal class BloodOutline(source: List<OutlineItem>, closingOwners: Map<Int, OutlineItem>) {
    private val sections = source.filter { it.kind == Kind.NAMESPACE }.distinctBy { it.namespace }.associateBy { it.namespace }
    private val positions: List<Pair<Int, OutlineItem>>
    private val children: Map<Int?, List<OutlineItem>>

    init {
        // A method can precede its type. Keep the qualified name if the owner is absent or ambiguous.
        val types = source.filter { it.kind == Kind.STRUCT || it.kind == Kind.ENUM || it.kind == Kind.TYPE }
            .groupBy { it.namespace to it.name }
        val items = source.map { item ->
            if (item.ownerStart != null || (item.kind != Kind.METHOD && item.kind != Kind.CONSTANT)) return@map item
            val owner = item.name.substringBeforeLast('.', "")
            val type = types[item.namespace to owner]?.singleOrNull() ?: return@map item
            item.copy(name = item.name.substringAfterLast('.'), ownerStart = type.declarationStart)
        }
        children = items.filter { it.kind != Kind.NAMESPACE || it == sections[it.namespace] }.groupBy {
            if (it.kind == Kind.NAMESPACE) null else it.ownerStart ?: sections[it.namespace]?.declarationStart
        }
        // At a closing brace select the container again, even if the last member has a body of its own.
        positions = (items.map { it.declarationStart to it } + closingOwners.toList()).sortedBy { it.first }
    }

    fun childrenOf(parent: OutlineItem?) = children[parent?.declarationStart].orEmpty()

    fun at(offset: Int): OutlineItem? {
        val index = positions.binarySearchBy(offset) { it.first }
        val item = positions.getOrNull(if (index < 0) -index - 2 else index)?.second ?: return null
        return if (item.kind == Kind.NAMESPACE) sections[item.namespace] else item
    }
}
