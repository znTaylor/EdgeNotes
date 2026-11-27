package com.nullptr.evernotes.editor

import com.nullptr.evernotes.data.api.EdgeJson
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceDocumentCodecTest {

    @Test
    fun extractResourceId_handlesRelativeAbsoluteAndRejectsBareBlob() {
        assertEquals("res_123", ResourceDocumentCodec.extractResourceId("/api/v1/resources/res_123/blob"))
        assertEquals("res_123", ResourceDocumentCodec.extractResourceId("https://notes.example.com/api/v1/resources/res_123/blob?w=640"))
        assertEquals("local-abc-123", ResourceDocumentCodec.extractResourceId("/api/v1/resources/local-abc-123/blob"))
        assertNull(ResourceDocumentCodec.extractResourceId("/api/v1/resources/blob"))
        assertNull(ResourceDocumentCodec.extractResourceId("https://example.com/image.png"))
    }

    @Test
    fun parseTarget_parsesImageAndStripsAttachmentPrefix() {
        val att = ResourceDocumentCodec.parseTarget(
            """{"kind":"attachment","href":"/api/v1/resources/res_a1/blob","filename":"附件：季度报告.pdf","resourceId":"res_a1"}""",
        )
        assertNotNull(att)
        assertEquals(ResourceTarget.Kind.Attachment, att!!.kind)
        assertEquals("季度报告.pdf", att.filename)
        assertEquals("res_a1", att.resourceId)

        val img = ResourceDocumentCodec.parseTarget(
            """{"kind":"image","href":"https://x.test/api/v1/resources/res_img1","filename":"photo.webp","resourceId":"res_img1"}""",
        )
        assertNotNull(img)
        assertEquals(ResourceTarget.Kind.Image, img!!.kind)
        assertEquals("/api/v1/resources/res_img1/blob", img.href)
    }

    @Test
    fun appendAttachmentToDoc_replacesEmptyStubAndAppendsTrailingParagraph() {
        val emptyDoc = """{"type":"doc","content":[{"type":"paragraph"}]}"""
        val updated = ResourceDocumentCodec.appendAttachmentToDoc(
            contentJson = emptyDoc,
            url = "/api/v1/resources/res_pdf1/blob",
            filename = "manual.pdf",
            mimeType = "application/pdf",
            byteSize = 2048L,
        )
        val root = EdgeJson.parseToJsonElement(updated).jsonObject
        val content = root["content"]!!.jsonArray
        assertEquals(2, content.size)
        val firstText = content[0].jsonObject["content"]!!.jsonArray[0].jsonObject
        assertEquals("附件：manual.pdf", firstText["text"]!!.jsonPrimitive.content)
        val linkAttrs = firstText["marks"]!!.jsonArray[0].jsonObject["attrs"]!!.jsonObject
        assertEquals("/api/v1/resources/res_pdf1/blob", linkAttrs["href"]!!.jsonPrimitive.content)
        assertEquals("edgeever-attachment-link", linkAttrs["class"]!!.jsonPrimitive.content)
        assertEquals("paragraph", content[1].jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test
    fun appendAttachmentToMarkdown_escapesBrackets() {
        val md = ResourceDocumentCodec.appendAttachmentToMarkdown(
            "第一段",
            "/api/v1/resources/res_1/blob",
            "report[2026].pdf",
        )
        assertEquals("第一段\n\n[附件：report\\[2026\\].pdf](/api/v1/resources/res_1/blob)", md)
    }

    @Test
    fun renameResourceInDoc_updatesImageAndAttachment() {
        val imgTarget = ResourceTarget(ResourceTarget.Kind.Image, "/api/v1/resources/res_1/blob", "old.png", "res_1")
        val doc = """{"type":"doc","content":[{"type":"image","attrs":{"src":"/api/v1/resources/res_1/blob","alt":"old.png","width":100}}]}"""
        val md = "![old.png](/api/v1/resources/res_1/blob)"
        val (newJson, newMd) = ResourceDocumentCodec.renameResourceInDoc(doc, md, imgTarget, "new.png")
        assertTrue(newJson.contains("\"alt\":\"new.png\""))
        assertEquals("![new.png](/api/v1/resources/res_1/blob)", newMd)

        val attTarget = ResourceTarget(ResourceTarget.Kind.Attachment, "/api/v1/resources/res_2/blob", "a.pdf", "res_2")
        val attDoc = ResourceDocumentCodec.appendAttachmentToDoc("""{"type":"doc","content":[{"type":"paragraph"}]}""", "/api/v1/resources/res_2/blob", "a.pdf", "application/pdf", 100)
        val attMd = "[附件：a.pdf](/api/v1/resources/res_2/blob)"
        val (renamedAttJson, renamedAttMd) = ResourceDocumentCodec.renameResourceInDoc(attDoc, attMd, attTarget, "b.pdf")
        assertTrue(renamedAttJson.contains("附件：b.pdf"))
        assertEquals("[附件：b.pdf](/api/v1/resources/res_2/blob)", renamedAttMd)
    }

    @Test
    fun deleteResourceFromDoc_unwrapsGalleryAndKeepsValidDoc() {
        val target = ResourceTarget(ResourceTarget.Kind.Image, "/api/v1/resources/res_1/blob", "1.webp", "res_1")
        val galleryDoc = """
            {
              "type":"doc",
              "content":[
                {
                  "type":"imageGallery",
                  "attrs":{"layout":"auto"},
                  "content":[
                    {"type":"image","attrs":{"src":"/api/v1/resources/res_1/blob","alt":"1.webp"}},
                    {"type":"image","attrs":{"src":"/api/v1/resources/res_2/blob","alt":"2.webp"}}
                  ]
                }
              ]
            }
        """.trimIndent()
        val md = "![1.webp](/api/v1/resources/res_1/blob)\n\n![2.webp](/api/v1/resources/res_2/blob)"
        val (nextJson, nextMd) = ResourceDocumentCodec.deleteResourceFromDoc(galleryDoc, md, target)
        assertFalse(nextJson.contains("res_1"))
        assertFalse(nextJson.contains("imageGallery"))
        assertTrue(nextJson.contains("res_2"))
        assertEquals("![2.webp](/api/v1/resources/res_2/blob)", nextMd)
    }

    @Test
    fun mimeAndFilenameHelpers_workAsExpected() {
        assertEquals("application/pdf", ResourceDocumentCodec.inferMimeType("doc.PDF"))
        assertEquals("doc.pdf", ResourceDocumentCodec.ensureExtension("doc", "application/pdf"))
        assertEquals("doc.pdf", ResourceDocumentCodec.ensureExtension("doc.pdf", "application/pdf"))
        assertEquals("a-b-c", ResourceDocumentCodec.sanitizeFilename(" a/b\\c\n"))
        assertEquals("1.5 MB", ResourceDocumentCodec.formatByteSize(1536L * 1024L))
    }
}
