package io.github.uniquejava.bloodwing.lang.analysis

/** Source positions in the current document. The name can start after the declaration keyword. */
internal data class OutlineItem(
    val namespace: String,
    val kind: Kind,
    val name: String,
    val start: Int,
    val offset: Int = start,
    val parent: Int? = null,
) {
    enum class Kind { NAMESPACE, CONSTANT, STRUCT, FIELD, ENUM, TYPE, FUNCTION, METHOD, SERVICE, LAYER, TEST }
}
