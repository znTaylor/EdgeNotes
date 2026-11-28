package com.nullptr.evernotes.data.session

import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.EdgeJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionModeTest {
    @Test
    fun localSessionFactorySetsExpectedFieldsAndScope() {
        val local = Session.local()
        assertTrue(local.isLocal)
        assertEquals(SessionMode.Local, local.mode)
        assertEquals(Session.LOCAL_SCOPE, local.scope)
        assertEquals("local://device|local", local.scope)
        assertEquals("", local.token)
        assertEquals("本地笔记", local.user.displayName)
        assertTrue(Session.isLocalScope(local.scope))
        assertFalse(Session.isLocalScope("https://notes.example.com|local"))
    }

    @Test
    fun legacyJsonWithoutModeDefaultsToCloud() {
        val legacyJson = """
            {"baseUrl":"https://Notes.Example.com","token":"tok_123","user":{"id":"u1","username":"admin","displayName":"Admin","role":"owner"}}
        """.trimIndent()
        val decoded = EdgeJson.decodeFromString(Session.serializer(), legacyJson)
        assertEquals(SessionMode.Cloud, decoded.mode)
        assertFalse(decoded.isLocal)
        assertEquals("https://notes.example.com|u1", decoded.scope)
        assertNotEquals(Session.LOCAL_SCOPE, decoded.scope)
    }

    @Test
    fun localSessionRoundTripsThroughEdgeJson() {
        val original = Session.local()
        val encoded = EdgeJson.encodeToString(Session.serializer(), original)
        val decoded = EdgeJson.decodeFromString(Session.serializer(), encoded)
        assertEquals(original, decoded)
        assertTrue(decoded.isLocal)
    }
}
