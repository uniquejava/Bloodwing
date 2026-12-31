package io.github.uniquejava.bloodwing.lang.analysis

/** Null args denotes a value, empty args a call with no explicit parameters. */
internal data class BloodSymbol(
    val name: String,
    val declaredType: String = "",
    val args: List<String>? = null,
    val hasDefault: Boolean = false,
    val isPrivate: Boolean = false,
    val mode: String = "",
    val arity: IntRange? = null,
    val fallible: Boolean = false,
    val effects: String = "",
    val owner: String? = null,
    // A built-in signature can display T even when the result only guarantees an unknown element.
    val inferredResult: String? = null,
) {
    val type get() = declaredType.removePrefix("view ")
}

internal data class BloodTypeParameter(val name: String, val bounds: String)

internal data class BloodVariant(val name: String, val fields: List<BloodSymbol>) {
    // The compiler numbers positional fields from zero. A single named field accepts both forms.
    val positional get() = fields.firstOrNull()?.name == "0"
    val requiresBraces get() = fields.size > 1 && !positional
}

/** File facts retain source identity even when a namespace is reopened later. */
internal data class BloodDeclaration(
    val source: String,
    val offset: Int,
    val namespace: String,
    val kind: Kind,
    val name: String,
    val isPrivate: Boolean,
    val owner: String? = null,
    val declaredType: String = "",
    val parameters: List<BloodSymbol> = emptyList(),
    val fields: List<BloodSymbol> = emptyList(),
    val variants: List<BloodVariant> = emptyList(),
    val fallible: Boolean = false,
    val effects: String = "",
    val typeParameters: List<BloodTypeParameter> = emptyList(),
) {
    val type get() = declaredType.removePrefix("view ")

    enum class Kind { STRUCT, ENUM, TYPE, CONSTANT, SERVICE, BUNDLE, FUNCTION, ASSOCIATED, OPERATION, IMPLEMENTATION }

    fun call(skipReceiver: Boolean = false): BloodSymbol {
        val args = if (skipReceiver) parameters.drop(1) else parameters
        val signature = args.map {
            val prefix = if (it.mode.isEmpty()) "" else "${it.mode} "
            "$prefix${it.name}: ${it.declaredType}"
        }
        val required = args.count { !it.hasDefault }
        return BloodSymbol(name, declaredType, signature, arity = required..args.size, fallible = fallible,
            effects = effects, owner = if (skipReceiver) null else owner)
    }
}
