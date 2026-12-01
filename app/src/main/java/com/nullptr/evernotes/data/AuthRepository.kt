package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.AuthSession
import com.nullptr.evernotes.data.api.LoginInput
import com.nullptr.evernotes.data.api.LoginMfaInput
import com.nullptr.evernotes.data.api.MfaChallenge
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.session.SessionStore
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

sealed interface LoginResult {
    data class Success(val session: Session) : LoginResult
    data class NeedsMfa(val baseUrl: String, val challenge: MfaChallenge) : LoginResult
}

class AuthRepository(
    private val sessions: SessionStore,
    private val anonymousClient: (String) -> ApiClient,
    private val clientFor: (Session) -> ApiClient,
    private val ensureLocalWorkspace: suspend () -> Unit = {},
    private val cancelBackgroundSync: () -> Unit = {},
    private val clearRemoteCache: () -> Unit = {},
    private val backgroundScope: CoroutineScope? = null,
) {
    /** Checks that the URL is an EdgeEver instance before asking for credentials. */
    suspend fun checkInstance(baseUrl: String): String {
        val client = anonymousClient(baseUrl)
        val health = client.health()
        if (!health.ok) {
            throw ApiException(0, "not_edgeever", AppI18n.t("该地址不是可用的 EdgeEver 服务", "This URL is not a valid EdgeEver server"))
        }
        return client.baseUrl.toString().trimEnd('/')
    }

    suspend fun login(baseUrl: String, username: String, password: String): LoginResult {
        val normalized = checkInstance(baseUrl)
        val client = anonymousClient(normalized)
        return try {
            val auth = client.login(LoginInput(username.trim(), password, sessions.deviceId, AppI18n.apiLocale))
            LoginResult.Success(finish(normalized, auth, username))
        } catch (e: ApiException) {
            val challenge = e.mfaChallenge
            if (e.code == "mfa_required" && challenge != null) LoginResult.NeedsMfa(normalized, challenge) else throw e
        }
    }

    suspend fun completeMfa(baseUrl: String, challenge: MfaChallenge, code: String, isRecoveryCode: Boolean, username: String): Session {
        val client = anonymousClient(baseUrl)
        val input = LoginMfaInput(
            challengeToken = challenge.challengeToken,
            code = code.trim().takeUnless { isRecoveryCode },
            recoveryCode = code.trim().takeIf { isRecoveryCode },
            deviceId = sessions.deviceId,
        )
        return finish(baseUrl, client.completeMfaLogin(input), username)
    }

    private fun finish(baseUrl: String, auth: AuthSession, username: String): Session {
        val token = auth.sessionToken
        val user = auth.user
        if (token.isNullOrBlank() || user == null) {
            throw ApiException(
                0,
                "no_session",
                AppI18n.t("服务器没有返回登录会话，请确认服务端版本", "The server did not return a login session. Please check the server version."),
            )
        }
        if (auth.mfaRebindRequired == true) {
            throw ApiException(
                403,
                "mfa_rebind_required",
                AppI18n.t(
                    "你使用了恢复码登录。请先在网页端重新绑定两步验证，再用验证码登录本应用。",
                    "You signed in with a recovery code. Please rebind two-factor authentication on the web before signing in to this app with a verification code.",
                ),
            )
        }
        val session = Session(baseUrl, token, user)
        sessions.lastBaseUrl = baseUrl
        sessions.lastUsername = username.trim()
        sessions.save(session)
        return session
    }

    /** Switches to or initializes the on-device local workspace without contacting any remote server. */
    suspend fun enterLocalMode(): Session = switchToLocalSession(
        currentSession = sessions.session.value,
        cancelBackgroundSync = cancelBackgroundSync,
        ensureLocalWorkspace = ensureLocalWorkspace,
        clearRemoteCache = clearRemoteCache,
        saveSession = sessions::save,
        revokeCloudAsync = { previousCloud ->
            revokeCloudSessionAsync(previousCloud, clientFor, backgroundScope)
        },
    )

    /** Revokes the server session (best effort) and forgets it locally. Local notes stay on the device. */
    suspend fun logout() {
        performLogout(
            currentSession = sessions.session.value,
            cancelBackgroundSync = cancelBackgroundSync,
            clearSession = sessions::clear,
            revokeCloudAsync = { session ->
                revokeCloudSessionAsync(session, clientFor, backgroundScope)
            },
        )
    }

    internal companion object {
        internal suspend fun switchToLocalSession(
            currentSession: Session?,
            cancelBackgroundSync: () -> Unit,
            ensureLocalWorkspace: suspend () -> Unit,
            clearRemoteCache: () -> Unit,
            saveSession: (Session) -> Unit,
            revokeCloudAsync: (Session) -> Unit,
        ): Session {
            val previousCloud = currentSession?.takeUnless { it.isLocal }
            cancelBackgroundSync()
            ensureLocalWorkspace()
            if (previousCloud != null) {
                clearRemoteCache()
            }
            val localSession = Session.local()
            saveSession(localSession)
            if (previousCloud != null) {
                revokeCloudAsync(previousCloud)
            }
            return localSession
        }

        internal suspend fun performLogout(
            currentSession: Session?,
            cancelBackgroundSync: () -> Unit,
            clearSession: () -> Unit,
            revokeCloudAsync: (Session) -> Unit,
        ) {
            val session = currentSession ?: return
            cancelBackgroundSync()
            clearSession()
            if (!session.isLocal) {
                revokeCloudAsync(session)
            }
        }

        internal fun revokeCloudSessionAsync(
            session: Session,
            clientFor: (Session) -> ApiClient,
            scope: CoroutineScope? = null,
        ): Job {
            val fallbackJob = if (scope == null) SupervisorJob() else null
            val targetScope = scope ?: CoroutineScope(fallbackJob!! + Dispatchers.IO)
            val job = targetScope.launch {
                try {
                    clientFor(session).logout()
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                }
            }
            fallbackJob?.complete()
            return job
        }
    }
}
