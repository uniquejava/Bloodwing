package io.github.uniquejava.bloodwing.lang.std

import io.github.uniquejava.bloodwing.lang.analysis.BloodSymbol

// Common signatures from Blood 0.0.26 (blood map --sig). No server or project execution needed.
internal object BloodMembers {
    private fun call(name: String, type: String = "", args: String = "") = BloodSymbol(name, type, args)
    private val sized = listOf(call("len", "u64"), call("is_empty", "bool"))
    private val collection = sized + call("clear")

    val instances = mapOf(
        "Vec" to collection + listOf(
            call("contains", "bool", "x: T"), call("push", args = "move x: T"),
            call("pop", "T fails { NotFound }"), call("sort"),
            call("get", "T fails { NotFound }", "i: u64"), call("get_view", "Option<view T>", "i: u64"),
            call("get_cloned", "Option<T>", "i: u64"), call("slice", "Vec<T>", "from: u64, to: u64"),
            call("remove", "T fails { NotFound }", "i: u64"), call("view_of", "[T]"),
        ),
        "Map" to collection + listOf(
            call("contains", "bool", "k: K"), call("insert", args = "move k: K, move v: V"),
            call("remove", "Option<V>", "k: K"), call("get", "V fails { NotFound }", "k: K"),
            call("get_view", "Option<view V>", "k: K"), call("get_cloned", "Option<V>", "k: K"),
            call("keys_view", "[K]"), call("keys", "Vec<K>"), call("capacity", "u64"),
        ),
        "Set" to collection + listOf(
            call("insert", "bool", "move x: T"), call("contains", "bool", "x: T"), call("remove", "bool", "x: T"),
        ),
        "str" to sized + listOf(
            call("clone", "str"), call("trim", "str"), call("lines", "Vec<str>"),
            call("split", "Vec<str>", "separator: str"), call("push", args = "s: str"),
            call("starts_with", "bool", "prefix: str"), call("ends_with", "bool", "suffix: str"),
            call("contains", "bool", "s: str"), call("replace", "str", "from: str, to: str"),
        ),
        "Option" to listOf(call("is_some", "bool"), call("is_none", "bool"), call("unwrap_or", "T", "move fallback: T")),
        "Result" to listOf(call("is_ok", "bool"), call("is_err", "bool"), call("ok", "Option<T>"), call("err", "Option<E>")),
    )

    private val placeholder = Regex("""\b[TKV]\b""")

    fun instanceMethods(owner: String, type: String): List<BloodSymbol> {
        val methods = instances[owner] ?: return emptyList()
        val parameters = when (owner) {
            "Vec", "Set" -> listOf("T")
            "Map" -> listOf("K", "V")
            else -> return methods
        }
        val arguments = typeArguments(type)
        if (arguments.size != parameters.size) return methods
        val known = parameters.zip(arguments).filter { it.second.isNotBlank() && it.second != "_" }.toMap()
        fun specialize(text: String) = placeholder.replace(text) { known[it.value] ?: it.value }
        return methods.map { it.copy(type = specialize(it.type), args = it.args?.let(::specialize)) }
    }

    fun variants(type: String): List<BloodSymbol> {
        val args = typeArguments(type)
        if (args.any { it.isBlank() }) return emptyList()
        return when (type.substringBefore('<').removePrefix("std.")) {
            "Option" -> if (args.size == 1) listOf(
                call("Some", type, "value: ${args[0]}"), BloodSymbol("None", type),
            ) else emptyList()
            "Result" -> if (args.size == 2) listOf(
                call("Ok", type, "value: ${args[0]}"), call("Err", type, "error: ${args[1]}"),
            ) else emptyList()
            else -> emptyList()
        }
    }

    fun successType(type: String): String? {
        val size = when (type.substringBefore('<').removePrefix("std.")) {
            "Option" -> 1
            "Result" -> 2
            else -> return null
        }
        return typeArguments(type).takeIf { it.size == size }?.first()?.removePrefix("view ")
    }

    // Split only the receiver's arguments. Nested Map keys or values can contain commas too.
    private fun typeArguments(type: String): List<String> {
        var start = type.indexOf('<') + 1
        if (start == 0 || !type.endsWith('>')) return emptyList()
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
