package com.example.orcaspatial.p56f38d9d.core

import org.junit.Assert.assertEquals
import org.junit.Test

class FilePickerTypesTest {
    /** A few entries of Android's MimeTypeMap. */
    private val known = mapOf("png" to "image/png", "jpg" to "image/jpeg", "pdf" to "application/pdf", "md" to "text/markdown")
    private fun types(vararg accept: String) = FilePickerTypes.mimeTypes(accept.toList()) { known[it] }

    @Test
    fun mimeTypesAndWildcardsPassThrough() {
        assertEquals(listOf("image/png", "application/pdf"), types("image/png", "application/pdf"))
        assertEquals(listOf("image/*", "text/plain"), types("image/*", "text/plain"))
        assertEquals(listOf("application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            types("application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
    }

    @Test
    fun extensionsBecomeMimeTypes() {
        assertEquals(listOf("image/png", "image/jpeg"), types(".png", ".JPG"))
        assertEquals(listOf("image/*", "application/pdf"), types("image/*", ".pdf"))
        // Duplicates collapse; entries may arrive comma-joined, padded or upper case.
        assertEquals(listOf("image/png", "text/markdown"), types(" .png , IMAGE/PNG,.md"))
    }

    @Test
    fun anythingUnmappableOffersAnyFile() {
        assertEquals(listOf(FilePickerTypes.ANY), types(".png", ".heic"))
        assertEquals(listOf(FilePickerTypes.ANY), types("."))
        assertEquals(listOf(FilePickerTypes.ANY), types("image"))
        assertEquals(listOf(FilePickerTypes.ANY), types("text/plain;charset=utf-8"))
        // The platform answered with something that is not a MIME type.
        assertEquals(listOf(FilePickerTypes.ANY), FilePickerTypes.mimeTypes(listOf(".x")) { "not a type" })
    }

    @Test
    fun noAcceptOrAnyTypeMeansAnyFile() {
        assertEquals(listOf(FilePickerTypes.ANY), types())
        assertEquals(listOf(FilePickerTypes.ANY), types("", "  "))
        assertEquals(listOf(FilePickerTypes.ANY), types("image/png", "*/*"))
    }
}
