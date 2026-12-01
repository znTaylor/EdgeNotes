package com.nullptr.evernotes.ui.note

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.nullptr.evernotes.ui.common.ModernTextField
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.BuildConfig
import com.nullptr.evernotes.data.LocalWorkspaceRules
import com.nullptr.evernotes.data.api.MemoDetail
import com.nullptr.evernotes.data.api.MemoShare
import com.nullptr.evernotes.data.api.ShareSlugValidator
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.editor.ImageExportBuffer
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

internal enum class ShareTab {
    PublicLink,
    Export,
    ;

    @Composable
    fun localizedLabel(): String = when (this) {
        PublicLink -> tr("公开链接", "Public Link")
        Export -> tr("长图 / 导出", "Image / Export")
    }
}

internal data class ShareExportUiPolicy(
    val title: String,
    val showPublicLinkTab: Boolean,
    val initialTab: ShareTab,
    val isLocalOnlyMemo: Boolean,
)

internal fun resolveShareExportUiPolicy(
    session: Session,
    memoId: String,
    contentHash: String,
): ShareExportUiPolicy {
    val canPublicLink = LocalWorkspaceRules.capabilitiesFor(session).publicShareLink
    val isLocalOnly = !canPublicLink || memoId.startsWith("local:") || contentHash.startsWith("local:")
    return ShareExportUiPolicy(
        title = if (canPublicLink) AppI18n.t("分享与导出", "Share & Export") else AppI18n.t("导出笔记", "Export Note"),
        showPublicLinkTab = canPublicLink,
        initialTab = if (isLocalOnly) ShareTab.Export else ShareTab.PublicLink,
        isLocalOnlyMemo = isLocalOnly,
    )
}

enum class ExportImageIntent { Share, Save }

private val IMAGE_THEME_IDS = listOf(
    "glass",
    "book",
    "memo",
    "quote",
    "bento",
    "handwritten",
    "frame",
    "code",
    "black-sun",
)

private val FONT_SIZE_IDS = listOf("sm", "md", "lg")
private val CARD_WIDTH_IDS = listOf("compact", "standard", "wide")

@Composable
private fun imageThemeLabel(id: String): String = when (id) {
    "glass" -> tr("毛玻璃", "Glass")
    "book" -> tr("书页", "Book")
    "memo" -> tr("便签", "Memo")
    "quote" -> tr("语录", "Quote")
    "bento" -> tr("网格", "Bento")
    "handwritten" -> tr("手写", "Handwritten")
    "frame" -> tr("画框", "Frame")
    "code" -> tr("代码", "Code")
    "black-sun" -> tr("黑日", "Black Sun")
    else -> id
}

@Composable
private fun fontSizeLabel(id: String): String = when (id) {
    "sm" -> tr("小", "Small")
    "lg" -> tr("大", "Large")
    else -> tr("中", "Medium")
}

