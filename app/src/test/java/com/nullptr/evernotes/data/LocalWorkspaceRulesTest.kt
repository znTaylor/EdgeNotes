package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.isInbox
import com.nullptr.evernotes.data.session.Session
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalWorkspaceRulesTest {
    @Test
    fun createInboxNotebookSatisfiesIsInbox() {
        val inbox = LocalWorkspaceRules.createInboxNotebook("2026-11-28T00:00:00.000Z")
        assertEquals(LocalWorkspaceRules.LOCAL_INBOX_ID, inbox.id)
        assertEquals("等待分类", inbox.name)
        assertEquals("inbox", inbox.slug)
        assertTrue(inbox.isInbox())
    }

    @Test
    fun restoreFallsBackToInboxWhenOriginalNotebookDeleted() {
        val existing = setOf("local_inbox", "nb_1")
        assertEquals("nb_1", LocalWorkspaceRules.resolveRestoreNotebookId("nb_1", existing))
        assertEquals("local_inbox", LocalWorkspaceRules.resolveRestoreNotebookId("nb_deleted", existing))
        assertEquals("local_inbox", LocalWorkspaceRules.resolveRestoreNotebookId("", existing))
        assertEquals(
            "custom_inbox",
            LocalWorkspaceRules.resolveRestoreNotebookId("nb_deleted", existing, fallbackInboxId = "custom_inbox"),
        )
        assertEquals(
            "nb_1",
            LocalWorkspaceRules.resolveRestoreNotebookId("nb_1", existing, fallbackInboxId = "custom_inbox"),
        )
    }

    @Test
    fun renameAndRemoveTagsAreCaseInsensitiveAndDeduplicated() {
        assertEquals(
            listOf("project", "daily"),
            LocalWorkspaceRules.renameTagInList(listOf("work", "Project", "daily"), "Work", "project"),
        )
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("daily"), "Work", "project"))
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("work", "daily"), "Work", ""))
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("work", "daily"), "Work", "   "))
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("work", "daily"), "Work", "#"))
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("work", "daily"), "Work", " ## "))
        assertNull(LocalWorkspaceRules.renameTagInList(listOf("work", "daily"), "   ", "project"))

        assertEquals(
            listOf("daily"),
            LocalWorkspaceRules.removeTagFromList(listOf("Work", "daily"), "work"),
        )
        assertNull(LocalWorkspaceRules.removeTagFromList(listOf("daily"), "work"))
    }

    @Test
    fun resolveInitialLoginStepRoutesLaunchAndReconnectCorrectly() {
        assertEquals(LoginStep.ChooseMode, LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = false, directCloudLogin = false))
        assertEquals(LoginStep.CloudForm, LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = true, directCloudLogin = false))
        assertEquals(LoginStep.CloudForm, LocalWorkspaceRules.resolveInitialLoginStep(hasSessionEndedReason = false, directCloudLogin = true))
    }

    @Test
    fun capabilitiesDisableCloudFeaturesInLocalModeOnly() {
        val localCaps = LocalWorkspaceRules.capabilitiesFor(Session.local())
        assertFalse(localCaps.sync)
        assertFalse(localCaps.aiAssistant)
        assertFalse(localCaps.aiCompanion)
        assertFalse(localCaps.aiTagSuggestions)
        assertFalse(localCaps.voiceTranscription)
        assertFalse(localCaps.revisions)
        assertFalse(localCaps.cloudTemplates)
        assertFalse(localCaps.publicShareLink)

        val cloud = Session("https://notes.example.com", "tok", AuthUser("u1", "admin"))
        val cloudCaps = LocalWorkspaceRules.capabilitiesFor(cloud)
        assertTrue(cloudCaps.sync)
        assertTrue(cloudCaps.aiAssistant)
        assertTrue(cloudCaps.aiCompanion)
        assertTrue(cloudCaps.aiTagSuggestions)
        assertTrue(cloudCaps.voiceTranscription)
        assertTrue(cloudCaps.revisions)
        assertTrue(cloudCaps.cloudTemplates)
        assertTrue(cloudCaps.publicShareLink)
    }
}
