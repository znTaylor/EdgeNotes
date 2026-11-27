package com.nullptr.evernotes.ui.note

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.BuildConfig
import com.nullptr.evernotes.editor.NoteEditorView
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import com.nullptr.evernotes.ui.common.displayTitle
import com.nullptr.evernotes.ui.common.formatRelative
import com.nullptr.evernotes.ui.theme.LocalNoteFontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class ImagePreviewState(val source: String, val alt: String)
private data class PdfPreviewState(val file: File, val filename: String)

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

    var showInsertSheet by remember { mutableStateOf(false) }
    var imagePreview by remember { mutableStateOf<ImagePreviewState?>(null) }
    var pdfPreview by remember { mutableStateOf<PdfPreviewState?>(null) }
    var activeResourceTarget by remember { mutableStateOf<ResourceTarget?>(null) }
    var pendingCameraPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingSaveAsFile by remember { mutableStateOf<Pair<File, String>?>(null) }

    val currentVm by rememberUpdatedState(vm)

    fun insertSelectedImages(uris: List<Uri>) {
        if (uris.isEmpty()) return
        currentVm.insertImages(
            context = context,
            uris = uris,
            editorInsert = { src, alt -> editorView?.insertImage(src, alt) == true },
            editorGroup = { sources -> editorView?.groupImages(sources) == true },
            takeSnapshot = { editorView?.snapshot() },
        )
    }

    val takePictureLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val path = pendingCameraPath
        pendingCameraPath = null
        if (success && path != null) {
            val file = File(path)
            if (file.isFile && file.length() > 0L) {
                val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
                insertSelectedImages(listOf(uri))
            }
        } else if (path != null) {
            File(path).delete()
        }
    }

    val pickMediaLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(20),
    ) { uris ->
        insertSelectedImages(uris)
    }

    val fallbackPickImagesLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents(),
    ) { uris ->
        insertSelectedImages(uris)
    }

    val pickFileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            currentVm.insertAttachment(
                context = context,
                uri = uri,
                takeSnapshot = { editorView?.snapshot() },
            )
        }
    }

    val saveAsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val pending = pendingSaveAsFile
        pendingSaveAsFile = null
        if (uri != null && pending != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            pending.first.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("无法写入目标文件")
                    }
                }.onSuccess {
                    Toast.makeText(context, "已保存：${pending.second}", Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(context, "保存失败：${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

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
        if (vm.uploadProgress != null) {
            vm.showMessage("正在处理附件，请稍候…")
            return
        }
        leaving = true
        scope.launch {
            val snapshot = if (vm.editing) editorView?.snapshot() else null
            vm.onLeave(snapshot)
            onBack()
        }
    }

    BackHandler {
        if (vm.uploadProgress != null) {
            vm.showMessage("正在处理附件，请稍候…")
        } else if (vm.editing) {
            scope.launch { vm.finishEditing(editorView?.snapshot()) }
        } else {
            leave()
        }
    }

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
                        IconButton(
                            onClick = { showInsertSheet = true },
                            enabled = vm.uploadProgress == null,
                        ) {
                            Icon(Icons.Default.AttachFile, contentDescription = "插入图片或附件")
                        }
                        IconButton(
                            onClick = { scope.launch { vm.finishEditing(editorView?.snapshot()) } },
                            enabled = vm.uploadProgress == null,
                        ) {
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
            vm.uploadProgress?.let { progress ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        progress.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    if (progress.fraction != null) {
                        LinearProgressIndicator(
                            progress = { progress.fraction },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                    }
                }
            }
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
                                container.resourceCache.loadForWebView(
                                    client = container.clientFor(session),
                                    http = container.http,
                                    pendingResources = container.pendingResources,
                                    scope = session.scope,
                                    source = source,
                                )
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
                                    if (currentVm.editing && currentVm.uploadProgress == null) {
                                        showInsertSheet = true
                                    }
                                }
                                override fun onImagePreview(source: String, alt: String) {
                                    imagePreview = ImagePreviewState(source, alt)
                                }
                                override fun onResourcePress(targetJson: String) {
                                    ResourceDocumentCodec.parseTarget(targetJson)?.let {
                                        activeResourceTarget = it
                                    }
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

    if (showInsertSheet) {
        ModalBottomSheet(onDismissRequest = { showInsertSheet = false }) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    "插入图片或附件",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                ListItem(
                    leadingContent = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                    headlineContent = { Text("拍照") },
                    supportingContent = { Text("调用系统相机拍摄照片并插入") },
                    modifier = Modifier.clickable {
                        showInsertSheet = false
                        val photoFile = container.resourceCache.createCameraPhotoFile()
                        pendingCameraPath = photoFile.absolutePath
                        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", photoFile)
                        try {
                            takePictureLauncher.launch(uri)
                        } catch (_: ActivityNotFoundException) {
                            pendingCameraPath = null
                            photoFile.delete()
                            vm.showMessage("设备上没有可用的相机应用")
                        }
                    },
                )
                ListItem(
                    leadingContent = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                    headlineContent = { Text("从相册选择") },
                    supportingContent = { Text("支持一次选择多张图片") },
                    modifier = Modifier.clickable {
                        showInsertSheet = false
                        try {
                            pickMediaLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        } catch (_: ActivityNotFoundException) {
                            fallbackPickImagesLauncher.launch("image/*")
                        }
                    },
                )
                ListItem(
                    leadingContent = { Icon(Icons.Default.InsertDriveFile, contentDescription = null) },
                    headlineContent = { Text("选择文件") },
                    supportingContent = { Text("插入 PDF、文档、压缩包等附件（最大 1 GB）") },
                    modifier = Modifier.clickable {
                        showInsertSheet = false
                        try {
                            pickFileLauncher.launch(arrayOf("*/*"))
                        } catch (_: ActivityNotFoundException) {
                            vm.showMessage("设备上没有可用的文件选择器")
                        }
                    },
                )
            }
        }
    }

    imagePreview?.let { preview ->
        ImagePreviewDialog(
            source = preview.source,
            alt = preview.alt,
            container = container,
            onOpenActions = { target -> activeResourceTarget = target },
            onDismiss = { imagePreview = null },
        )
    }

    pdfPreview?.let { pdf ->
        PdfPreviewDialog(
            file = pdf.file,
            filename = pdf.filename,
            onOpenExternal = {
                scope.launch {
                    runCatching {
                        val shareFile = withContext(Dispatchers.IO) {
                            container.resourceCache.prepareShareableFile(pdf.file, "pdf", pdf.filename, "application/pdf")
                        }
                        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareFile)
                        val intent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/pdf")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, pdf.filename))
                    }.onFailure {
                        Toast.makeText(context, "没有可用的 PDF 阅读器", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onShare = {
                scope.launch {
                    runCatching {
                        val shareFile = withContext(Dispatchers.IO) {
                            container.resourceCache.prepareShareableFile(pdf.file, "pdf", pdf.filename, "application/pdf")
                        }
                        val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareFile)
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(intent, "分享 ${pdf.filename}"))
                    }.onFailure {
                        Toast.makeText(context, "分享失败：${it.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onSaveAs = {
                scope.launch {
                    runCatching {
                        val shareFile = withContext(Dispatchers.IO) {
                            container.resourceCache.prepareShareableFile(pdf.file, "pdf", pdf.filename, "application/pdf")
                        }
                        val suggested = ResourceDocumentCodec.ensureExtension(
                            ResourceDocumentCodec.sanitizeFilename(pdf.filename).ifEmpty { "document" },
                            "application/pdf",
                        )
                        pendingSaveAsFile = shareFile to suggested
                        saveAsLauncher.launch(suggested)
                    }.onFailure {
                        Toast.makeText(context, "保存失败：${it.message}", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = { pdfPreview = null },
        )
    }

    activeResourceTarget?.let { target ->
        ResourceActionSheet(
            target = target,
            container = container,
            canMutate = vm.readOnlyReason == null,
            onOpenPdf = { file, filename -> pdfPreview = PdfPreviewState(file, filename) },
            onPreviewImage = { src, alt -> imagePreview = ImagePreviewState(src, alt) },
            onRequestSaveAs = { file, suggested, _ ->
                pendingSaveAsFile = file to suggested
                saveAsLauncher.launch(suggested)
            },
            onRename = { resTarget, newName ->
                vm.renameResource(resTarget, newName) { editorView?.snapshot() }
                imagePreview = null
            },
            onDelete = { resTarget ->
                vm.deleteResource(resTarget) { editorView?.snapshot() }
                imagePreview = null
            },
            onDismiss = { activeResourceTarget = null },
        )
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
