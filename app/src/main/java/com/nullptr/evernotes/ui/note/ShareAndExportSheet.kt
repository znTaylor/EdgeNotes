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

internal enum class ShareTab(val label: String) {
    PublicLink("公开链接"),
    Export("长图 / 导出"),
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
        title = if (canPublicLink) "分享与导出" else "导出笔记",
        showPublicLinkTab = canPublicLink,
        initialTab = if (isLocalOnly) ShareTab.Export else ShareTab.PublicLink,
        isLocalOnlyMemo = isLocalOnly,
    )
}

enum class ExportImageIntent { Share, Save }

private val IMAGE_THEMES = listOf(
    "glass" to "毛玻璃",
    "book" to "书页",
    "memo" to "便签",
    "quote" to "语录",
    "bento" to "网格",
    "handwritten" to "手写",
    "frame" to "画框",
    "code" to "代码",
    "black-sun" to "黑日",
)

private val FONT_SIZES = listOf("sm" to "小", "md" to "中", "lg" to "大")
private val CARD_WIDTHS = listOf("compact" to "窄", "standard" to "标准", "wide" to "宽")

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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val policy = remember(session, memo.id, memo.contentHash) {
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
                Toast.makeText(context, "长图导出失败：${res.message}", Toast.LENGTH_LONG).show()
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
                        "有 ${res.failedImages} 张图片未能渲染进长图",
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
                    context.startActivity(Intent.createChooser(intent, "分享长图"))
                } else {
                    onRequestSaveImage(file, file.name, res.mimeType)
                }
            }
        }
    }

    fun copyToClipboard(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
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

    fun triggerImageExport(intent: ExportImageIntent) {
        val reqId = UUID.randomUUID().toString()
        val noteTitle = memo.title?.trim().takeUnless { it.isNullOrEmpty() } ?: "无标题笔记"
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
            put("fallbackTitle", "无标题笔记")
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
                    text = policy.title,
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
                                label = { Text(item.label) },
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
                                    text = "本地草稿尚未同步到服务器，同步后即可生成公开分享链接。你仍可以先切换到「长图 / 导出」导出图片或 Markdown。",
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
                                Text("正在获取分享状态…")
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
                                    Text("开启公开访问链接", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                    Text(
                                        if (current != null) "任何人可通过下方链接访问此笔记" else "关闭状态：仅自己登录后可见",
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
                                            Text(
                                                text = buildString {
                                                    append("浏览 ${current.viewCount} 次")
                                                    if (current.expired) append(" · 已过期")
                                                    else current.expiresAt?.let { append(" · 有效期至 ${formatRelative(it)}") }
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.weight(1f),
                                            )
                                            OutlinedButton(
                                                onClick = { copyToClipboard("分享链接", publicUrl) },
                                            ) {
                                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("复制")
                                            }
                                            Button(
                                                onClick = {
                                                    val intent = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/plain"
                                                        putExtra(Intent.EXTRA_SUBJECT, displayTitle(memo.title))
                                                        putExtra(Intent.EXTRA_TEXT, "${displayTitle(memo.title)}\n$publicUrl")
                                                    }
                                                    context.startActivity(Intent.createChooser(intent, "分享链接"))
                                                },
                                            ) {
                                                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("分享")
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
                                        Text("密码访问保护", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(
                                            if (current.passwordProtected) {
                                                current.password?.let { "访问密码：$it" } ?: "已设置访问密码"
                                            } else {
                                                "关闭后无需密码即可浏览"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    current.password?.let { pwd ->
                                        IconButton(onClick = { copyToClipboard("访问密码", pwd) }) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = "复制密码", modifier = Modifier.size(18.dp))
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
                                        label = "自定义密码（4-64位，留空可随机生成）",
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
                                        Text(if (passwordInput.isBlank()) "换密码" else "设密码")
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
                                        label = "自定义短链（/share/xxx）",
                                        supportingText = if (!slugValid) "需 3-40 位小写字母/数字/连字符，不能包含 --" else null,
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
                                        Text(if (cleanSlug.isEmpty()) "清除" else "保存")
                                    }
                                }

                                // Expiry chips
                                Text("链接有效期", style = MaterialTheme.typography.labelLarge)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val nowUtc = OffsetDateTime.now(ZoneOffset.UTC)
                                    FilterChip(
                                        selected = current.expiresAt == null,
                                        enabled = !mutatingShare,
                                        onClick = { patchShare(buildJsonObject { put("expiresAt", JsonNull) }) },
                                        label = { Text("永不过期") },
                                    )
                                    listOf("24 小时" to 1L, "7 天" to 7L, "30 天" to 30L).forEach { (label, days) ->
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
                                    Text("公开页显示更新时间", modifier = Modifier.weight(1f))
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
                                    Text("公开页显示 EdgeEver 品牌", modifier = Modifier.weight(1f))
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
                    Text("长图风格", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        for ((id, label) in IMAGE_THEMES) {
                            FilterChip(
                                selected = imgTheme == id,
                                enabled = !exportingImage,
                                onClick = { imgTheme = id },
                                label = { Text(label) },
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("格式", style = MaterialTheme.typography.labelMedium)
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
                            Text("字号", style = MaterialTheme.typography.labelMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for ((id, label) in FONT_SIZES) {
                                    FilterChip(
                                        selected = imgFontSize == id,
                                        enabled = !exportingImage,
                                        onClick = { imgFontSize = id },
                                        label = { Text(label) },
                                    )
                                }
                            }
                        }
                    }

                    Text("卡片宽度", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for ((id, label) in CARD_WIDTHS) {
                            FilterChip(
                                selected = imgWidth == id,
                                enabled = !exportingImage,
                                onClick = { imgWidth = id },
                                label = { Text(label) },
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FilterChip(selected = imgShowTitle, onClick = { imgShowTitle = !imgShowTitle }, label = { Text("显示标题") })
                        FilterChip(selected = imgShowNotebook, onClick = { imgShowNotebook = !imgShowNotebook }, label = { Text("显示笔记本") })
                        FilterChip(selected = imgShowTags, onClick = { imgShowTags = !imgShowTags }, label = { Text("显示标签") })
                        FilterChip(selected = imgShowUpdatedAt, onClick = { imgShowUpdatedAt = !imgShowUpdatedAt }, label = { Text("显示日期") })
                        FilterChip(selected = imgShowBranding, onClick = { imgShowBranding = !imgShowBranding }, label = { Text("水印署名") })
                    }

                    if (!canExportLongImage) {
                        Text(
                            text = "提示：请先退出编辑模式，在阅读视图下即可生成并导出排版长图。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            enabled = canExportLongImage && !exportingImage,
                            onClick = { triggerImageExport(ExportImageIntent.Share) },
                            modifier = Modifier.weight(1f),
                        ) {
                            if (exportingImage && pendingImageIntent == ExportImageIntent.Share) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text("生成长图并分享")
                        }
                        OutlinedButton(
                            enabled = canExportLongImage && !exportingImage,
                            onClick = { triggerImageExport(ExportImageIntent.Save) },
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("保存图片")
                        }
                    }

                    HorizontalDivider()
                    Text("Markdown 导出", style = MaterialTheme.typography.labelLarge)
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
                                    putExtra(Intent.EXTRA_SUBJECT, displayTitle(memo.title))
                                    putExtra(Intent.EXTRA_TEXT, text)
                                }
                                context.startActivity(Intent.createChooser(intent, "分享 Markdown"))
                            },
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("分享文本")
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
                            Text("保存 .md 文件")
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
