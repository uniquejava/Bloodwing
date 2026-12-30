package io.github.uniquejava.bloodwing.lang.resolve

import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration.Kind
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.BloodVariant
import io.github.uniquejava.bloodwing.lang.std.BloodMembers

/** Resolve only unique declarations in one namespace, independently of source order. */
internal class BloodNamespace(declarations: List<BloodDeclaration>) {
    private val top = declarations.filter { it.owner == null }.groupBy { it.name }
    private val unique = top.values.mapNotNull { it.singleOrNull() }
    val types = unique.filter { it.kind in typeKinds }.associateBy { it.name }
    val globals = unique.filter { it.kind == Kind.FUNCTION }.associate { it.name to it.call() }
    val constants = unique.filter { it.kind == Kind.CONSTANT }.associate { it.name to BloodSymbol(it.name, it.type) }
    val effects = unique.filter { it.kind == Kind.SERVICE || it.kind == Kind.BUNDLE }
    val fields = unique.filter { it.kind == Kind.STRUCT }.associate { struct ->
        struct.name to struct.fields.groupBy { it.name }.values.mapNotNull { it.singleOrNull() }
    }

    private val members = declarations.filter {
        it.kind == Kind.ASSOCIATED || it.kind == Kind.OPERATION
    }.groupBy { it.owner }.mapValues { (owner, functions) ->
        val service = top[owner]?.singleOrNull()?.kind == Kind.SERVICE
        functions.filter { (it.kind == Kind.OPERATION) == service }
            .groupBy { it.name }.values.mapNotNull { it.singleOrNull() }
    }

    private fun ambiguous(name: String) = (top[name]?.size ?: 0) > 1

    fun constructors(owner: String) = if (owner in top) emptyList() else BloodMembers.constructors[owner].orEmpty()

    fun variants(type: String): List<BloodVariant> {
        if (type.substringBefore('<') !in top) return BloodMembers.variants(type)
        return types[type]?.variants.orEmpty()
    }

    fun staticMembers(owner: String): List<BloodSymbol> {
        if (ambiguous(owner)) return emptyList()
        return constructors(owner) + members[owner].orEmpty().map { it.call() }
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
            it.kind == Kind.ASSOCIATED && it.parameters.firstOrNull()?.type?.substringBefore('<') == path
        }
        return values + methods.map { it.call(skipReceiver = true) }
    }

    companion object {
        private val typeKinds = setOf(Kind.STRUCT, Kind.ENUM, Kind.TYPE)
    }
}
