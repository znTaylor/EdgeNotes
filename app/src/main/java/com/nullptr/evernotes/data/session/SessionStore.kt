package com.nullptr.evernotes.data.session

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.nullptr.evernotes.data.api.AuthUser
import com.nullptr.evernotes.data.api.EdgeJson
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.ResolvedLanguage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
enum class SessionMode {
    Cloud,
    Local,
}

@Serializable
data class Session(
    val baseUrl: String,
    val token: String,
    val user: AuthUser,
    val mode: SessionMode = SessionMode.Cloud,
) {
    val isLocal: Boolean get() = mode == SessionMode.Local

    /** Partition key for local data: one per instance and account. */
    val scope: String
        get() = if (isLocal) LOCAL_SCOPE else "${baseUrl.lowercase()}|${user.id}"

    fun localizedDisplayName(lang: ResolvedLanguage = AppI18n.current()): String =
        if (isLocal) (if (lang.isEnglish) "Local Notes" else "本地笔记") else (user.displayName ?: user.username)

    companion object {
        const val LOCAL_BASE_URL = "local://device"
        const val LOCAL_USER_ID = "local"
        const val LOCAL_SCOPE = "$LOCAL_BASE_URL|$LOCAL_USER_ID"

        fun isLocalScope(scope: String): Boolean = scope == LOCAL_SCOPE

        fun local(): Session = Session(
            baseUrl = LOCAL_BASE_URL,
            token = "",
            user = AuthUser(
                id = LOCAL_USER_ID,
                username = LOCAL_USER_ID,
                displayName = "本地笔记",
                role = "owner",
            ),
            mode = SessionMode.Local,
        )
    }
}

/**
 * Persists the signed-in session. The whole session JSON is encrypted with an
 * AES-GCM key that lives in the Android Keystore and never leaves it.
 */
class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("edgenotes_session", Context.MODE_PRIVATE)
    private val _session = MutableStateFlow(load())
    val session: StateFlow<Session?> = _session.asStateFlow()

    /** Stable per-install id the server uses to group login sessions by device. */
    val deviceId: String
        get() = prefs.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    /** Last server URL and username, to prefill the login form. */
    var lastBaseUrl: String?
        get() = prefs.getString(KEY_LAST_URL, null)
        set(value) = prefs.edit().putString(KEY_LAST_URL, value).apply()

    var lastUsername: String?
        get() = prefs.getString(KEY_LAST_USER, null)
        set(value) = prefs.edit().putString(KEY_LAST_USER, value).apply()

    fun save(session: Session) {
        val plain = EdgeJson.encodeToString(Session.serializer(), session).toByteArray()
        prefs.edit().putString(KEY_SESSION, encrypt(plain)).commit()
        _session.value = session
    }

    fun clear() {
        prefs.edit().remove(KEY_SESSION).commit()
        _session.value = null
    }

    private fun load(): Session? {
        val stored = prefs.getString(KEY_SESSION, null) ?: return null
        return runCatching {
            EdgeJson.decodeFromString(Session.serializer(), String(decrypt(stored)))
        }.getOrElse {
            // Key lost (e.g. device restore) or data corrupt: require a new login.
            prefs.edit().remove(KEY_SESSION).apply()
            null
        }
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val out = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): ByteArray {
        val data = Base64.decode(encoded, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_SIZE))
        return cipher.doFinal(data, IV_SIZE, data.size - IV_SIZE)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "edgenotes_session_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_SIZE = 12
        const val KEY_SESSION = "session"
        const val KEY_DEVICE_ID = "device_id"
        const val KEY_LAST_URL = "last_base_url"
        const val KEY_LAST_USER = "last_username"
    }
}
