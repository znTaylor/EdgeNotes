package com.nullptr.evernotes.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.BuildConfig
import com.nullptr.evernotes.data.DefaultEditorMode
import com.nullptr.evernotes.data.db.OutboxEntity
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.createPayload
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.data.sync.updatePayload
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.AppLanguage
import com.nullptr.evernotes.i18n.LocalAppLanguage
import com.nullptr.evernotes.i18n.ResolvedLanguage
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ConflictResolutionDialog
import com.nullptr.evernotes.ui.common.ModernGroupedSection
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.note.AiPromptsManagerDialog
import com.nullptr.evernotes.ui.note.AiSkillsManagerDialog
import com.nullptr.evernotes.ui.theme.AppTheme
import com.nullptr.evernotes.ui.theme.LocalDarkTheme
import com.nullptr.evernotes.ui.theme.NoteFont
import com.nullptr.evernotes.ui.theme.ThemeMode
import com.nullptr.evernotes.ui.theme.resolveColorScheme
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class SettingsSectionVisibility(
    val showStorageModeCard: Boolean,
    val showCloudAccountCard: Boolean,
    val showSyncSection: Boolean,
    val showAiAssistantSection: Boolean,
    val showLogoutButton: Boolean,
    val showCloudDialogs: Boolean,
    val imageCompressionTitle: String,
)

