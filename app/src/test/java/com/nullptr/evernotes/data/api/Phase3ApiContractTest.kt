package com.nullptr.evernotes.data.api

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3ApiContractTest {

    @Test
    fun phase3Endpoints_matchUpstreamRoutesAndPayloads() = runBlocking {
        val requests = mutableListOf<Triple<String, String, String>>()
        val jsonType = "application/json; charset=utf-8".toMediaType()

        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val pathWithQuery = buildString {
                append(req.url.encodedPath)
                req.url.encodedQuery?.let { append('?').append(it) }
            }
            val bodyText = req.body?.let {
                val buf = Buffer()
                it.writeTo(buf)
                buf.readUtf8()
            }.orEmpty()
            requests += Triple(req.method, pathWithQuery, bodyText)

            val (code, responseJson) = when {
                req.method == "PATCH" && req.url.encodedPath == "/api/v1/notebooks/nb_1" ->
                    200 to """{"notebook":{"id":"nb_1","name":"新名称","sortOrder":1}}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/notebooks/nb_1/trash" ->
                    200 to """{"ok":true}"""
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/notebooks/nb_2" ->
                    200 to """{"ok":true}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/memos/m_1/restore" ->
                    200 to """{"memo":{"id":"m_1","notebookId":"nb_1","title":"恢复的笔记","isDeleted":false,"createdAt":"2026-11-27T00:00:00Z","updatedAt":"2026-11-27T01:00:00Z"}}"""
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/memos/trash/empty" ->
                    200 to """{"ok":true,"deleted":4}"""
                req.method == "GET" && pathWithQuery == "/api/v1/memos/m_1/revisions?limit=50" ->
                    200 to """{"revisions":[{"id":"rev_2","memoId":"m_1","revision":2,"title":"旧版","tags":["Work"],"contentMarkdown":"历史内容","createdBy":"user:u1","createdAt":"2026-11-26T00:00:00Z"}]}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/memos/m_1/revisions/rev_2/restore" ->
                    200 to """{"memo":{"id":"m_1","notebookId":"nb_1","title":"旧版","revision":3,"contentMarkdown":"历史内容","createdAt":"2026-11-26T00:00:00Z","updatedAt":"2026-11-27T01:00:00Z"}}"""
                req.method == "GET" && req.url.encodedPath == "/api/v1/tags" ->
                    200 to """{"tags":[{"name":"Work","memoCount":5,"updatedAt":"2026-11-27T00:00:00Z"}]}"""
                req.method == "PATCH" && req.url.encodedPath == "/api/v1/tags/Project%20Alpha" ->
                    200 to """{"ok":true,"updated":2}"""
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/tags/OldTag" ->
                    200 to """{"ok":true,"updated":1}"""
                req.method == "GET" && req.url.encodedPath == "/api/v1/templates" ->
                    200 to """{"templates":[{"id":"tpl_1","name":"周报模板","description":"每周总结","title":"周报","contentMarkdown":"## 本周总结","tags":["weekly"]}]}"""
                req.method == "GET" && pathWithQuery == "/api/v1/templates/gallery?locale=zh-CN" ->
                    200 to """{"templates":[{"key":"daily-journal","name":"每日日志","description":"每日回顾","title":"每日日志","contentMarkdown":"## 今日三件要事","tags":["template","daily-journal"]}]}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/templates/tpl_1/use" ->
                    200 to """{"memo":{"id":"m_9","notebookId":"nb_1","title":"周报","contentMarkdown":"## 本周总结","tags":["weekly"],"createdAt":"2026-11-27T00:00:00Z","updatedAt":"2026-11-27T00:00:00Z"}}"""
                req.method == "POST" && req.url.encodedPath == "/api/v1/templates" ->
                    201 to """{"template":{"id":"tpl_2","name":"复盘模板","contentMarkdown":"## 回顾","tags":[]}}"""
                req.method == "DELETE" && req.url.encodedPath == "/api/v1/templates/tpl_2" ->
                    200 to """{"ok":true}"""
                else -> 404 to """{"error":{"code":"not_found","message":"unexpected route"}}"""
            }

            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(responseJson.toResponseBody(jsonType))
                .build()
        }

        val client = ApiClient(
            baseUrl = "https://notes.example.com",
            token = "tok_test",
            http = OkHttpClient.Builder().addInterceptor(interceptor).build(),
        )

        val renamedNb = client.updateNotebook("nb_1", UpdateNotebookBody(name = "新名称"))
        assertEquals("新名称", renamedNb.name)
        // Null parentId/sortOrder must be omitted by EdgeJson (explicitNulls = false)
        assertFalse(requests.last().third.contains("parentId"))
        assertFalse(requests.last().third.contains("sortOrder"))

        client.trashNotebook("nb_1")
        client.deleteNotebook("nb_2")

        val restoredMemo = client.restoreMemo("m_1")
        assertFalse(restoredMemo.isDeleted)

        assertEquals(4, client.emptyTrash())

        val revisions = client.listMemoRevisions("m_1")
        assertEquals(1, revisions.size)
        assertEquals(2, revisions.first().revision)
        assertEquals("user:u1", revisions.first().createdBy)

        val restoredRev = client.restoreMemoRevision("m_1", "rev_2")
        assertEquals(3, restoredRev.revision)

        val tags = client.listTags()
        assertEquals("Work", tags.first().name)
        assertEquals(5, tags.first().memoCount)

        client.renameTag("Project Alpha", "Beta")
        client.deleteTag("OldTag")

        val tpls = client.listTemplates()
        assertEquals("tpl_1", tpls.first().id)

        val gallery = client.listTemplateGallery("zh-CN")
        assertEquals("daily-journal", gallery.first().key)

        val usedMemo = client.useTemplate("tpl_1", "nb_1", "zh-CN")
        assertEquals("m_9", usedMemo.id)
        assertTrue(requests.last().third.contains("\"notebookId\":\"nb_1\""))

        val createdTpl = client.createTemplate(CreateTemplateBody(name = "复盘模板", memoId = "m_9"))
        assertEquals("tpl_2", createdTpl.id)

        client.deleteTemplate("tpl_2")
    }
}
