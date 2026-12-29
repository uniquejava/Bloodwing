package dev.mhartington.blood

/** Null args denotes a value, empty args a call with no explicit parameters. */
internal data class BloodSymbol(
    val name: String,
    val type: String = "",
    val args: String? = null,
    val hasDefault: Boolean = false,
    val isPrivate: Boolean = false,
)

/** File facts retain source identity even when a namespace is reopened later. */
internal data class BloodDeclaration(
    val source: String,
    val offset: Int,
    val namespace: String,
    val kind: Kind,
    val name: String,
    val isPrivate: Boolean,
    val owner: String? = null,
    val type: String = "",
    val parameters: List<BloodSymbol> = emptyList(),
    val fields: List<BloodSymbol> = emptyList(),
) {
    enum class Kind { STRUCT, ENUM, TYPE, SERVICE, BUNDLE, FUNCTION, ASSOCIATED, OPERATION, IMPLEMENTATION }

    fun call(skipReceiver: Boolean = false): BloodSymbol {
        val args = if (skipReceiver) parameters.drop(1) else parameters
        return BloodSymbol(name, type, args.joinToString { "${it.name}: ${it.type}" })
    }
}

/** Resolve only unique declarations in one namespace, independently of source order. */
internal class BloodNamespace(declarations: List<BloodDeclaration>) {
    private val top = declarations.filter { it.owner == null }.groupBy { it.name }
    private val unique = top.values.mapNotNull { it.singleOrNull() }
    val types = unique.filter { it.kind in typeKinds }.associate { it.name to BloodSymbol(it.name, it.kind.name.lowercase()) }
    val globals = unique.filter { it.kind == BloodDeclaration.Kind.FUNCTION }.associate { it.name to it.call() }
    val effects = unique.filter { it.kind == BloodDeclaration.Kind.SERVICE || it.kind == BloodDeclaration.Kind.BUNDLE }
        .map { BloodSymbol(it.name, it.kind.name.lowercase()) }
    val fields = unique.filter { it.kind == BloodDeclaration.Kind.STRUCT }
        .associate { it.name to it.fields.groupBy { field -> field.name }.values.mapNotNull { group -> group.singleOrNull() } }

    private val members = declarations.filter {
        it.kind == BloodDeclaration.Kind.ASSOCIATED || it.kind == BloodDeclaration.Kind.OPERATION
    }.groupBy { it.owner }.mapValues { (owner, functions) ->
        val service = top[owner]?.singleOrNull()?.kind == BloodDeclaration.Kind.SERVICE
        functions.filter { (it.kind == BloodDeclaration.Kind.OPERATION) == service }
            .groupBy { it.name }.values.mapNotNull { it.singleOrNull() }
    }

    fun ambiguous(name: String) = (top[name]?.size ?: 0) > 1

    fun staticMembers(owner: String): List<BloodSymbol> {
        if (ambiguous(owner)) return emptyList()
        val builtins = if (owner in top) emptyList() else BloodMembers.constructors[owner].orEmpty()
        return builtins + members[owner].orEmpty().map { it.call() }
    }

    fun instanceMembers(type: String): List<BloodSymbol> {
        val path = type.substringBefore('<')
        if ('.' in path) {
            if (!path.startsWith("std.")) return emptyList()
            return BloodMembers.instanceMethods(path.removePrefix("std."), type)
        }
        if (ambiguous(path)) return emptyList()
        val values = fields[path] ?: BloodMembers.instanceMethods(path, type)
        val methods = members[path].orEmpty().filter {
            it.kind == BloodDeclaration.Kind.ASSOCIATED && it.parameters.firstOrNull()?.type?.substringBefore('<') == path
        }
        return values + methods.map { it.call(skipReceiver = true) }
    }

    companion object {
        private val typeKinds = setOf(BloodDeclaration.Kind.STRUCT, BloodDeclaration.Kind.ENUM, BloodDeclaration.Kind.TYPE)
    }
}
