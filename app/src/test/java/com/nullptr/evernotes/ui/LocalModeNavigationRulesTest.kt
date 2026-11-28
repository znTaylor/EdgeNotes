package com.nullptr.evernotes.ui

import com.nullptr.evernotes.data.LoginStep
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.MfaChallenge
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.ui.companion.CompanionViewModel
import com.nullptr.evernotes.ui.login.CloudFormBackAction
import com.nullptr.evernotes.ui.login.LoginFormController
import com.nullptr.evernotes.ui.login.LoginFormState
import com.nullptr.evernotes.ui.login.resolveCloudFormBackAction
import com.nullptr.evernotes.ui.login.resolveCloudFormBackLabel
import com.nullptr.evernotes.ui.settings.resolveSettingsVisibility
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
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

    @Test
    fun canPopBackStackEntryRequiresMatchingCurrentEntryId() {
        assertTrue(canPopBackStackEntry("entry-1", "entry-1"))
        assertFalse(canPopBackStackEntry("entry-2", "entry-1"))
        assertFalse(canPopBackStackEntry(null, "entry-1"))
    }

    @Test
    fun cancelMfaCancelsInFlightActionAndResetsRecoveryCodeAndBusyState() = runBlocking {
        val challenge = MfaChallenge("tok_mfa", "totp")
        val controller = LoginFormController(
            scope = this,
            initialState = LoginFormState(
                step = LoginStep.CloudForm,
                mfa = "https://notes.example.com" to challenge,
                code = "ABCD-1234",
                useRecoveryCode = true,
                error = "old error",
            ),
        )
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var cancelledInBlock = false

        val tokenBefore = controller.actionToken
        val job = controller.launchAuthAction(onError = { "failed: ${it.message}" }) {
            started.complete(Unit)
            try {
                release.await()
            } catch (c: CancellationException) {
                cancelledInBlock = true
                throw c
            }
        }!!

        started.await()
        assertTrue(controller.state.busy)

        controller.cancelMfa()
        assertEquals(tokenBefore + 2, controller.actionToken)
        assertFalse(controller.state.busy)
        assertNull(controller.state.mfa)
        assertEquals("", controller.state.code)
        assertNull(controller.state.error)
        assertFalse(controller.state.useRecoveryCode)
        assertEquals(LoginStep.CloudForm, controller.state.step)

        job.join()
        assertTrue(job.isCancelled)
        assertTrue(cancelledInBlock)

        // Form remains unlocked and usable immediately after cancelling MFA.
        var nextRan = false
        val nextJob = controller.launchAuthAction(onError = { it.message ?: "err" }) {
            nextRan = true
        }!!
        nextJob.join()
        assertTrue(nextRan)
        assertFalse(controller.state.busy)
    }

    @Test
    fun backToModeChoiceCancelsInFlightActionAndResetsMfaAndRecoveryCode() = runBlocking {
        val challenge = MfaChallenge("tok_mfa", "totp")
        val controller = LoginFormController(
            scope = this,
            initialState = LoginFormState(
                step = LoginStep.CloudForm,
                mfa = "https://notes.example.com" to challenge,
                code = "123456",
                useRecoveryCode = true,
                error = "stale error",
            ),
        )
        val started = CompletableDeferred<Unit>()
        val job = controller.launchAuthAction(onError = { "late error" }) {
            started.complete(Unit)
            try {
                CompletableDeferred<Unit>().await()
            } catch (_: Throwable) {
                // Even if an underlying call swallows cancellation and throws a late exception,
                // stale actionToken must prevent error/busy state from being overwritten.
                throw IllegalStateException("late failure")
            }
        }!!

        started.await()
        controller.backToModeChoice()

        assertEquals(LoginStep.ChooseMode, controller.state.step)
        assertFalse(controller.state.busy)
        assertNull(controller.state.mfa)
        assertEquals("", controller.state.code)
        assertNull(controller.state.error)
        assertFalse(controller.state.useRecoveryCode)

        yield()
        job.join()
        assertNull(controller.state.error)
        assertFalse(controller.state.busy)
    }
}
