package com.example.orcaspatial.p56f38d9d.core

/**
 * Turns the `accept` list of an `<input type=file>` into MIME types for the system document
 * picker, which takes MIME types only.
 */
object FilePickerTypes {
    /** The picker's "any file" type. */
    const val ANY = "*/*"

    private val mimeType = Regex("^[a-z0-9][a-z0-9!#$&^_.+-]*/(\\*|[a-z0-9][a-z0-9!#$&^_.+-]*)$")

    /**
     * MIME types (`image/png`) and type wildcards (`image/` plus a star) pass through. File
     * extensions (`.png`) map through [mimeForExtension], which gets the extension without the
     * dot, in lower case. If any entry cannot be mapped the picker offers any file rather than
     * hiding files the page accepts; the page still checks what it gets. An empty list also means
     * any file.
     */
    fun mimeTypes(accept: List<String>, mimeForExtension: (String) -> String?): List<String> {
        val entries = accept.flatMap { it.split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (entries.isEmpty()) return listOf(ANY)
        val types = entries.map { entry ->
            val type = when {
                entry == ANY -> ANY
                entry.startsWith('.') -> entry.drop(1).takeIf { it.isNotEmpty() }?.let(mimeForExtension)?.trim()?.lowercase()
                else -> entry
            }
            if (type == null || (type != ANY && !mimeType.matches(type))) return listOf(ANY)
            type
        }
        return if (ANY in types) listOf(ANY) else types.distinct()
    }
}
