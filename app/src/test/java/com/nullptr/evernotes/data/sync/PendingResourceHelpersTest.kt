package com.nullptr.evernotes.data.sync

import com.nullptr.evernotes.editor.ImageCompressor
import org.junit.Assert.assertEquals
import org.junit.Test

class PendingResourceHelpersTest {

    @Test
    fun extractAndReferenceLocalIds_deduplicatesAndPreservesOrder() {
        val md = """
            看这两张图：
            ![a](/api/v1/resources/local-111/blob)
            ![remote](/api/v1/resources/res_999/blob)
            [附件：f.pdf](/api/v1/resources/local-222/blob)
        """.trimIndent()
        val json = """{"type":"doc","content":[{"type":"image","attrs":{"src":"/api/v1/resources/local-111/blob"}},{"type":"image","attrs":{"src":"/api/v1/resources/local-333/blob"}}]}"""

        assertEquals("local-111", PendingResourceStore.extractLocalId("/api/v1/resources/local-111/blob"))
        assertEquals(listOf("local-111", "local-222", "local-333"), PendingResourceStore.referencedLocalIds(md, json))
    }

    @Test
    fun rewriteUrls_replacesBothBlobAndBareForms() {
        val map = mapOf("/api/v1/resources/local-1/blob" to "/api/v1/resources/res_55/blob")
        val md = "![img](/api/v1/resources/local-1/blob)"
        assertEquals("![img](/api/v1/resources/res_55/blob)", PendingResourceStore.rewriteUrls(md, map))
    }

    @Test
    fun stripLocalPlaceholdersFromMarkdown_removesOnlyLocalResources() {
        val md = """
            正文第一段

            ![local](/api/v1/resources/local-123/blob)

            ![remote](/api/v1/resources/res_abc/blob)

            [附件：doc.pdf](/api/v1/resources/local-456/blob)

            结尾
        """.trimIndent()
        val expected = """
            正文第一段

            ![remote](/api/v1/resources/res_abc/blob)

            结尾
        """.trimIndent()
        assertEquals(expected, PendingResourceStore.stripLocalPlaceholdersFromMarkdown(md))
    }

    @Test
    fun computeTargetDimensions_respectsMaxEdgeAndAspectRatio() {
        assertEquals(1200 to 800, ImageCompressor.computeTargetDimensions(1200, 800, 2560))
        assertEquals(2560 to 1280, ImageCompressor.computeTargetDimensions(5120, 2560, 2560))
        assertEquals(1280 to 2560, ImageCompressor.computeTargetDimensions(2000, 4000, 2560))
    }
}
