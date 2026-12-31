package io.github.uniquejava.bloodwing.lang.resolve

import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration
import io.github.uniquejava.bloodwing.lang.analysis.BloodDeclaration.Kind
import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.BloodVariant
import io.github.uniquejava.bloodwing.lang.std.BloodMembers
import io.github.uniquejava.bloodwing.lang.std.substituteTypes
import io.github.uniquejava.bloodwing.lang.syntax.BloodWords

/** Resolve only unique declarations in one namespace, independently of source order. */
internal class BloodNamespace(declarations: List<BloodDeclaration>) {
    private val top = declarations.filter { it.owner == null }.groupBy { it.name }
    private val unique = top.values.mapNotNull { it.singleOrNull() }
    val types = unique.filter { it.kind in typeKinds }.associateBy { it.name }
    val globals = unique.filter { it.kind == Kind.FUNCTION }.associate { it.name to it.call() }
    val constants = unique.filter { it.kind == Kind.CONSTANT }.associate { it.name to BloodSymbol(it.name, it.type) }
    val effects = unique.filter { it.kind == Kind.SERVICE || it.kind == Kind.BUNDLE }
    private val declaredFields = unique.filter { it.kind == Kind.STRUCT }.associate { struct ->
        struct.name to struct.fields.groupBy { it.name }.values.mapNotNull { it.singleOrNull() }
    }
    val fields = declaredFields.filterKeys { types.getValue(it).typeParameters.isEmpty() }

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
        return constructors(owner) + members[owner].orEmpty().filter { it.typeParameters.isEmpty() }.map { it.call() }
    }

    fun instanceMembers(type: String): List<BloodSymbol> {
        val path = type.substringBefore('<')
        if ('.' in path) {
            if (!path.startsWith("std.")) return emptyList()
            return BloodMembers.instanceMethods(path.removePrefix("std."), type)
        }
        if (ambiguous(path)) return emptyList()
        val methods = members[path].orEmpty().filter {
            it.kind == Kind.ASSOCIATED && it.parameters.firstOrNull()?.type?.substringBefore('<') == path
        }
        val parameters = types[path]?.takeIf { it.kind == Kind.STRUCT }?.typeParameters.orEmpty()
        if (parameters.isEmpty()) {
            if (path in fields && type != path) return emptyList()
            val values = fields[path] ?: BloodMembers.instanceMethods(path, type)
            return values + methods.filter { it.typeParameters.isEmpty() }.map { it.call(skipReceiver = true) }
        }
        val arguments = BloodMembers.typeArguments(type)
        if (arguments.size != parameters.size || !arguments.all { knownArgument(it) }) return emptyList()
        val bindings = parameters.map { it.name }.zip(arguments).toMap()
        return declaredFields.getValue(path).map { it.specialize(bindings) } +
            methods.mapNotNull { it.instanceCall(arguments) }
    }

    // A placeholder or an ambiguous name inside a nested type isn't a concrete argument either.
    private fun knownArgument(argument: String, depth: Int = 0): Boolean {
        if (depth > 64) return false
        val type = argument.removePrefix("view ")
        if (type in BloodWords.SCALARS || type == "()") return true
        if (type.startsWith('(')) {
            val elements = BloodMembers.tupleElements(type)
            return elements.isNotEmpty() && elements.all { knownArgument(it, depth + 1) }
        }
        if (type.startsWith('[') && type.endsWith(']')) {
            val element = type.substring(1, type.lastIndex).replace(arrayLength, "")
            return knownArgument(element, depth + 1)
        }
        val name = type.substringBefore('<')
        val arguments = BloodMembers.typeArguments(type)
        val arity = when {
            name in top -> types[name]?.typeParameters?.size ?: return false
            name == "buf" || name == "Box" || name == "std.Box" -> 1
            name == "simd" -> return arguments.size == 2 && arguments[0] in BloodWords.SCALARS &&
                arguments[0] != "str" && arguments[1].toIntOrNull() in 1..64
            else -> BloodMembers.containerParameters[name.removePrefix("std.")]?.size ?: return false
        }
        if (arity == 0) return type == name
        return arguments.size == arity && arguments.all { knownArgument(it, depth + 1) }
    }

    // A method declares its own names. Match them in receiver order, not declaration order.
    private fun BloodDeclaration.instanceCall(arguments: List<String>): BloodSymbol? {
        val receiver = BloodMembers.typeArguments(parameters.first().type)
        val bindings = mutableMapOf<String, String>()
        fun match(patterns: List<String>, actuals: List<String>): Boolean {
            if (patterns.size != actuals.size) return false
            for ((pattern, actual) in patterns.zip(actuals)) {
                val name = pattern.removePrefix("r#")
                if (typeParameters.any { it.name == name }) {
                    if (bindings.getOrPut(name) { actual } != actual) return false
                } else if (pattern.startsWith('(')) {
                    if (!match(BloodMembers.tupleElements(pattern), BloodMembers.tupleElements(actual))) return false
                } else if ('<' in pattern) {
                    if (pattern.substringBefore('<') != actual.substringBefore('<')) return false
                    if (!match(BloodMembers.typeArguments(pattern), BloodMembers.typeArguments(actual))) return false
                } else if (pattern != actual) return false
            }
            return true
        }
        if (!match(receiver, arguments) || bindings.size != typeParameters.size) return null
        return copy(
            parameters = parameters.map { it.specialize(bindings) },
            declaredType = declaredType.substituteTypes(bindings),
        ).call(skipReceiver = true)
    }

    private fun BloodSymbol.specialize(bindings: Map<String, String>) =
        copy(declaredType = declaredType.substituteTypes(bindings))

    companion object {
        private val arrayLength = Regex("""; [0-9_]+$""")
        private val typeKinds = setOf(Kind.STRUCT, Kind.ENUM, Kind.TYPE)
    }
}
