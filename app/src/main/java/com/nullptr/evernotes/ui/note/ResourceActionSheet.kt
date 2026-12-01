package com.nullptr.evernotes.ui.note

import android.content.ActivityNotFoundException
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.BuildConfig
import com.nullptr.evernotes.data.ai.SpeechTranscriptionService
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernTextField
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun resolveResourceDeleteConfirmMessage(isLocal: Boolean): String =
    if (isLocal) {
        AppI18n.t(
            "该资源将从本机存储和当前笔记中删除，此操作无法撤销。",
            "This resource will be deleted from local storage and the current note. This cannot be undone.",
        )
    } else {
        AppI18n.t(
            "该资源将从云端存储和当前笔记中删除，此操作无法撤销。",
            "This resource will be deleted from cloud storage and the current note. This cannot be undone.",
        )
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResourceActionSheet(
    target: ResourceTarget,
    container: AppContainer,
    canMutate: Boolean,
    onOpenPdf: (file: File, filename: String) -> Unit,
    onPreviewImage: (source: String, alt: String) -> Unit,
    onRequestSaveAs: (file: File, suggestedName: String, mimeType: String) -> Unit,
    onRename: suspend (ResourceTarget, String) -> Unit,
    onDelete: suspend (ResourceTarget) -> Unit,
    onTranscribeAudio: (suspend (ResourceTarget, File, String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activeSession by container.sessions.session.collectAsState()
    val isLocalMode = activeSession?.isLocal == true

    var renaming by remember(target) { mutableStateOf(false) }
    var filenameInput by remember(target) { mutableStateOf(target.filename) }
    var confirmDelete by remember { mutableStateOf(false) }
    var busyMessage by remember { mutableStateOf<String?>(null) }
    var downloadFraction by remember { mutableFloatStateOf(-1f) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    suspend fun fetchPreparedFile(): Triple<File, String, File> {
        val session = container.sessions.session.value ?: error(AppI18n.t("未登录", "Not signed in"))
        val (rawFile, resolvedMime) = container.resourceCache.resolveToFile(
            client = container.clientOrNull(session),
            pendingResources = container.pendingResources,
            scope = session.scope,
            source = target.href,
            http = container.http,
        ) { downloaded, total ->
            if (total > 0L) downloadFraction = (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        }
        val finalMime = ResourceDocumentCodec.inferMimeType(target.filename, resolvedMime)
        val shareable = withContext(Dispatchers.IO) {
            container.resourceCache.prepareShareableFile(
                sourceFile = rawFile,
                resourceId = target.resourceId,
                filename = target.filename,
                mimeType = finalMime,
            )
        }
        return Triple(rawFile, finalMime, shareable)
    }

    fun runOpenAttachment(forceExternal: Boolean = false) {
        scope.launch {
            busyMessage = AppI18n.t("正在准备文件…", "Preparing file…")
            downloadFraction = -1f
            errorMessage = null
            runCatching {
                fetchPreparedFile()
            }.onSuccess { (rawFile, mime, shareable) ->
                busyMessage = null
                if (!forceExternal && ResourceDocumentCodec.isPdf(target.filename, mime)) {
                    onDismiss()
                    onOpenPdf(rawFile, target.filename)
                    return@onSuccess
                }
                val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareable)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    context.startActivity(Intent.createChooser(intent, target.filename))
                    onDismiss()
                } catch (_: ActivityNotFoundException) {
                    errorMessage = AppI18n.t(
                        "设备上没有可打开此类型文件的应用，可尝试分享或保存到设备。",
                        "No app on this device can open this file type. Try sharing or saving it instead.",
                    )
                }
            }.onFailure {
                busyMessage = null
                errorMessage = it.message ?: AppI18n.t("无法下载附件", "Unable to download attachment")
            }
        }
    }

    fun runShare() {
        scope.launch {
            busyMessage = AppI18n.t("正在准备分享…", "Preparing to share…")
            downloadFraction = -1f
            errorMessage = null
            runCatching {
                fetchPreparedFile()
            }.onSuccess { (_, mime, shareable) ->
                busyMessage = null
                val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareable)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, AppI18n.t("分享 ${target.filename}", "Share ${target.filename}")))
                onDismiss()
            }.onFailure {
                busyMessage = null
                errorMessage = it.message ?: AppI18n.t("分享失败", "Share failed")
            }
        }
    }

    fun runSave() {
        scope.launch {
            busyMessage = AppI18n.t("正在准备保存…", "Preparing to save…")
            downloadFraction = -1f
            errorMessage = null
            runCatching {
                fetchPreparedFile()
            }.onSuccess { (rawFile, mime, shareable) ->
                busyMessage = null
                if (target.kind == ResourceTarget.Kind.Image) {
                    saveImageToGallery(context, rawFile, target.filename, mime)
                    Toast.makeText(context, AppI18n.t("已保存到相册", "Saved to gallery"), Toast.LENGTH_SHORT).show()
                    onDismiss()
                } else {
                    onDismiss()
                    onRequestSaveAs(shareable, shareable.name, mime)
                }
            }.onFailure {
                busyMessage = null
                errorMessage = it.message ?: AppI18n.t("保存失败", "Save failed")
            }
        }
    }

    fun runTranscribe() {
        val handler = onTranscribeAudio ?: return
        scope.launch {
            busyMessage = AppI18n.t("正在准备转写…", "Preparing transcription…")
            downloadFraction = -1f
            errorMessage = null
            runCatching {
                val (rawFile, mime, _) = fetchPreparedFile()
                busyMessage = AppI18n.t("正在语音转文字…", "Transcribing audio…")
                handler(target, rawFile, mime)
            }.onSuccess {
                busyMessage = null
                onDismiss()
            }.onFailure {
                busyMessage = null
                errorMessage = describe(it)
            }
        }
    }

    ModalBottomSheet(onDismissRequest = { if (busyMessage == null) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Text(
                    text = if (renaming) {
                        if (target.kind == ResourceTarget.Kind.Image) tr("重命名图片", "Rename image") else tr("重命名附件", "Rename attachment")
                    } else {
                        if (target.kind == ResourceTarget.Kind.Image) tr("图片操作", "Image actions") else tr("附件操作", "Attachment actions")
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = target.filename,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (busyMessage != null) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text(busyMessage.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(6.dp))
                    if (downloadFraction >= 0f) {
                        LinearProgressIndicator(progress = { downloadFraction }, modifier = Modifier.fillMaxWidth())
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            errorMessage?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }

            if (renaming) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ModernTextField(
                        value = filenameInput,
                        onValueChange = { filenameInput = it },
                        label = tr("文件名", "Filename"),
                        singleLine = true,
                        enabled = busyMessage == null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        OutlinedButton(onClick = { renaming = false }, enabled = busyMessage == null) {
                            Text(tr("取消", "Cancel"))
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            enabled = busyMessage == null && filenameInput.trim().isNotEmpty(),
                            onClick = {
                                scope.launch {
                                    busyMessage = AppI18n.t("正在重命名…", "Renaming…")
                                    errorMessage = null
                                    runCatching { onRename(target, filenameInput.trim()) }
                                        .onSuccess {
                                            busyMessage = null
                                            onDismiss()
                                        }
                                        .onFailure {
                                            busyMessage = null
                                            errorMessage = it.message ?: AppI18n.t("重命名失败", "Failed to rename")
                                        }
                                }
                            },
                        ) { Text(tr("保存", "Save")) }
                    }
                }
            } else {
                if (target.kind == ResourceTarget.Kind.Image) {
                    ActionItem(Icons.Default.Fullscreen, tr("全屏查看", "View fullscreen"), enabled = busyMessage == null) {
                        onDismiss()
                        onPreviewImage(target.href, target.filename)
                    }
                } else {
                    ActionItem(Icons.AutoMirrored.Filled.OpenInNew, tr("打开", "Open"), enabled = busyMessage == null) {
                        runOpenAttachment(forceExternal = false)
                    }
                    if (ResourceDocumentCodec.isPdf(target.filename, null)) {
                        ActionItem(Icons.AutoMirrored.Filled.OpenInNew, tr("用其他应用打开", "Open with another app"), enabled = busyMessage == null) {
                            runOpenAttachment(forceExternal = true)
                        }
                    }
                }
                ActionItem(Icons.Default.Share, tr("分享", "Share"), enabled = busyMessage == null) { runShare() }
                ActionItem(
                    Icons.Default.Download,
                    if (target.kind == ResourceTarget.Kind.Image) tr("保存到相册", "Save to gallery") else tr("保存到设备", "Save to device"),
                    enabled = busyMessage == null,
                ) { runSave() }
                if (onTranscribeAudio != null &&
                    SpeechTranscriptionService.isTranscribableAttachment(target.filename, null)
                ) {
                    ActionItem(Icons.Default.GraphicEq, tr("语音转文字", "Transcribe audio"), enabled = busyMessage == null) {
                        runTranscribe()
                    }
                }

                if (canMutate) {
                    ActionItem(Icons.Default.Edit, tr("重命名", "Rename"), enabled = busyMessage == null) {
                        renaming = true
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    ActionItem(
                        icon = Icons.Default.Delete,
                        label = tr("删除", "Delete"),
                        enabled = busyMessage == null,
                        destructive = true,
                    ) { confirmDelete = true }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (target.kind == ResourceTarget.Kind.Image) tr("删除图片？", "Delete image?") else tr("删除附件？", "Delete attachment?")) },
            text = { Text(resolveResourceDeleteConfirmMessage(isLocalMode)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        scope.launch {
                            busyMessage = AppI18n.t("正在删除…", "Deleting…")
                            errorMessage = null
                            runCatching { onDelete(target) }
                                .onSuccess {
                                    busyMessage = null
                                    onDismiss()
                                }
                                .onFailure {
                                    busyMessage = null
                                    errorMessage = it.message ?: AppI18n.t("删除失败", "Failed to delete")
                                }
                        }
                    },
                ) { Text(tr("删除", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

@Composable
private fun ActionItem(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null, tint = tint) },
        headlineContent = { Text(label, color = tint) },
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
    )
}
