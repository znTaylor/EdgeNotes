package com.nullptr.evernotes.ui

import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.ui.companion.CompanionViewModel
import com.nullptr.evernotes.ui.login.CloudFormBackAction
import com.nullptr.evernotes.ui.login.resolveCloudFormBackAction
import com.nullptr.evernotes.ui.login.resolveCloudFormBackLabel
import com.nullptr.evernotes.ui.settings.resolveSettingsVisibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModeNavigationRulesTest {
    private val cloudSession = Session("https://notes.example.com", "tok", AuthUser("u1", "admin"))
    private val localSession = Session.local()

    @Test
    fun resolveScopeTransitionTargetResetsHomeOnAnyWorkspaceScopeSwitch() {
        assertNull(resolveScopeTransitionTarget(null, null))
        assertNull(resolveScopeTransitionTarget(Session.LOCAL_SCOPE, Session.LOCAL_SCOPE))
        assertNull(resolveScopeTransitionTarget(cloudSession.scope, cloudSession.scope))

        assertEquals(HomeRoute, resolveScopeTransitionTarget(null, Session.LOCAL_SCOPE))
        assertEquals(HomeRoute, resolveScopeTransitionTarget(null, cloudSession.scope))
        assertEquals(HomeRoute, resolveScopeTransitionTarget(Session.LOCAL_SCOPE, cloudSession.scope))
        assertEquals(HomeRoute, resolveScopeTransitionTarget(cloudSession.scope, Session.LOCAL_SCOPE))

        assertEquals(LoginRoute, resolveScopeTransitionTarget(cloudSession.scope, null))
        assertEquals(LoginRoute, resolveScopeTransitionTarget(Session.LOCAL_SCOPE, null))
    }

    @Test
    fun companionGuardsBlockLocalAndNullSessions() {
        assertTrue(shouldBlockCompanionRoute(localSession))
        assertFalse(shouldBlockCompanionRoute(cloudSession))
        assertFalse(shouldBlockCompanionRoute(null))

        assertTrue(CompanionViewModel.shouldSkipLoad(null))
        assertTrue(CompanionViewModel.shouldSkipLoad(localSession))
        assertFalse(CompanionViewModel.shouldSkipLoad(cloudSession))
    }

    @Test
    fun cloudFormBackActionHandlesDirectCloudLoginAndMfaConsistently() {
        assertEquals(
            CloudFormBackAction.BackToModeChoice,
            resolveCloudFormBackAction(directCloudLogin = false, hasMfaChallenge = false, hasNavigateBack = false),
        )
        assertEquals(
            CloudFormBackAction.CancelMfa,
            resolveCloudFormBackAction(directCloudLogin = false, hasMfaChallenge = true, hasNavigateBack = false),
        )
        assertEquals(
            CloudFormBackAction.NavigateBackToSettings,
            resolveCloudFormBackAction(directCloudLogin = true, hasMfaChallenge = false, hasNavigateBack = true),
        )
        assertEquals(
            CloudFormBackAction.CancelMfa,
            resolveCloudFormBackAction(directCloudLogin = true, hasMfaChallenge = true, hasNavigateBack = true),
        )
        assertEquals(
            CloudFormBackAction.SystemDefault,
            resolveCloudFormBackAction(directCloudLogin = true, hasMfaChallenge = false, hasNavigateBack = false),
        )

        assertEquals(
            "返回选择模式",
            resolveCloudFormBackLabel(directCloudLogin = false, hasMfaChallenge = false, hasNavigateBack = false),
        )
        assertEquals(
            "返回设置",
            resolveCloudFormBackLabel(directCloudLogin = true, hasMfaChallenge = false, hasNavigateBack = true),
        )
        assertEquals(
            "返回登录",
            resolveCloudFormBackLabel(directCloudLogin = true, hasMfaChallenge = true, hasNavigateBack = true),
        )
    }

    @Test
    fun settingsVisibilityIsolatesCloudSectionsAndDialogsFromLocalMode() {
        val local = resolveSettingsVisibility(localSession)
        assertTrue(local.showStorageModeCard)
        assertFalse(local.showCloudAccountCard)
        assertFalse(local.showSyncSection)
        assertFalse(local.showAiAssistantSection)
        assertFalse(local.showLogoutButton)
        assertFalse(local.showCloudDialogs)
        assertEquals("插入前压缩图片", local.imageCompressionTitle)

        val cloud = resolveSettingsVisibility(cloudSession)
        assertFalse(cloud.showStorageModeCard)
        assertTrue(cloud.showCloudAccountCard)
        assertTrue(cloud.showSyncSection)
        assertTrue(cloud.showAiAssistantSection)
        assertTrue(cloud.showLogoutButton)
        assertTrue(cloud.showCloudDialogs)
        assertEquals("上传前压缩图片", cloud.imageCompressionTitle)

        val empty = resolveSettingsVisibility(null)
        assertFalse(empty.showCloudDialogs)
    }
}