@Composable
private fun cardWidthLabel(id: String): String = when (id) {
    "compact" -> tr("窄", "Compact")
    "wide" -> tr("宽", "Wide")
    else -> tr("标准", "Standard")
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ShareAndExportSheet(
    container: AppContainer,
    session: Session,
    memo: MemoDetail,
    notebookName: String,
    markdownForExport: String,
    canExportLongImage: Boolean,
    exportingImage: Boolean,
    exportedImageResult: ImageExportBuffer.Result?,
    pendingImageIntent: ExportImageIntent,
    onConsumeExportResult: () -> Unit,
    onRequestExportImage: (requestJson: JsonObject, intent: ExportImageIntent) -> Unit,
    onRequestSaveImage: (file: File, suggestedName: String, mimeType: String) -> Unit,
    onRequestSaveMarkdown: (suggestedName: String, markdown: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val appLang = LocalAppLanguage.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val policy = remember(session, memo.id, memo.contentHash, appLang) {
        resolveShareExportUiPolicy(session, memo.id, memo.contentHash)
    }
    val api = remember(session) { container.clientOrNull(session) }
    val isLocalOnly = policy.isLocalOnlyMemo

    var tab by remember(session, memo.id) { mutableStateOf(policy.initialTab) }

    // Public Link state
    var loadingShare by remember(memo.id, isLocalOnly) { mutableStateOf(!isLocalOnly && api != null) }
    var mutatingShare by remember { mutableStateOf(false) }
    var share by remember(memo.id) { mutableStateOf<MemoShare?>(null) }
    var shareError by remember { mutableStateOf<String?>(null) }
    var slugInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var reloadNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(memo.id, isLocalOnly, api, reloadNonce) {
        val client = api
        if (isLocalOnly || client == null) {
            loadingShare = false
            return@LaunchedEffect
        }
        loadingShare = true
        shareError = null
        runCatching { client.getMemoShare(memo.id) }
            .onSuccess { fetched ->
                share = fetched
                slugInput = fetched?.slug.orEmpty()
            }
            .onFailure { shareError = describe(it) }
        loadingShare = false
    }

    // Export long image state
    var imgTheme by remember { mutableStateOf("glass") }
    var imgFormat by remember { mutableStateOf("png") }
    var imgFontSize by remember { mutableStateOf("md") }
    var imgWidth by remember { mutableStateOf("standard") }
    var imgShowTitle by remember { mutableStateOf(true) }
    var imgShowNotebook by remember { mutableStateOf(true) }
    var imgShowTags by remember { mutableStateOf(true) }
    var imgShowUpdatedAt by remember { mutableStateOf(true) }
    var imgShowBranding by remember { mutableStateOf(true) }

    // Handle completed exported image chunks
    LaunchedEffect(exportedImageResult) {
        val res = exportedImageResult ?: return@LaunchedEffect
        onConsumeExportResult()
        when (res) {
            is ImageExportBuffer.Result.Error -> {
                Toast.makeText(
                    context,
                    AppI18n.t("长图导出失败：${res.message}", "Image export failed: ${res.message}"),
                    Toast.LENGTH_LONG,
                ).show()
            }
            is ImageExportBuffer.Result.Complete -> {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.cacheDir, "shared_resources").apply { mkdirs() }
                    val safe = ResourceDocumentCodec.sanitizeFilename(res.filename).ifEmpty { "edgenote.${imgFormat}" }
                    File(dir, safe).apply { writeBytes(res.bytes) }
                }
                if (res.failedImages > 0) {
                    Toast.makeText(
                        context,
                        AppI18n.t(
                            "有 ${res.failedImages} 张图片未能渲染进长图",
                            "${res.failedImages} image(s) failed to render in the exported image",
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                if (pendingImageIntent == ExportImageIntent.Share) {
                    val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = res.mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(intent, AppI18n.t("分享长图", "Share image")))
                } else {
                    onRequestSaveImage(file, file.name, res.mimeType)
                }
            }
        }
    }

    fun copyToClipboard(label: String, text: String, toastMessage: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
    }

    fun patchShare(patch: JsonObject) {
        val client = api ?: return
        mutatingShare = true
        shareError = null
        scope.launch {
            runCatching { client.updateMemoShare(memo.id, patch) }
                .onSuccess { updated ->
                    share = updated
                    slugInput = updated.slug.orEmpty()
                    passwordInput = ""
                }
                .onFailure { shareError = describe(it) }
            mutatingShare = false
        }
    }

    fun triggerImageExport(intent: ExportImageIntent, fallbackTitle: String) {
        val reqId = UUID.randomUUID().toString()
        val noteTitle = memo.title?.trim().takeUnless { it.isNullOrEmpty() } ?: fallbackTitle
        val formattedTime = runCatching {
            val instant = Instant.parse(memo.updatedAt)
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                .withZone(java.time.ZoneId.systemDefault())
                .format(instant)
        }.getOrDefault(memo.updatedAt)

        val request = buildJsonObject {
            put("requestId", reqId)
            put("format", imgFormat)
            put("title", noteTitle)
            put("fallbackTitle", fallbackTitle)
            put("notebook", if (imgShowNotebook) notebookName else "")
            put(
                "tags",
                buildJsonArray {
                    if (imgShowTags) {
                        memo.tags.forEach { add(it) }
                    }
                },
            )
            put("updatedAt", if (imgShowUpdatedAt) formattedTime else "")
            put("theme", imgTheme)
            put("fontStyle", "auto")
            put("fontSize", imgFontSize)
            put("cardWidth", imgWidth)
            put("showTitle", imgShowTitle)
            put("showNotebook", imgShowNotebook)
            put("showTags", imgShowTags)
            put("showUpdatedAt", imgShowUpdatedAt)
            put("branding", imgShowBranding)
        }
        onRequestExportImage(request, intent)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 640.dp)
                .imePadding()
                .padding(bottom = 16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (policy.showPublicLinkTab) tr("分享与导出", "Share & Export") else tr("导出笔记", "Export Note"),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (policy.showPublicLinkTab) {
                    SingleChoiceSegmentedButtonRow {
                        ShareTab.entries.forEachIndexed { idx, item ->
                            SegmentedButton(
                                selected = tab == item,
                                onClick = { tab = item },
                                shape = SegmentedButtonDefaults.itemShape(idx, ShareTab.entries.size),
                                label = { Text(item.localizedLabel()) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(Modifier.padding(top = 6.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (policy.showPublicLinkTab && tab == ShareTab.PublicLink) {
                    when {
                        isLocalOnly -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                tonalElevation = 1.dp,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = tr(
                                        "本地草稿尚未同步到服务器，同步后即可生成公开分享链接。你仍可以先切换到「长图 / 导出」导出图片或 Markdown。",
                                        "Local drafts must be synced before creating a public share link. You can still switch to \"Image / Export\" to export an image or Markdown.",
                                    ),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        loadingShare -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 20.dp),
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(tr("正在获取分享状态…", "Loading share status…"))
                            }
                        }
                        else -> {
                            shareError?.let { err ->
                                Text(
                                    text = err,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            val current = share
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(tr("开启公开访问链接", "Public link"), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (current != null) tr("任何人可通过下方链接访问此笔记", "Anyone with the link below can view this note")
                                        else tr("关闭状态：仅自己登录后可见", "Off: only visible to you when signed in"),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Switch(
                                    checked = current != null,
                                    enabled = !mutatingShare,
                                    onCheckedChange = { enable ->
                                        val client = api ?: return@Switch
                                        mutatingShare = true
                                        shareError = null
                                        scope.launch {
                                            if (enable) {
                                                runCatching { client.createMemoShare(memo.id) }
                                                    .onSuccess {
                                                        share = it
                                                        slugInput = it.slug.orEmpty()
                                                    }
                                                    .onFailure { shareError = describe(it) }
                                            } else {
                                                runCatching { client.revokeMemoShare(memo.id) }
                                                    .onSuccess {
                                                        share = null
                                                        slugInput = ""
                                                        passwordInput = ""
                                                    }
                                                    .onFailure { shareError = describe(it) }
                                            }
                                            mutatingShare = false
                                        }
                                    },
                                )
                            }

                            if (current != null) {
                                val publicUrl = current.publicUrl(session.baseUrl)
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SelectionContainer {
                                            Text(
                                                text = publicUrl,
                                                style = MaterialTheme.typography.bodySmall,
                                                fontFamily = FontFamily.Monospace,
                                            )
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            val viewsText = tr("浏览 ${current.viewCount} 次", "${current.viewCount} views")
                                            val expirySuffix = when {
                                                current.expired -> tr(" · 已过期", " · Expired")
                                                current.expiresAt != null -> {
                                                    val rel = formatRelative(current.expiresAt, lang = appLang)
                                                    tr(" · 有效期至 $rel", " · Expires $rel")
                                                }
                                                else -> ""
                                            }
                                            Text(
                                                text = viewsText + expirySuffix,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f),
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    copyToClipboard(
                                                        label = AppI18n.t("分享链接", "Share link"),
                                                        text = publicUrl,
                                                        toastMessage = AppI18n.t("已复制分享链接", "Share link copied"),
                                                    )
                                                },
                                            ) {
                                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(tr("复制", "Copy"))
                                            }
                                            Button(
                                                onClick = {
                                                    val noteTitle = displayTitle(memo.title, appLang)
                                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/plain"
                                                        putExtra(Intent.EXTRA_SUBJECT, noteTitle)
                                                        putExtra(Intent.EXTRA_TEXT, "$noteTitle\n$publicUrl")
                                                    }
                                                    context.startActivity(Intent.createChooser(intent, AppI18n.t("分享链接", "Share link")))
                                                },
                                            ) {
                                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(tr("分享", "Share"))
                                            }
                                        }
                                    }
                                }

                                // Password protection
                                HorizontalDivider()
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(tr("密码访问保护", "Password protection"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            if (current.passwordProtected) {
                                                current.password?.let { tr("访问密码：$it", "Password: $it") }
                                                    ?: tr("已设置访问密码", "Password set")
                                            } else {
                                                tr("关闭后无需密码即可浏览", "Off: anyone with the link can view without a password")
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    current.password?.let { pwd ->
                                        IconButton(
                                            onClick = {
                                                copyToClipboard(
                                                    label = AppI18n.t("访问密码", "Access password"),
                                                    text = pwd,
                                                    toastMessage = AppI18n.t("已复制访问密码", "Password copied"),
                                                )
                                            },
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = tr("复制密码", "Copy password"), modifier = Modifier.size(18.dp))
                                        }
                                    }
                                    Switch(
                                        checked = current.passwordProtected,
                                        enabled = !mutatingShare,
                                        onCheckedChange = { want ->
                                            patchShare(buildJsonObject { put("passwordProtected", want) })
                                        },
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    ModernTextField(
                                        value = passwordInput,
                                        onValueChange = { passwordInput = it },
                                        label = tr("自定义密码（4-64位，留空可随机生成）", "Custom password (4-64 chars, blank for random)"),
                                        singleLine = true,
                                        enabled = !mutatingShare,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        enabled = !mutatingShare && (passwordInput.isBlank() || passwordInput.trim().length >= 4),
                                        onClick = {
                                            val customPwd = passwordInput.trim()
                                            patchShare(
                                                buildJsonObject {
                                                    put("passwordProtected", true)
                                                    if (customPwd.isNotEmpty()) put("password", customPwd)
                                                },
                                            )
                                        },
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (passwordInput.isBlank()) tr("换密码", "Rotate") else tr("设密码", "Set"))
                                    }
                                }

                                // Custom slug
                                val cleanSlug = ShareSlugValidator.normalize(slugInput)
                                val slugValid = cleanSlug.isEmpty() || ShareSlugValidator.isValid(cleanSlug)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    ModernTextField(
                                        value = slugInput,
                                        onValueChange = { slugInput = it },
                                        label = tr("自定义短链（/share/xxx）", "Custom link (/share/xxx)"),
                                        supportingText = if (!slugValid) {
                                            tr("需 3-40 位小写字母/数字/连字符，不能包含 --", "3-40 lowercase letters, digits, or hyphens; cannot contain --")
                                        } else null,
                                        isError = !slugValid,
                                        singleLine = true,
                                        enabled = !mutatingShare,
                                        modifier = Modifier.weight(1f),
                                    )
                                    OutlinedButton(
                                        enabled = !mutatingShare && slugValid && cleanSlug != current.slug.orEmpty(),
                                        onClick = {
                                            patchShare(
                                                buildJsonObject {
                                                    if (cleanSlug.isEmpty()) put("slug", JsonNull)
                                                    else put("slug", cleanSlug)
                                                },
                                            )
                                        },
                                    ) {
                                        Icon(Icons.Default.Link, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(if (cleanSlug.isEmpty()) tr("清除", "Clear") else tr("保存", "Save"))
                                    }
                                }

                                // Expiry chips
                                Text(tr("链接有效期", "Link expiration"), style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val nowUtc = OffsetDateTime.now(ZoneOffset.UTC)
                                    FilterChip(
                                        selected = current.expiresAt == null,
                                        enabled = !mutatingShare,
                                        onClick = { patchShare(buildJsonObject { put("expiresAt", JsonNull) }) },
                                        label = { Text(tr("永不过期", "Never expires")) },
                                    )
                                    listOf(
                                        tr("24 小时", "24 hours") to 1L,
                                        tr("7 天", "7 days") to 7L,
                                        tr("30 天", "30 days") to 30L,
                                    ).forEach { (label, days) ->
                                        AssistChipCompat(
                                            enabled = !mutatingShare,
                                            label = label,
                                            onClick = {
                                                val iso = nowUtc.plusDays(days)
                                                    .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                                                patchShare(buildJsonObject { put("expiresAt", iso) })
                                            },
                                        )
                                    }
                                }

                                // Display options
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(tr("公开页显示更新时间", "Show updated time on public page"), modifier = Modifier.weight(1f))
                                    Switch(
                                        checked = current.showUpdatedAt,
                                        enabled = !mutatingShare,
                                        onCheckedChange = { patchShare(buildJsonObject { put("showUpdatedAt", it) }) },
                                    )
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(tr("公开页显示 EdgeEver 品牌", "Show EdgeEver branding on public page"), modifier = Modifier.weight(1f))
                                    Switch(
                                        checked = current.showBranding,
                                        enabled = !mutatingShare,
                                        onCheckedChange = { patchShare(buildJsonObject { put("showBranding", it) }) },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Long image export + Markdown export
                    val fallbackTitle = tr("无标题笔记", "Untitled Note")
                    Text(tr("长图风格", "Card style"), style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for (id in IMAGE_THEME_IDS) {
                            FilterChip(
                                selected = imgTheme == id,
                                enabled = !exportingImage,
                                onClick = { imgTheme = id },
                                label = { Text(imageThemeLabel(id)) },
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(tr("格式", "Format"), style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = imgFormat == "png",
                                    enabled = !exportingImage,
                                    onClick = { imgFormat = "png" },
                                    label = { Text("PNG") },
                                )
                                FilterChip(
                                    selected = imgFormat == "jpeg",
                                    enabled = !exportingImage,
                                    onClick = { imgFormat = "jpeg" },
                                    label = { Text("JPEG") },
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(tr("字号", "Font size"), style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (id in FONT_SIZE_IDS) {
                                    FilterChip(
                                        selected = imgFontSize == id,
                                        enabled = !exportingImage,
                                        onClick = { imgFontSize = id },
                                        label = { Text(fontSizeLabel(id)) },
                                    )
                                }
                            }
                        }
                    }

                    Text(tr("卡片宽度", "Card width"), style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (id in CARD_WIDTH_IDS) {
                            FilterChip(
                                selected = imgWidth == id,
                                enabled = !exportingImage,
                                onClick = { imgWidth = id },
                                label = { Text(cardWidthLabel(id)) },
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(selected = imgShowTitle, onClick = { imgShowTitle = !imgShowTitle }, label = { Text(tr("显示标题", "Title")) })
                        FilterChip(selected = imgShowNotebook, onClick = { imgShowNotebook = !imgShowNotebook }, label = { Text(tr("显示笔记本", "Notebook")) })
                        FilterChip(selected = imgShowTags, onClick = { imgShowTags = !imgShowTags }, label = { Text(tr("显示标签", "Tags")) })
                        FilterChip(selected = imgShowUpdatedAt, onClick = { imgShowUpdatedAt = !imgShowUpdatedAt }, label = { Text(tr("显示日期", "Date")) })
                        FilterChip(selected = imgShowBranding, onClick = { imgShowBranding = !imgShowBranding }, label = { Text(tr("水印署名", "Branding")) })
                    }

                    if (!canExportLongImage) {
                        Text(
                            text = tr(
                                "提示：请先退出编辑模式，在阅读视图下即可生成并导出排版长图。",
                                "Tip: Exit edit mode to generate and export a formatted image from reading view.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = canExportLongImage && !exportingImage,
                            onClick = { triggerImageExport(ExportImageIntent.Share, fallbackTitle) },
                            modifier = Modifier.weight(1f),
                        ) {
                            if (exportingImage && pendingImageIntent == ExportImageIntent.Share) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(tr("生成长图并分享", "Export & Share Image"))
                        }
                        OutlinedButton(
                            enabled = canExportLongImage && !exportingImage,
                            onClick = { triggerImageExport(ExportImageIntent.Save, fallbackTitle) },
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr("保存图片", "Save image"))
                        }
                    }

                    HorizontalDivider()
                    Text(tr("Markdown 导出", "Markdown Export"), style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = {
                                val text = buildString {
                                    val t = memo.title?.trim().orEmpty()
                                    if (t.isNotEmpty()) append("# $t\n\n")
                                    append(markdownForExport)
                                }
                                val intent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, displayTitle(memo.title, appLang))
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(intent, AppI18n.t("分享 Markdown", "Share Markdown")))
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("分享文本", "Share text"))
                        }
                        OutlinedButton(
                            onClick = {
                                val baseName = ResourceDocumentCodec.sanitizeFilename(
                                    memo.title?.trim().takeUnless { it.isNullOrEmpty() } ?: "edgenote",
                                )
                                val content = buildString {
                                    val t = memo.title?.trim().orEmpty()
                                    if (t.isNotEmpty()) append("# $t\n\n")
                                    append(markdownForExport)
                                }
                                onRequestSaveMarkdown("$baseName.md", content)
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(tr("保存 .md 文件", "Save .md file"))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AssistChipCompat(
    enabled: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    androidx.compose.material3.AssistChip(
        enabled = enabled,
        onClick = onClick,
        label = { Text(label) },
    )
}