internal fun resolveSettingsVisibility(
    session: Session?,
    lang: ResolvedLanguage = AppI18n.current(),
): SettingsSectionVisibility {
    val isLocal = session?.isLocal == true
    return SettingsSectionVisibility(
        showStorageModeCard = isLocal,
        showCloudAccountCard = !isLocal,
        showSyncSection = !isLocal,
        showAiAssistantSection = !isLocal,
        showLogoutButton = !isLocal,
        showCloudDialogs = session != null && !isLocal,
        imageCompressionTitle = if (isLocal) {
            if (lang.isEnglish) "Compress images before inserting" else "插入前压缩图片"
        } else {
            if (lang.isEnglish) "Compress images before uploading" else "上传前压缩图片"
        },
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(val container: AppContainer) : ViewModel() {
    val session = container.sessions.session
    val sync = container.sync.state

    val outbox = session.flatMapLatest { s ->
        if (s == null || s.isLocal) flowOf(emptyList()) else container.notes.outboxItems(s.scope)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastSyncedAt = session.flatMapLatest { s ->
        if (s == null || s.isLocal) flowOf(null) else container.notes.lastSyncedAt(s.scope)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val pendingResourceCount = session.flatMapLatest { s ->
        if (s == null || s.isLocal) flowOf(0) else container.notes.pendingResourceCount(s.scope)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val compressImages = container.uiPreferences.compressImages
    val themeMode = container.uiPreferences.themeMode
    val appTheme = container.uiPreferences.appTheme
    val appLanguage: StateFlow<AppLanguage> = container.uiPreferences.appLanguage
    val defaultEditorMode = container.uiPreferences.defaultEditorMode

    fun setCompressImages(enabled: Boolean) = container.uiPreferences.setCompressImages(enabled)
    fun selectThemeMode(mode: ThemeMode) = container.uiPreferences.setThemeMode(mode)
    fun selectAppTheme(theme: AppTheme) = container.uiPreferences.setAppTheme(theme)
    fun setAppLanguage(language: AppLanguage) = container.uiPreferences.setAppLanguage(language)
    fun selectDefaultEditorMode(mode: DefaultEditorMode) = container.uiPreferences.setDefaultEditorMode(mode)

    fun syncNow() {
        if (switchingToLocal || session.value?.isLocal != false) return
        viewModelScope.launch { container.sync.syncNow(force = true) }
    }

    val noteFont = container.noteFonts.selected

    /** WenKai family for the option label itself, so the choice previews the font. */
    val wenkaiPreview = kotlinx.coroutines.flow.MutableStateFlow<androidx.compose.ui.text.font.FontFamily?>(null)

    init {
        viewModelScope.launch {
            runCatching {
                val file = container.noteFonts.wenkaiFile()
                wenkaiPreview.value = androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(file))
            }
        }
    }

    fun selectFont(font: NoteFont) = container.noteFonts.select(font)

    fun discard(item: OutboxEntity) {
        val s = session.value ?: return
        if (s.isLocal) return
        viewModelScope.launch {
            runCatching { container.notes.discardOutboxItem(s, item) }
        }
    }

    var switchingToLocal by mutableStateOf(false)
        private set
    var switchError by mutableStateOf<String?>(null)
        private set

    fun switchToLocalMode() {
        if (switchingToLocal || session.value?.isLocal != false) return
        switchingToLocal = true
        switchError = null
        viewModelScope.launch {
            try {
                container.auth.enterLocalMode()
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                switchError = describe(e)
            } finally {
                switchingToLocal = false
            }
        }
    }

    fun logout() {
        if (switchingToLocal || session.value?.isLocal != false) return
        viewModelScope.launch {
            container.auth.logout()
            container.resourceCache.clear()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit, onConnectCloud: () -> Unit) {
    val session by vm.session.collectAsState()
    val sync by vm.sync.collectAsState()
    val outbox by vm.outbox.collectAsState()
    val lastSynced by vm.lastSyncedAt.collectAsState()
    val pendingResources by vm.pendingResourceCount.collectAsState()
    val compressImages by vm.compressImages.collectAsState()
    val lang = LocalAppLanguage.current
    val visibility = resolveSettingsVisibility(session, lang)
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmSwitchLocal by remember { mutableStateOf(false) }
    var conflictTarget by remember { mutableStateOf<OutboxEntity?>(null) }
    var showPromptsManager by remember { mutableStateOf(false) }
    var showSkillsManager by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(tr("设置", "Settings")) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = tr("返回", "Back")) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        ) {
            item {
                if (visibility.showStorageModeCard) {
                    Section(tr("存储模式", "Storage Mode")) {
                        Line(tr("当前模式", "Current Mode"), tr("本地模式", "Local Mode"))
                        Line(tr("数据位置", "Data Location"), tr("仅保存在本机", "Stored on this device only"))
                        Text(
                            tr(
                                "你的笔记、笔记本和附件均保存在本机；随时可以连接 Cloudflare 服务切换到云端工作区，本机数据不会丢失。",
                                "Your notes, notebooks, and attachments are saved locally on this device. You can connect to Cloudflare anytime to switch to a cloud workspace without losing local data.",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onConnectCloud,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(tr("连接 Cloudflare 服务", "Connect to Cloudflare"))
                        }
                    }
                } else {
                    Section(tr("账户", "Account")) {
                        val user = session?.user
                        Line(
                            tr("用户", "User"),
                            user?.displayName?.let { tr("$it（${user.username}）", "$it (${user.username})") }
                                ?: user?.username.orEmpty(),
                        )
                        Line(tr("服务器", "Server"), session?.baseUrl.orEmpty())
                        Line(
                            tr("角色", "Role"),
                            when (user?.role) {
                                "owner" -> tr("所有者", "Owner")
                                "admin" -> tr("管理员", "Admin")
                                else -> tr("成员", "Member")
                            },
                        )
                        OutlinedButton(
                            onClick = { confirmSwitchLocal = true },
                            enabled = session != null && !vm.switchingToLocal,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            if (vm.switchingToLocal) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(tr("正在切换到本地模式…", "Switching to Local Mode…"))
                            } else {
                                Text(tr("切换到本地模式", "Switch to Local Mode"))
                            }
                        }
                        vm.switchError?.let { err ->
                            Text(
                                text = err,
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
            item {
                val selectedThemeMode by vm.themeMode.collectAsState()
                val selectedAppTheme by vm.appTheme.collectAsState()
                val currentDark = LocalDarkTheme.current
                val context = LocalContext.current
                val availableThemes = remember { AppTheme.availableEntries() }

                Section(tr("外观与主题", "Appearance & Theme")) {
                    Text(tr("明暗模式", "Theme Mode"), style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = mode == selectedThemeMode,
                                onClick = { vm.selectThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                                label = { Text(mode.localizedLabel(), maxLines = 1) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(tr("色彩主题", "Color Theme"), style = MaterialTheme.typography.labelLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        availableThemes.chunked(2).forEach { pair ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                pair.forEach { theme ->
                                    val previewScheme = remember(theme, currentDark) {
                                        resolveColorScheme(theme, currentDark, context)
                                    }
                                    ThemePreviewCard(
                                        theme = theme,
                                        selected = theme == selectedAppTheme,
                                        scheme = previewScheme,
                                        onClick = { vm.selectAppTheme(theme) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
            item {
                val selectedLanguage by vm.appLanguage.collectAsState()
                Section(tr("语言", "Language")) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        AppLanguage.entries.forEachIndexed { index, language ->
                            SegmentedButton(
                                selected = language == selectedLanguage,
                                onClick = { vm.setAppLanguage(language) },
                                shape = SegmentedButtonDefaults.itemShape(index, AppLanguage.entries.size),
                                label = {
                                    Text(
                                        text = when (language) {
                                            AppLanguage.System -> tr("跟随系统", "System")
                                            AppLanguage.Zh -> "简体中文"
                                            AppLanguage.En -> "English"
                                        },
                                        maxLines = 1,
                                    )
                                },
                            )
                        }
                    }
                    Text(
                        tr(
                            "切换界面显示语言；「跟随系统」将根据系统语言自动选择简体中文或 English。",
                            "Choose the app display language. System follows your device language (Simplified Chinese or English).",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (visibility.showSyncSection) {
                item {
                    Section(tr("同步", "Sync")) {
                        Line(tr("上次同步", "Last Synced"), lastSynced?.let { formatRelative(it, lang = lang) } ?: tr("尚未同步", "Never synced"))
                        Line(tr("待上传", "Pending"), if (outbox.isEmpty()) tr("无", "None") else tr("${outbox.size} 条", "${outbox.size}"))
                        if (pendingResources > 0) Line(tr("待上传附件", "Pending Attachments"), tr("$pendingResources 个", "$pendingResources"))
                        sync.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        Button(
                            onClick = vm::syncNow,
                            enabled = !sync.running && !vm.switchingToLocal,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (sync.running) tr("同步中…", "Syncing…") else tr("立即同步", "Sync Now"))
                        }
                    }
                }
                if (outbox.isNotEmpty()) {
                    item { Text(tr("未同步的修改", "Unsynced Changes"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp)) }
                    items(outbox, key = { it.id }) { item ->
                        OutboxRow(
                            item = item,
                            onResolveConflict = { conflictTarget = item },
                            onDiscard = { vm.discard(item) },
                        )
                    }
                }
            }
            item {
                val selectedEditorMode by vm.defaultEditorMode.collectAsState()
                Section(tr("编辑器", "Editor")) {
                    Text(tr("新建笔记默认模式", "Default Mode for New Notes"), style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        DefaultEditorMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = mode == selectedEditorMode,
                                onClick = { vm.selectDefaultEditorMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, DefaultEditorMode.entries.size),
                                label = { Text(mode.localizedLabel(), maxLines = 1) },
                            )
                        }
                    }
                    Text(
                        tr(
                            "新建笔记进入编辑时默认使用富文本或幕布大纲；已有笔记仍支持随时切换三视图。",
                            "New notes open in Rich Text or Outliner by default when editing. Existing notes can switch between all three views anytime.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Section(tr("图片与附件", "Images & Attachments")) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(visibility.imageCompressionTitle, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                tr(
                                    "长边限制 2560px 并转为 WebP，节省流量和空间（GIF 和 SVG 保持原样）",
                                    "Resize long edge to 2560px and convert to WebP to save bandwidth and storage (GIF and SVG stay unchanged)",
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = compressImages, onCheckedChange = vm::setCompressImages)
                    }
                }
            }
            item {
                Section(tr("笔记字体", "Note Font")) {
                    val selectedFont by vm.noteFont.collectAsState()
                    NoteFont.entries.forEach { font ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = font == selectedFont, role = Role.RadioButton) { vm.selectFont(font) },
                        ) {
                            RadioButton(selected = font == selectedFont, onClick = null)
                            Text(
                                font.localizedLabel(),
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = if (font == NoteFont.WenKai) vm.wenkaiPreview.collectAsState().value else null,
                                modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                            )
                        }
                    }
                    Text(
                        tr(
                            "用于笔记列表、标题和正文。霞鹜文楷已内置，离线可用（SIL OFL 1.1 授权）。",
                            "Used for note lists, titles, and bodies. LXGW WenKai is bundled offline under the SIL OFL 1.1 license.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (visibility.showAiAssistantSection) {
                item {
                    Section(tr("AI 助手", "AI Assistant")) {
                        Text(
                            tr(
                                "管理笔记内 AI 快捷指令（自定义模板与默认模板同步自服务器）。",
                                "Manage in-note AI quick prompts (custom and default templates sync from your server).",
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            enabled = session != null,
                            onClick = { showPromptsManager = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(tr("管理 AI 提示词模板", "Manage AI Prompt Templates")) }
                        OutlinedButton(
                            onClick = { showSkillsManager = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(tr("管理 AI 技能库 (Skills / SKILL.md)", "Manage AI Skills (SKILL.md)")) }
                    }
                }
            }
            item {
                Section(tr("关于", "About")) {
                    Line(tr("版本", "Version"), BuildConfig.VERSION_NAME)
                    Line(tr("许可证", "License"), "GNU AGPL-3.0")
                    Text(
                        tr(
                            "Copyright © 2026 znTaylor。EdgeNotes 是社区独立开发的第三方 Android 客户端，适配自建 EdgeEver 服务并支持纯本地模式，非 EdgeEver 官方应用，与 Evernote Corporation 无关联。",
                            "Copyright © 2026 znTaylor. EdgeNotes is an independent, community-developed third-party Android client for self-hosted EdgeEver with offline local mode support. It is not an official EdgeEver app and is not affiliated with Evernote Corporation.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        tr(
                            "本软件按 GNU AGPL-3.0 协议开源分发，按原样提供，不附带任何明示或暗示担保；内置霞鹜文楷字体按 SIL OFL 1.1 授权。",
                            "This software is distributed under the GNU AGPL-3.0 license on an \"as is\" basis without warranties of any kind, express or implied. Bundled LXGW WenKai font is licensed under SIL OFL 1.1.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TextButton(onClick = { uri.openUri("https://github.com/znTaylor/EdgeNotes") }) {
                            Text(tr("本项目源码", "Source Code"))
                        }
                        TextButton(onClick = { uri.openUri("https://github.com/znTaylor/EdgeNotes/blob/master/LICENSE") }) {
                            Text(tr("许可证全文", "License"))
                        }
                        TextButton(onClick = { uri.openUri("https://github.com/znTaylor/EdgeNotes/blob/master/PRIVACY.md") }) {
                            Text(tr("隐私政策", "Privacy Policy"))
                        }
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TextButton(onClick = { uri.openUri("https://github.com/tianma-if/edgeever") }) {
                            Text(tr("上游 EdgeEver 源码", "Upstream EdgeEver"))
                        }
                        TextButton(onClick = { uri.openUri("https://github.com/znTaylor/EdgeNotes/blob/master/app/src/main/assets/fonts/OFL-LXGWWenKai.txt") }) {
                            Text(tr("字体许可证", "Font License"))
                        }
                    }
                }
            }
            if (visibility.showLogoutButton) {
                item {
                    OutlinedButton(
                        onClick = { confirmLogout = true },
                        enabled = !vm.switchingToLocal,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            tr("退出登录", "Sign Out"),
                            color = if (vm.switchingToLocal) {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmLogout && visibility.showCloudDialogs) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text(tr("退出登录？", "Sign Out?")) },
            text = {
                Text(
                    if (outbox.isEmpty()) {
                        tr("本机缓存的笔记会保留，下次登录同一账户时继续使用。", "Locally cached notes will be kept and available the next time you sign in to the same account.")
                    } else {
                        tr(
                            "还有 ${outbox.size} 条修改未同步。它们会保留在本机，重新登录同一账户后再上传。",
                            "${outbox.size} changes have not been synced yet. They will remain on this device and upload when you sign in to the same account again.",
                        )
                    },
                )
            },
            confirmButton = { TextButton(onClick = { confirmLogout = false; vm.logout() }) { Text(tr("退出", "Sign Out")) } },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text(tr("取消", "Cancel")) } },
        )
    }

    if (confirmSwitchLocal && visibility.showCloudDialogs) {
        AlertDialog(
            onDismissRequest = { confirmSwitchLocal = false },
            title = { Text(tr("切换到本地模式？", "Switch to Local Mode?")) },
            text = {
                Text(
                    tr(
                        "将退出当前云端会话并切换到纯本地工作区。云端本机缓存与未同步修改会保留，重新登录同一账号后继续同步。",
                        "This will sign out of the current cloud session and switch to an on-device local workspace. Cached cloud notes and unsynced changes will be preserved and resume syncing when you sign in again.",
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmSwitchLocal = false; vm.switchToLocalMode() }) {
                    Text(tr("切换", "Switch"))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSwitchLocal = false }) { Text(tr("取消", "Cancel")) }
            },
        )
    }

    val currentSession = session
    val activeConflict = conflictTarget
    if (activeConflict != null && currentSession != null && visibility.showCloudDialogs) {
        ConflictResolutionDialog(
            session = currentSession,
            item = activeConflict,
            repo = vm.container.notes,
            onResolved = { conflictTarget = null },
            onDismiss = { conflictTarget = null },
        )
    }

    if (showPromptsManager && currentSession != null && visibility.showCloudDialogs) {
        AiPromptsManagerDialog(
            container = vm.container,
            session = currentSession,
            onDismiss = { showPromptsManager = false },
        )
    }

    if (showSkillsManager && visibility.showCloudDialogs) {
        AiSkillsManagerDialog(
            store = vm.container.aiSkills,
            onDismiss = { showSkillsManager = false },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    ModernGroupedSection(title = title, content = content)
}

@Composable
private fun ThemePreviewCard(
    theme: AppTheme,
    selected: Boolean,
    scheme: ColorScheme,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = scheme.surface,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) scheme.primary else scheme.outlineVariant,
        ),
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .background(scheme.surfaceContainer, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(scheme.primary),
                    )
                    Box(
                        modifier = Modifier
                            .width(22.dp)
                            .height(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(scheme.primaryContainer),
                    )
                }
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = tr("已选中", "Selected"),
                        tint = scheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            val lang = LocalAppLanguage.current
            val (themeLabel, themeSubtitle) = remember(theme, lang) {
                theme.localizedLabel() to theme.localizedSubtitle()
            }
            Text(
                text = themeLabel,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = themeSubtitle,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.3f))
        Text(value, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(0.7f))
    }
}

@Composable
private fun OutboxRow(
    item: OutboxEntity,
    onResolveConflict: () -> Unit,
    onDiscard: () -> Unit,
) {
    val lang = LocalAppLanguage.current
    var confirm by remember { mutableStateOf(false) }
    val title = runCatching {
        if (item.kind == OutboxEntity.KIND_CREATE) item.createPayload().title else item.updatePayload().title
    }.getOrDefault("")
    val isConflict = item.status == OutboxEntity.STATUS_CONFLICT
    val status = when (item.status) {
        OutboxEntity.STATUS_PENDING -> tr("等待上传", "Pending")
        OutboxEntity.STATUS_SYNCING -> tr("上传中", "Syncing")
        OutboxEntity.STATUS_CONFLICT -> tr("冲突", "Conflict")
        else -> tr("失败", "Failed")
    }
    val kindLabel = if (item.kind == OutboxEntity.KIND_CREATE) tr("新建", "Create") else tr("修改", "Edit")
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(displayTitle(title, lang), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                tr("$kindLabel · $status · 尝试 ${item.attemptCount} 次", "$kindLabel · $status · ${item.attemptCount} attempts"),
                style = MaterialTheme.typography.labelMedium,
                color = if (isConflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
            )
            item.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(modifier = Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isConflict) {
                    Button(onClick = onResolveConflict, shape = RoundedCornerShape(12.dp)) { Text(tr("解决冲突", "Resolve Conflict")) }
                }
                TextButton(onClick = { confirm = true }) { Text(tr("放弃此修改", "Discard")) }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(tr("放弃这条修改？", "Discard this change?")) },
            text = {
                Text(
                    tr(
                        "本机上这次未同步的内容会被丢弃，笔记恢复为服务器上的版本。此操作无法撤销。",
                        "Unsynced local edits for this note will be discarded and restored to the server version. This cannot be undone.",
                    ),
                )
            },
            confirmButton = { TextButton(onClick = { confirm = false; onDiscard() }) { Text(tr("放弃", "Discard")) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(tr("取消", "Cancel")) } },
        )
    }
}
