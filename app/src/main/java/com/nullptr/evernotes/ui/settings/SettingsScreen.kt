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
import com.nullptr.evernotes.data.sync.createPayload
import com.nullptr.evernotes.data.sync.updatePayload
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModel(val container: AppContainer) : ViewModel() {
    val session = container.sessions.session
    val sync = container.sync.state

    val outbox = session.flatMapLatest { s -> if (s == null) flowOf(emptyList()) else container.notes.outboxItems(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lastSyncedAt = session.flatMapLatest { s -> if (s == null) flowOf(null) else container.notes.lastSyncedAt(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val pendingResourceCount = session.flatMapLatest { s -> if (s == null) flowOf(0) else container.notes.pendingResourceCount(s.scope) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    val compressImages = container.uiPreferences.compressImages
    val themeMode = container.uiPreferences.themeMode
    val appTheme = container.uiPreferences.appTheme
    val defaultEditorMode = container.uiPreferences.defaultEditorMode

    fun setCompressImages(enabled: Boolean) = container.uiPreferences.setCompressImages(enabled)
    fun selectThemeMode(mode: ThemeMode) = container.uiPreferences.setThemeMode(mode)
    fun selectAppTheme(theme: AppTheme) = container.uiPreferences.setAppTheme(theme)
    fun selectDefaultEditorMode(mode: DefaultEditorMode) = container.uiPreferences.setDefaultEditorMode(mode)

    fun syncNow() {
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
        viewModelScope.launch {
            runCatching { container.notes.discardOutboxItem(s, item) }
        }
    }

    fun logout() {
        viewModelScope.launch {
            container.auth.logout()
            container.resourceCache.clear()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val session by vm.session.collectAsState()
    val sync by vm.sync.collectAsState()
    val outbox by vm.outbox.collectAsState()
    val lastSynced by vm.lastSyncedAt.collectAsState()
    val pendingResources by vm.pendingResourceCount.collectAsState()
    val compressImages by vm.compressImages.collectAsState()
    var confirmLogout by remember { mutableStateOf(false) }
    var conflictTarget by remember { mutableStateOf<OutboxEntity?>(null) }
    var showPromptsManager by remember { mutableStateOf(false) }
    var showSkillsManager by remember { mutableStateOf(false) }
    val uri = LocalUriHandler.current

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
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
                Section("账户") {
                    val user = session?.user
                    Line("用户", user?.displayName?.let { "$it（${user.username}）" } ?: user?.username.orEmpty())
                    Line("服务器", session?.baseUrl.orEmpty())
                    Line("角色", when (user?.role) { "owner" -> "所有者"; "admin" -> "管理员"; else -> "成员" })
                }
            }
            item {
                val selectedThemeMode by vm.themeMode.collectAsState()
                val selectedAppTheme by vm.appTheme.collectAsState()
                val currentDark = LocalDarkTheme.current
                val context = LocalContext.current
                val availableThemes = remember { AppTheme.availableEntries() }

                Section("外观与主题") {
                    Text("明暗模式", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = mode == selectedThemeMode,
                                onClick = { vm.selectThemeMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                                label = { Text(mode.label, maxLines = 1) },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("色彩主题", style = MaterialTheme.typography.labelLarge)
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
                Section("同步") {
                    Line("上次同步", lastSynced?.let { formatRelative(it) } ?: "尚未同步")
                    Line("待上传", if (outbox.isEmpty()) "无" else "${outbox.size} 条")
                    if (pendingResources > 0) Line("待上传附件", "$pendingResources 个")
                    sync.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    Button(
                        onClick = vm::syncNow,
                        enabled = !sync.running,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (sync.running) "同步中…" else "立即同步")
                    }
                }
            }
            if (outbox.isNotEmpty()) {
                item { Text("未同步的修改", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp)) }
                items(outbox, key = { it.id }) { item ->
                    OutboxRow(
                        item = item,
                        onResolveConflict = { conflictTarget = item },
                        onDiscard = { vm.discard(item) },
                    )
                }
            }
            item {
                val selectedEditorMode by vm.defaultEditorMode.collectAsState()
                Section("编辑器") {
                    Text("新建笔记默认模式", style = MaterialTheme.typography.labelLarge)
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        DefaultEditorMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = mode == selectedEditorMode,
                                onClick = { vm.selectDefaultEditorMode(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, DefaultEditorMode.entries.size),
                                label = { Text(mode.label, maxLines = 1) },
                            )
                        }
                    }
                    Text(
                        "新建笔记进入编辑时默认使用富文本或幕布大纲；已有笔记仍支持随时切换三视图。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Section("图片与附件") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text("上传前压缩图片", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "长边限制 2560px 并转为 WebP，节省流量和空间（GIF 和 SVG 保持原样）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = compressImages, onCheckedChange = vm::setCompressImages)
                    }
                }
            }
            item {
                Section("笔记字体") {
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
                                font.label,
                                style = MaterialTheme.typography.bodyLarge,
                                fontFamily = if (font == NoteFont.WenKai) vm.wenkaiPreview.collectAsState().value else null,
                                modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp),
                            )
                        }
                    }
                    Text(
                        "用于笔记列表、标题和正文。霞鹜文楷已内置，离线可用（SIL OFL 1.1 授权）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Section("AI 助手") {
                    Text(
                        "管理笔记内 AI 快捷指令（自定义模板与默认模板同步自服务器）。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(
                        enabled = session != null,
                        onClick = { showPromptsManager = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("管理 AI 提示词模板") }
                    OutlinedButton(
                        onClick = { showSkillsManager = true },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("管理 AI 技能库 (Skills / SKILL.md)") }
                }
            }
            item {
                Section("关于") {
                    Line("版本", BuildConfig.VERSION_NAME)
                    Text(
                        "EdgeNotes 是基于开源项目 EdgeEver 的 Android 客户端，按 AGPL-3.0 授权发布。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { uri.openUri("https://github.com/tianma-if/edgeever") }) { Text("上游项目源码") }
                }
            }
            item {
                OutlinedButton(
                    onClick = { confirmLogout = true },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("退出登录", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (confirmLogout) {
        AlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("退出登录？") },
            text = {
                Text(
                    if (outbox.isEmpty()) "本机缓存的笔记会保留，下次登录同一账户时继续使用。"
                    else "还有 ${outbox.size} 条修改未同步。它们会保留在本机，重新登录同一账户后再上传。",
                )
            },
            confirmButton = { TextButton(onClick = { confirmLogout = false; vm.logout() }) { Text("退出") } },
            dismissButton = { TextButton(onClick = { confirmLogout = false }) { Text("取消") } },
        )
    }

    val currentSession = session
    val activeConflict = conflictTarget
    if (activeConflict != null && currentSession != null) {
        ConflictResolutionDialog(
            session = currentSession,
            item = activeConflict,
            repo = vm.container.notes,
            onResolved = { conflictTarget = null },
            onDismiss = { conflictTarget = null },
        )
    }

    if (showPromptsManager && currentSession != null) {
        AiPromptsManagerDialog(
            container = vm.container,
            session = currentSession,
            onDismiss = { showPromptsManager = false },
        )
    }

    if (showSkillsManager) {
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
                        contentDescription = "已选中",
                        tint = scheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Text(
                text = theme.label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = theme.subtitle,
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
    var confirm by remember { mutableStateOf(false) }
    val title = runCatching {
        if (item.kind == OutboxEntity.KIND_CREATE) item.createPayload().title else item.updatePayload().title
    }.getOrDefault("")
    val isConflict = item.status == OutboxEntity.STATUS_CONFLICT
    val status = when (item.status) {
        OutboxEntity.STATUS_PENDING -> "等待上传"
        OutboxEntity.STATUS_SYNCING -> "上传中"
        OutboxEntity.STATUS_CONFLICT -> "冲突"
        else -> "失败"
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(displayTitle(title), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                "${if (item.kind == OutboxEntity.KIND_CREATE) "新建" else "修改"} · $status · 尝试 ${item.attemptCount} 次",
                style = MaterialTheme.typography.labelMedium,
                color = if (isConflict) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline,
            )
            item.lastError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Row(modifier = Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isConflict) {
                    Button(onClick = onResolveConflict, shape = RoundedCornerShape(12.dp)) { Text("解决冲突") }
                }
                TextButton(onClick = { confirm = true }) { Text("放弃此修改") }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("放弃这条修改？") },
            text = { Text("本机上这次未同步的内容会被丢弃，笔记恢复为服务器上的版本。此操作无法撤销。") },
            confirmButton = { TextButton(onClick = { confirm = false; onDiscard() }) { Text("放弃") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("取消") } },
        )
    }
}
