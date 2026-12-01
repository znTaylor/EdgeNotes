package com.nullptr.evernotes.data

import com.nullptr.evernotes.data.api.Notebook
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.ResolvedLanguage

enum class LoginStep {
    ChooseMode,
    CloudForm,
}

data class WorkspaceCapabilities(
    val sync: Boolean,
    val aiAssistant: Boolean,
    val aiCompanion: Boolean,
    val aiTagSuggestions: Boolean,
    val voiceTranscription: Boolean,
    val revisions: Boolean,
    val cloudTemplates: Boolean,
    val publicShareLink: Boolean,
)

/**
 * Pure Kotlin workspace rules shared across local-mode repository, UI, and tests.
 */
object LocalWorkspaceRules {
    const val LOCAL_INBOX_ID = "local_inbox"
    const val LOCAL_INBOX_NAME = "等待分类"
    const val LOCAL_INBOX_SLUG = "inbox"

    fun createInboxNotebook(now: String): Notebook = Notebook(
        id = LOCAL_INBOX_ID,
        name = LOCAL_INBOX_NAME,
        slug = LOCAL_INBOX_SLUG,
        sortOrder = 0L,
        memoCount = 0,
        createdAt = now,
        updatedAt = now,
    )

    fun displayNotebookName(nb: Notebook, lang: ResolvedLanguage = AppI18n.current()): String =
        if (lang.isEnglish && (nb.id == LOCAL_INBOX_ID || (nb.slug == LOCAL_INBOX_SLUG && nb.name == LOCAL_INBOX_NAME))) {
            "Uncategorized"
        } else {
            nb.name
        }

    fun resolveRestoreNotebookId(
        originalNotebookId: String,
        existingNotebookIds: Set<String>,
        fallbackInboxId: String = LOCAL_INBOX_ID,
    ): String = if (originalNotebookId.isNotBlank() && originalNotebookId in existingNotebookIds) {
        originalNotebookId
    } else {
        fallbackInboxId
    }

    fun renameTagInList(tags: List<String>, oldTag: String, newTag: String): List<String>? {
        val normalizedNew = MemoTags.normalize(listOf(newTag))
        if (oldTag.isBlank() || normalizedNew.isEmpty()) return null
        val replacement = normalizedNew.first()
        var matched = false
        val mapped = tags.map { tag ->
            if (MemoTags.hasExactTag(listOf(tag), oldTag)) {
                matched = true
                replacement
            } else {
                tag
            }
        }
        if (!matched) return null
        return MemoTags.normalize(mapped)
    }

    fun removeTagFromList(tags: List<String>, targetTag: String): List<String>? {
        if (targetTag.isBlank()) return null
        val filtered = tags.filterNot { MemoTags.hasExactTag(listOf(it), targetTag) }
        return if (filtered.size == tags.size) null else filtered
    }

    fun resolveInitialLoginStep(hasSessionEndedReason: Boolean, directCloudLogin: Boolean): LoginStep =
        if (hasSessionEndedReason || directCloudLogin) LoginStep.CloudForm else LoginStep.ChooseMode

    fun capabilitiesFor(session: Session?): WorkspaceCapabilities {
        val isCloud = session != null && !session.isLocal
        return WorkspaceCapabilities(
            sync = isCloud,
            aiAssistant = isCloud,
            aiCompanion = isCloud,
            aiTagSuggestions = isCloud,
            voiceTranscription = isCloud,
            revisions = isCloud,
            cloudTemplates = isCloud,
            publicShareLink = isCloud,
        )
    }
}
