package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.ApiException
import com.nullptr.evernotes.data.api.AuthSession
import com.nullptr.evernotes.data.api.LoginInput
import com.nullptr.evernotes.data.api.LoginMfaInput
import com.nullptr.evernotes.data.api.MfaChallenge
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.session.SessionStore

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
) {
    /** Checks that the URL is an EdgeEver instance before asking for credentials. */
    suspend fun checkInstance(baseUrl: String): String {
        val client = anonymousClient(baseUrl)
        val health = client.health()
        if (!health.ok) throw ApiException(0, "not_edgeever", "该地址不是可用的 EdgeEver 服务")
        return client.baseUrl.toString().trimEnd('/')
    }

    suspend fun login(baseUrl: String, username: String, password: String): LoginResult {
        val normalized = checkInstance(baseUrl)
        val client = anonymousClient(normalized)
        return try {
            val auth = client.login(LoginInput(username.trim(), password, sessions.deviceId, "zh-CN"))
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
            throw ApiException(0, "no_session", "服务器没有返回登录会话，请确认服务端版本")
        }
        if (auth.mfaRebindRequired == true) {
            throw ApiException(
                403, "mfa_rebind_required",
                "你使用了恢复码登录。请先在网页端重新绑定两步验证，再用验证码登录本应用。",
            )
        }
        val session = Session(baseUrl, token, user)
        sessions.lastBaseUrl = baseUrl
        sessions.lastUsername = username.trim()
        sessions.save(session)
        return session
    }

    /** Switches to or initializes the on-device local workspace without contacting any remote server. */
    suspend fun enterLocalMode(): Session {
        val current = sessions.session.value
        if (current != null && !current.isLocal) {
            runCatching { clientFor(current).logout() }
            clearRemoteCache()
        }
        cancelBackgroundSync()
        ensureLocalWorkspace()
        val localSession = Session.local()
        sessions.save(localSession)
        return localSession
    }

    /** Revokes the server session (best effort) and forgets it locally. Local notes stay on the device. */
    suspend fun logout() {
        val session = sessions.session.value ?: return
        if (!session.isLocal) {
            runCatching { clientFor(session).logout() }
        }
        sessions.clear()
        cancelBackgroundSync()
    }
}
