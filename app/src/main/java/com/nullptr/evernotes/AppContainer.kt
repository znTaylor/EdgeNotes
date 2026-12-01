package com.nullptr.evernotes

import android.content.Context
import com.nullptr.evernotes.data.AuthRepository
import com.nullptr.evernotes.data.NotesRepository
import com.nullptr.evernotes.data.ai.AiService
import com.nullptr.evernotes.data.ai.CompanionService
import com.nullptr.evernotes.data.ai.SpeechTranscriptionService
import com.nullptr.evernotes.data.api.ApiClient
import com.nullptr.evernotes.data.api.SessionFailureListener
import com.nullptr.evernotes.data.db.AppDatabase
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.session.SessionStore
import com.nullptr.evernotes.data.share.PendingSharePayload
import com.nullptr.evernotes.data.share.ShareIntentParser
import com.nullptr.evernotes.data.sync.LocalStore
import com.nullptr.evernotes.data.sync.OutboxStore
import com.nullptr.evernotes.data.sync.PendingResourceStore
import com.nullptr.evernotes.data.sync.SyncCoordinator
import com.nullptr.evernotes.data.sync.SyncWorker
import com.nullptr.evernotes.editor.ResourceCache
import com.nullptr.evernotes.i18n.AppI18n
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Manual dependency container, created once by [EdgeNotesApp]. */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "EdgeNotes/${BuildConfig.VERSION_NAME} (Android ${android.os.Build.VERSION.RELEASE})")
                    .build(),
            )
        }
        .build()

    val db: AppDatabase = AppDatabase.create(appContext)
    val sessions = SessionStore(appContext)
    private val local = LocalStore(db)
    private val outbox = OutboxStore(db)
    val resourceCache = ResourceCache(appContext)
    val pendingResources = PendingResourceStore(appContext, db)
    val uiPreferences = com.nullptr.evernotes.data.UiPreferences(appContext)
    val noteFonts = com.nullptr.evernotes.ui.theme.NoteFonts(appContext)

    /** Set when the server ended the session, so the UI can explain why it returned to login. */
    private val _sessionEndedReason = MutableStateFlow<String?>(null)
    val sessionEndedReason: StateFlow<String?> = _sessionEndedReason.asStateFlow()
    fun consumeSessionEndedReason() { _sessionEndedReason.value = null }

    /** Shared content arriving from another Android app via ACTION_SEND / ACTION_SEND_MULTIPLE. */
    private val _pendingShare = MutableStateFlow<PendingSharePayload?>(null)
    val pendingShare: StateFlow<PendingSharePayload?> = _pendingShare.asStateFlow()

    fun submitShare(payload: PendingSharePayload) {
        val previous = _pendingShare.value
        _pendingShare.value = payload
        if (previous != null && previous.id != payload.id) {
            appScope.launch(Dispatchers.IO) { ShareIntentParser.cleanupPayload(previous) }
        }
    }

    fun clearShare(id: String, deleteFiles: Boolean = true) {
        val current = _pendingShare.value ?: return
        if (current.id != id) return
        _pendingShare.value = null
        if (deleteFiles) {
            appScope.launch(Dispatchers.IO) { ShareIntentParser.cleanupPayload(current) }
        }
    }

    private val failureListener = object : SessionFailureListener {
        override fun onUnauthorized() = endSession(
            AppI18n.t(
                "登录已失效，请重新登录。未同步的修改仍保存在本机。",
                "Session expired. Please sign in again. Unsynced changes remain saved on this device.",
            ),
        )
        override fun onMfaRebindRequired() = endSession(
            AppI18n.t(
                "需要在网页端重新绑定两步验证后再登录。",
                "Two-factor authentication must be rebound on the web before signing in again.",
            ),
        )
    }

    private fun endSession(reason: String) {
        val current = sessions.session.value
        if (current == null || current.isLocal) return
        sessions.clear()
        _sessionEndedReason.value = reason
    }

    fun clientFor(session: Session): ApiClient = createCloudClient(session, http, failureListener)
    fun clientOrNull(session: Session): ApiClient? = if (session.isLocal) null else clientFor(session)
    private fun anonymousClient(baseUrl: String) = ApiClient(baseUrl, null, http)

    val sync = SyncCoordinator(
        sessions = sessions,
        local = local,
        outbox = outbox,
        pendingResources = pendingResources,
        resourceCache = resourceCache,
        clientFor = ::clientFor,
        appScope = appScope,
        scheduleBackgroundRetry = { SyncWorker.schedule(appContext) },
    )

    val notes = NotesRepository(db, local, outbox, pendingResources, resourceCache, sync, ::clientFor)
    val auth = AuthRepository(
        sessions = sessions,
        anonymousClient = ::anonymousClient,
        clientFor = ::clientFor,
        ensureLocalWorkspace = { notes.ensureLocalInbox() },
        cancelBackgroundSync = { SyncWorker.cancel(appContext) },
        clearRemoteCache = { resourceCache.clear() },
        backgroundScope = appScope,
    )
    val ai = AiService(http, ::clientFor)
    val aiSkills = com.nullptr.evernotes.data.ai.AiSkillsStore(appContext)
    val companion = CompanionService(http, ::clientFor) { sync.requestSync(300) }
    val speech = SpeechTranscriptionService(http, ::clientFor)

    suspend fun onStartup() {
        outbox.resetStaleSyncing()
        pendingResources.resetStaleUploading()
        ShareIntentParser.cleanupAllStale(appContext)
        if (sessions.session.value?.isLocal == true) {
            SyncWorker.cancel(appContext)
            notes.ensureLocalInbox()
        }
    }

    init {
        // Load the chosen note font now and whenever the setting changes.
        appScope.launch { noteFonts.selected.collect { runCatching { noteFonts.prepare() } } }
    }

    internal companion object {
        fun createCloudClient(
            session: Session,
            http: OkHttpClient,
            failureListener: SessionFailureListener? = null,
        ): ApiClient {
            check(!session.isLocal) { AppI18n.t("本地模式不连接远程服务器", "Local mode does not connect to a remote server") }
            return ApiClient(session.baseUrl, session.token, http, failureListener)
        }
    }
}
