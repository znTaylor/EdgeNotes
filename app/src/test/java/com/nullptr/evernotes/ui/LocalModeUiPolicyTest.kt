package com.nullptr.evernotes.ui

import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.ui.home.resolveBatchPermanentDeleteMessage
import com.nullptr.evernotes.ui.home.resolveEmptyTrashMessage
import com.nullptr.evernotes.ui.home.resolveHomeDrawerSubtitle
import com.nullptr.evernotes.ui.home.resolveHomeMissingNotebookMessage
import com.nullptr.evernotes.ui.home.resolveSinglePermanentDeleteMessage
import com.nullptr.evernotes.ui.home.resolveDeleteTagMessage
import com.nullptr.evernotes.ui.home.shouldAllowHomeRefresh
import com.nullptr.evernotes.ui.note.ShareTab
import com.nullptr.evernotes.ui.note.resolveAttachmentProgressLabel
import com.nullptr.evernotes.ui.note.resolveImageProgressLabel
import com.nullptr.evernotes.ui.note.resolveNoteMissingMessage
import com.nullptr.evernotes.ui.note.resolveNotePermanentDeleteMessage
import com.nullptr.evernotes.ui.note.resolveResourceDeleteConfirmMessage
import com.nullptr.evernotes.ui.note.resolveShareExportUiPolicy
import com.nullptr.evernotes.ui.note.resolveVoiceProgressLabel
import com.nullptr.evernotes.ui.note.shouldRequestSyncOnNoteMutation
import com.nullptr.evernotes.ui.share.resolveShareImportImageProgress
import com.nullptr.evernotes.ui.share.resolveShareImportImagesHint
import com.nullptr.evernotes.ui.share.resolveShareImportMissingNotebookError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModeUiPolicyTest {
    private val cloudSession = Session("https://notes.example.com", "tok", AuthUser("u1", "admin"))
    private val localSession = Session.local()

    @Test
    fun localSessionHidesAllCloudOnlyNoteAndHomeEntryPoints() {
        val caps = LocalWorkspaceRules.capabilitiesFor(localSession)
        assertFalse(caps.aiAssistant)
        assertFalse(caps.aiCompanion)
        assertFalse(caps.aiTagSuggestions)
        assertFalse(caps.voiceTranscription)
        assertFalse(caps.revisions)
        assertFalse(caps.cloudTemplates)
        assertFalse(caps.publicShareLink)
        assertFalse(caps.sync)
    }

    @Test
    fun nullSessionDisablesAllCloudCapabilitiesSafely() {
        val caps = LocalWorkspaceRules.capabilitiesFor(null)
        assertFalse(caps.aiAssistant)
        assertFalse(caps.sync)
    }

    @Test
    fun cloudSessionEnablesAllCloudEntryPoints() {
        val caps = LocalWorkspaceRules.capabilitiesFor(cloudSession)
        assertTrue(caps.aiAssistant)
        assertTrue(caps.aiCompanion)
        assertTrue(caps.publicShareLink)
        assertTrue(caps.sync)
    }

    @Test
    fun homePoliciesHideNetworkAndSyncCopyInLocalMode() {
        assertFalse(shouldAllowHomeRefresh(localSession))
        assertFalse(shouldAllowHomeRefresh(null))
        assertTrue(shouldAllowHomeRefresh(cloudSession))

        assertEquals("仅保存在本机", resolveHomeDrawerSubtitle(isLocal = true, baseUrl = "local://device"))
        assertEquals("notes.example.com", resolveHomeDrawerSubtitle(isLocal = false, baseUrl = "https://notes.example.com"))

        assertEquals("还没有笔记本，请在侧边栏新建一个笔记本。", resolveHomeMissingNotebookMessage(isLocal = true))
        assertTrue(resolveHomeMissingNotebookMessage(isLocal = false).contains("同步"))

        assertFalse(resolveEmptyTrashMessage(isLocal = true).contains("需联网"))
        assertTrue(resolveEmptyTrashMessage(isLocal = false).contains("需联网"))

        assertFalse(resolveBatchPermanentDeleteMessage(isLocal = true, count = 3).contains("需联网"))
        assertTrue(resolveBatchPermanentDeleteMessage(isLocal = false, count = 3).contains("需联网"))

        assertFalse(resolveSinglePermanentDeleteMessage(isLocal = true).contains("需联网"))
        assertTrue(resolveSinglePermanentDeleteMessage(isLocal = false).contains("需联网"))

        assertFalse(resolveDeleteTagMessage(isLocal = true).contains("需联网"))
        assertFalse(resolveDeleteTagMessage(isLocal = true).contains("服务器"))
        assertTrue(resolveDeleteTagMessage(isLocal = false).contains("需联网"))
    }

    @Test
    fun notePoliciesUseLocalLabelsAndSkipSyncInLocalMode() {
        assertEquals("正在保存图片 (1/2)…", resolveImageProgressLabel(isLocal = true, isOnline = false, suffix = " (1/2)"))
        assertEquals("正在上传图片…", resolveImageProgressLabel(isLocal = false, isOnline = true, suffix = ""))
        assertEquals("正在保存离线图片…", resolveImageProgressLabel(isLocal = false, isOnline = false, suffix = ""))

        assertEquals("正在保存 report.pdf…", resolveAttachmentProgressLabel(isLocal = true, isOnline = false, filename = "report.pdf"))
        assertEquals("正在上传 report.pdf…", resolveAttachmentProgressLabel(isLocal = false, isOnline = true, filename = "report.pdf"))
        assertEquals("正在暂存 report.pdf…", resolveAttachmentProgressLabel(isLocal = false, isOnline = false, filename = "report.pdf"))

        assertEquals("正在保存录音 voice.m4a…", resolveVoiceProgressLabel(isLocal = true, isOnline = false, filename = "voice.m4a"))

        assertFalse(shouldRequestSyncOnNoteMutation(Session.LOCAL_SCOPE, localSession))
        assertFalse(shouldRequestSyncOnNoteMutation(Session.LOCAL_SCOPE, null))
        assertFalse(shouldRequestSyncOnNoteMutation(cloudSession.scope, localSession))
        assertTrue(shouldRequestSyncOnNoteMutation(cloudSession.scope, cloudSession))

        assertFalse(resolveNotePermanentDeleteMessage(isLocal = true).contains("需联网"))
        assertTrue(resolveNotePermanentDeleteMessage(isLocal = false).contains("需联网"))

        assertEquals("找不到这条笔记。", resolveNoteMissingMessage(isLocal = true))
        assertTrue(resolveNoteMissingMessage(isLocal = false).contains("同步"))

        assertFalse(resolveResourceDeleteConfirmMessage(isLocal = true).contains("云端"))
        assertTrue(resolveResourceDeleteConfirmMessage(isLocal = false).contains("云端"))
    }

    @Test
    fun shareExportAndShareImportPoliciesRespectLocalMode() {
        val localPolicy = resolveShareExportUiPolicy(localSession, memoId = "m1", contentHash = "h1")
        assertEquals("导出笔记", localPolicy.title)
        assertFalse(localPolicy.showPublicLinkTab)
        assertEquals(ShareTab.Export, localPolicy.initialTab)
        assertTrue(localPolicy.isLocalOnlyMemo)

        val cloudDraftPolicy = resolveShareExportUiPolicy(cloudSession, memoId = "local:1", contentHash = "h1")
        assertEquals("分享与导出", cloudDraftPolicy.title)
        assertTrue(cloudDraftPolicy.showPublicLinkTab)
        assertEquals(ShareTab.Export, cloudDraftPolicy.initialTab)
        assertTrue(cloudDraftPolicy.isLocalOnlyMemo)

        val cloudSyncedPolicy = resolveShareExportUiPolicy(cloudSession, memoId = "m1", contentHash = "h1")
        assertEquals("分享与导出", cloudSyncedPolicy.title)
        assertTrue(cloudSyncedPolicy.showPublicLinkTab)
        assertEquals(ShareTab.PublicLink, cloudSyncedPolicy.initialTab)
        assertFalse(cloudSyncedPolicy.isLocalOnlyMemo)

        val cloudLocalHashPolicy = resolveShareExportUiPolicy(cloudSession, memoId = "m1", contentHash = "local:abc")
        assertEquals("分享与导出", cloudLocalHashPolicy.title)
        assertTrue(cloudLocalHashPolicy.showPublicLinkTab)
        assertEquals(ShareTab.Export, cloudLocalHashPolicy.initialTab)
        assertTrue(cloudLocalHashPolicy.isLocalOnlyMemo)

        assertEquals("暂无可用笔记本，请先在首页新建笔记本", resolveShareImportMissingNotebookError(isLocal = true))
        assertTrue(resolveShareImportMissingNotebookError(isLocal = false).contains("同步"))

        assertEquals("正在保存图片 (2/5)…", resolveShareImportImageProgress(isLocal = true, isOnline = false, indexOneBased = 2, total = 5))
        assertEquals("正在上传图片 (2/5)…", resolveShareImportImageProgress(isLocal = false, isOnline = true, indexOneBased = 2, total = 5))
        assertEquals("正在暂存离线图片 (2/5)…", resolveShareImportImageProgress(isLocal = false, isOnline = false, indexOneBased = 2, total = 5))

        assertFalse(resolveShareImportImagesHint(isLocal = true, count = 2).contains("上传"))
        assertTrue(resolveShareImportImagesHint(isLocal = false, count = 2).contains("上传"))
    }
}
