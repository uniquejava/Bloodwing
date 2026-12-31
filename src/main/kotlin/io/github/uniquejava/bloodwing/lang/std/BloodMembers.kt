package io.github.uniquejava.bloodwing.lang.std

import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol
import io.github.uniquejava.bloodwing.lang.analysis.BloodVariant

// Match a forwarded effect as a unit so its E is never mistaken for a type parameter.
private val typeName = Regex("""(?<![.#])\b(?:fails E|(?:r#)?\w+)\b(?![.#])""")
private val placeholders = mapOf("T" to "_", "K" to "_", "V" to "_", "E" to "_")

internal fun String.substituteTypes(bindings: Map<String, String>) =
    if (bindings.isEmpty()) this else typeName.replace(this) { bindings[it.value.removePrefix("r#")] ?: it.value }

internal fun call(name: String, type: String = "", vararg args: String, effects: String = "") =
    BloodSymbol(name, type, args.toList(), effects = effects,
        inferredResult = type.substituteTypes(placeholders).takeUnless { it == type })

// Common signatures from Blood 0.0.26 (blood map --sig). No server or project execution needed.
internal object BloodMembers {
    private val sized = listOf(call("len", "u64"), call("is_empty", "bool"))
    private val collection = sized + call("clear")

    val instances = mapOf(
        "Vec" to collection + listOf(
            call("contains", "bool", "x: T"), call("push", "", "move x: T"),
            call("pop", "T", effects = "fails { NotFound }"), call("sort"),
            call("get", "T", "i: u64", effects = "fails { NotFound }"), call("get_view", "Option<view T>", "i: u64"),
            call("get_cloned", "Option<T>", "i: u64"), call("slice", "Vec<T>", "from: u64", "to: u64"),
            call("remove", "T", "i: u64", effects = "fails { NotFound }"), call("view_of", "[T]"),
        ),
        "Map" to collection + listOf(
            call("contains", "bool", "k: K"), call("insert", "", "move k: K", "move v: V"),
            call("remove", "Option<V>", "k: K"), call("get", "V", "k: K", effects = "fails { NotFound }"),
            call("get_view", "Option<view V>", "k: K"), call("get_cloned", "Option<V>", "k: K"),
            call("keys_view", "[K]"), call("keys", "Vec<K>"), call("capacity", "u64"),
        ),
        "Set" to collection + listOf(
            call("insert", "bool", "move x: T"), call("contains", "bool", "x: T"), call("remove", "bool", "x: T"),
        ),
        "str" to sized + listOf(
            call("clone", "str"), call("trim", "str"), call("lines", "Vec<str>"),
            call("split", "Vec<str>", "separator: str"), call("push", "", "s: str"),
            call("starts_with", "bool", "prefix: str"), call("ends_with", "bool", "suffix: str"),
            call("contains", "bool", "s: str"), call("replace", "str", "from: str", "to: str"),
        ),
        "Option" to listOf(call("is_some", "bool"), call("is_none", "bool"), call("unwrap_or", "T", "move fallback: T")),
        "Result" to listOf(call("is_ok", "bool"), call("is_err", "bool"), call("ok", "Option<T>"), call("err", "Option<E>")),
    )

    val containerParameters = mapOf(
        "Vec" to listOf("T"), "Set" to listOf("T"), "Option" to listOf("T"),
        "Map" to listOf("K", "V"), "Result" to listOf("T", "E"),
    )

    fun instanceMethods(owner: String, type: String): List<BloodSymbol> {
        val methods = instances[owner] ?: return emptyList()
        val parameters = containerParameters[owner] ?: return methods
        val arguments = typeArguments(type)
        if (arguments.size != parameters.size) return methods
        val known = parameters.zip(arguments).filter { it.second.isNotBlank() && it.second != "_" }.toMap()
        val inferred = placeholders + known
        return methods.map { method ->
            method.copy(
                declaredType = method.declaredType.substituteTypes(known),
                args = method.args?.map { it.substituteTypes(known) },
                inferredResult = method.inferredResult?.let { method.declaredType.substituteTypes(inferred) },
            )
        }
    }

    fun variants(type: String): List<BloodVariant> {
        val args = variantArguments(type) ?: return emptyList()
        if (args.any { it.isBlank() }) return emptyList()
        val value = listOf(BloodSymbol("value", args.first()))
        return if (args.size == 1) {
            listOf(BloodVariant("Some", value), BloodVariant("None", emptyList()))
        } else {
            listOf(BloodVariant("Ok", value), BloodVariant("Err", listOf(BloodSymbol("error", args[1]))))
        }
    }

    fun successType(type: String) = variantArguments(type)?.first()?.removePrefix("view ")

    private fun variantArguments(type: String): List<String>? {
        val size = when (type.substringBefore('<').removePrefix("std.")) {
            "Option" -> 1
            "Result" -> 2
            else -> return null
        }
        return typeArguments(type).takeIf { it.size == size }
    }

    // Split only the receiver's arguments. Nested Map keys or values can contain commas too.
    fun typeArguments(type: String): List<String> {
        val start = type.indexOf('<') + 1
        if (start == 0 || !type.endsWith('>')) return emptyList()
        return splitTypes(type, start)
    }

    fun tupleElements(type: String): List<String> =
        if (type.startsWith('(') && type.endsWith(')')) splitTypes(type, 1) else emptyList()

    private fun splitTypes(type: String, from: Int): List<String> {
        var start = from
        val result = mutableListOf<String>()
        var depth = 0
        for (i in start until type.lastIndex) {
            when (type[i]) {
                '<', '(', '[' -> depth++
                '>', ')', ']' -> if (--depth < 0) return emptyList()
                ',' -> if (depth == 0) {
                    result.add(type.substring(start, i).trim())
                    start = i + 1
                }
            }
        }
        if (depth != 0) return emptyList()
        result.add(type.substring(start, type.lastIndex).trim())
        return result
    }

    val constructors = mapOf(
        "Vec" to listOf(call("new", "Vec<T>"), call("with_capacity", "Vec<T>", "cap: u64")),
        "Map" to listOf(call("new", "Map<K, V>")),
        "Set" to listOf(call("new", "Set<T>")),
    )
}
