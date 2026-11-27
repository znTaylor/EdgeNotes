package com.nullptr.evernotes.ui.note

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.editor.NoteEditorView
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NoteScreen(vm: NoteViewModel, container: AppContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val request by vm.request.collectAsState()
    var editorView by remember { mutableStateOf<NoteEditorView?>(null) }
    var ready by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val currentVm by rememberUpdatedState(vm)

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    val noteFont by container.noteFonts.selected.collectAsState()
    val noteFamily = LocalNoteFontFamily.current
    LaunchedEffect(noteFont, ready) {
        if (ready) editorView?.setNoteFont(noteFont)
    }

    // Push mode and content whenever the request changes and the editor is loaded.
    LaunchedEffect(request?.seq, ready) {
        val view = editorView ?: return@LaunchedEffect
        val req = request ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        view.configure(req.mode, dark, "开始输入…")
        view.setNoteFont(container.noteFonts.selected.value)
        view.setContent(req.decision)
        if (req.mode.wire == "editor") {
            view.requestFocus()
            view.focusEnd()
        }
    }

    fun leave() {
        if (leaving) return
        leaving = true
        scope.launch {
            val snapshot = if (vm.editing) editorView?.snapshot() else null
            vm.onLeave(snapshot)
            onBack()
        }
    }

    BackHandler { if (vm.editing) scope.launch { vm.finishEditing(editorView?.snapshot()) } else leave() }

    // Save when the app goes to the background while editing.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && currentVm.editing) {
                scope.launch { currentVm.saveInBackground(editorView?.snapshot()) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = ::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回") }
                },
                title = {},
                actions = {
                    if (vm.editing) {
                        IconButton(onClick = { scope.launch { vm.finishEditing(editorView?.snapshot()) } }) {
                            Icon(Icons.Default.Check, contentDescription = "完成")
                        }
                    } else if (vm.memo != null) {
                        IconButton(onClick = vm::startEditing, enabled = vm.readOnlyReason == null) {
                            Icon(Icons.Default.Edit, contentDescription = "编辑")
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "更多") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("删除") }, onClick = { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).imePadding()) {
            if (vm.missing) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("本地没有这条笔记，请先同步。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                return@Column
            }
            val memo = vm.memo
            if (vm.editing) {
                TextField(
                    value = vm.title,
                    onValueChange = vm::onTitleChange,
                    placeholder = { Text("标题", fontSize = 22.sp, fontFamily = noteFamily) },
                    textStyle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold, fontFamily = noteFamily, color = MaterialTheme.colorScheme.onSurface),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
            } else if (memo != null) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(displayTitle(memo.title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, fontFamily = noteFamily)
                    val meta = listOfNotNull(
                        formatRelative(memo.updatedAt).takeIf { it.isNotEmpty() }?.let { "更新于 $it" },
                        memo.tags.takeIf { it.isNotEmpty() }?.joinToString(" ") { "#$it" },
                        vm.readOnlyReason,
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                    }
                }
            }
            Box(Modifier.fillMaxWidth().weight(1f)) {
                AndroidView(
                    factory = { ctx ->
                        NoteEditorView(
                            ctx,
                            resourceLoader = { source ->
                                val session = container.sessions.session.value ?: return@NoteEditorView null
                                container.resourceCache.load(container.clientFor(session), container.http, source)
                            },
                            wenkaiFile = container.noteFonts::wenkaiFileBlocking,
                        ).also { view ->
                            // WRAP_CONTENT (the AndroidView default) makes WebView size its layout
                            // viewport to the content, which collapses the editor's height:100% shell to 0.
                            view.layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            view.listener = object : NoteEditorView.Listener {
                                override fun onReady() { ready = true }
                                override fun onChange(markdown: String, json: String) = currentVm.onEditorChange(markdown, json)
                                override fun onDoubleTap() { if (!currentVm.editing) currentVm.startEditing() }
                                override fun onPickImage() {
                                    Toast.makeText(context, "插入图片将在下一阶段支持", Toast.LENGTH_SHORT).show()
                                }
                            }
                            editorView = view
                        }
                    },
                    onRelease = { it.destroy() },
                    modifier = Modifier.fillMaxSize(),
                )
                if (!ready) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除笔记？") },
            text = { Text("笔记会移到服务器回收站，可在网页端恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete(onBack)
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}
