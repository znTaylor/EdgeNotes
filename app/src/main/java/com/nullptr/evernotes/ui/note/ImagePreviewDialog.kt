package com.nullptr.evernotes.ui.note

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.BuildConfig
import com.nullptr.evernotes.editor.ImageCompressor
import com.nullptr.evernotes.editor.ResourceDocumentCodec
import com.nullptr.evernotes.editor.ResourceTarget
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed class LoadedImage {
    data class Raster(val file: File, val mimeType: String, val bitmap: Bitmap) : LoadedImage()
    data class VectorOrAnimated(val file: File, val mimeType: String, val dataUri: String) : LoadedImage()
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ImagePreviewDialog(
    source: String,
    alt: String,
    container: AppContainer,
    onOpenActions: (ResourceTarget) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember(source) { mutableStateOf(true) }
    var error by remember(source) { mutableStateOf<String?>(null) }
    var loaded by remember(source) { mutableStateOf<LoadedImage?>(null) }
    var showChrome by remember { mutableStateOf(true) }

    var scale by remember(source) { mutableFloatStateOf(1f) }
    var offset by remember(source) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }

    val target = remember(source, alt) { ResourceDocumentCodec.imageTargetFromPreview(source, alt) }

    LaunchedEffect(source) {
        loading = true
        error = null
        loaded = null
        val session = container.sessions.session.value
        if (session == null) {
            error = AppI18n.t("登录已失效", "Session expired")
            loading = false
            return@LaunchedEffect
        }
        runCatching {
            withContext(Dispatchers.IO) {
                val (file, mime) = container.resourceCache.resolveToFile(
                    client = container.clientOrNull(session),
                    pendingResources = container.pendingResources,
                    scope = session.scope,
                    source = source,
                    http = container.http,
                )
                if (mime.contains("svg") || mime == "image/gif") {
                    val b64 = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)
                    LoadedImage.VectorOrAnimated(file, mime, "data:$mime;base64,$b64")
                } else {
                    val imageSource = ImageDecoder.createSource(file)
                    val bitmap = ImageDecoder.decodeBitmap(imageSource) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        val (w, h) = ImageCompressor.computeTargetDimensions(info.size.width, info.size.height, 4096)
                        if (w < info.size.width || h < info.size.height) {
                            decoder.setTargetSize(w, h)
                        }
                    }
                    LoadedImage.Raster(file, mime, bitmap)
                }
            }
        }.onSuccess {
            loaded = it
            loading = false
        }.onFailure {
            error = it.message ?: AppI18n.t("无法加载图片", "Unable to load image")
            loading = false
        }
    }

    DisposableEffect(loaded) {
        val current = loaded
        onDispose {
            if (current is LoadedImage.Raster && !current.bitmap.isRecycled) {
                current.bitmap.recycle()
            }
        }
    }

    fun clampOffset(candidate: Offset, targetScale: Float): Offset {
        if (targetScale <= 1f || boxSize.width <= 0 || boxSize.height <= 0) return Offset.Zero
        val maxX = boxSize.width * (targetScale - 1f) / 2f
        val maxY = boxSize.height * (targetScale - 1f) / 2f
        return Offset(candidate.x.coerceIn(-maxX, maxX), candidate.y.coerceIn(-maxY, maxY))
    }

    fun shareCurrent() {
        val current = loaded ?: return
        val file = when (current) {
            is LoadedImage.Raster -> current.file
            is LoadedImage.VectorOrAnimated -> current.file
        }
        val mime = when (current) {
            is LoadedImage.Raster -> current.mimeType
            is LoadedImage.VectorOrAnimated -> current.mimeType
        }
        scope.launch {
            runCatching {
                val shareFile = withContext(Dispatchers.IO) {
                    container.resourceCache.prepareShareableFile(
                        sourceFile = file,
                        resourceId = target?.resourceId ?: "preview",
                        filename = target?.filename ?: alt.ifBlank { "image" },
                        mimeType = mime,
                    )
                }
                val uri = FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", shareFile)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = mime
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, AppI18n.t("分享图片", "Share image")))
            }.onFailure {
                Toast.makeText(
                    context,
                    AppI18n.t("分享失败：${it.message}", "Share failed: ${it.message}"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    fun saveToGallery() {
        val current = loaded ?: return
        val file = when (current) {
            is LoadedImage.Raster -> current.file
            is LoadedImage.VectorOrAnimated -> current.file
        }
        val mime = when (current) {
            is LoadedImage.Raster -> current.mimeType
            is LoadedImage.VectorOrAnimated -> current.mimeType
        }
        scope.launch {
            runCatching {
                saveImageToGallery(
                    context = context,
                    sourceFile = file,
                    filename = target?.filename ?: alt.ifBlank { "image" },
                    mimeType = mime,
                )
            }.onSuccess {
                Toast.makeText(context, AppI18n.t("已保存到相册", "Saved to gallery"), Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(
                    context,
                    AppI18n.t("保存失败：${it.message}", "Save failed: ${it.message}"),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .onSizeChanged { boxSize = it },
        ) {
            when {
                loading -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                error != null -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(error.orEmpty(), color = Color.White, style = MaterialTheme.typography.bodyMedium)
                }
                loaded is LoadedImage.Raster -> {
                    val raster = loaded as LoadedImage.Raster
                    Image(
                        bitmap = raster.bitmap.asImageBitmap(),
                        contentDescription = alt.ifBlank { tr("图片", "Image") },
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(source) {
                                detectTapGestures(
                                    onTap = { showChrome = !showChrome },
                                    onDoubleTap = {
                                        if (scale > 1.05f) {
                                            scale = 1f
                                            offset = Offset.Zero
                                        } else {
                                            scale = 2.5f
                                            offset = Offset.Zero
                                        }
                                    },
                                )
                            }
                            .pointerInput(source) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                    val nextOffset = if (nextScale > 1f) {
                                        clampOffset(offset + pan, nextScale)
                                    } else {
                                        Offset.Zero
                                    }
                                    scale = nextScale
                                    offset = nextOffset
                                }
                            }
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                    )
                }
                loaded is LoadedImage.VectorOrAnimated -> {
                    val vec = loaded as LoadedImage.VectorOrAnimated
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                setBackgroundColor(android.graphics.Color.BLACK)
                                settings.apply {
                                    javaScriptEnabled = false
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    setSupportZoom(true)
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                }
                                val escaped = vec.dataUri.replace("\"", "&quot;")
                                val html = """
                                    <!DOCTYPE html><html><head>
                                    <meta name="viewport" content="width=device-width, initial-scale=1, maximum-scale=5, user-scalable=yes">
                                    <style>
                                      html,body{margin:0;width:100%;height:100%;background:#000;display:flex;align-items:center;justify-content:center;}
                                      img{max-width:100%;max-height:100%;object-fit:contain;}
                                    </style></head><body><img src="$escaped"/></body></html>
                                """.trimIndent()
                                loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                            }
                        },
                        onRelease = { it.destroy() },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            AnimatedVisibility(
                visible = showChrome,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.55f))
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"), tint = Color.White)
                    }
                    Text(
                        text = alt.ifBlank { target?.filename ?: tr("图片预览", "Image preview") },
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                    )
                    if (loaded != null) {
                        IconButton(onClick = ::shareCurrent) {
                            Icon(Icons.Default.Share, contentDescription = tr("分享", "Share"), tint = Color.White)
                        }
                        IconButton(onClick = ::saveToGallery) {
                            Icon(Icons.Default.Download, contentDescription = tr("保存到相册", "Save to gallery"), tint = Color.White)
                        }
                    }
                    if (target != null) {
                        IconButton(onClick = { onOpenActions(target) }) {
                            Icon(Icons.Default.MoreVert, contentDescription = tr("更多操作", "More actions"), tint = Color.White)
                        }
                    }
                }
            }
        }
    }
}

suspend fun saveImageToGallery(
    context: Context,
    sourceFile: File,
    filename: String,
    mimeType: String,
) = withContext(Dispatchers.IO) {
    val cleanName = ResourceDocumentCodec.ensureExtension(
        ResourceDocumentCodec.sanitizeFilename(filename).ifEmpty { "edgenotes-${System.currentTimeMillis()}" },
        mimeType,
    )
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, cleanName)
        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
        put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/EdgeNotes")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        ?: error(AppI18n.t("无法创建相册条目", "Failed to create gallery entry"))
    try {
        resolver.openOutputStream(uri)?.use { out ->
            sourceFile.inputStream().use { input -> input.copyTo(out) }
        } ?: error(AppI18n.t("无法写入相册", "Failed to write to gallery"))
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
    } catch (t: Throwable) {
        resolver.delete(uri, null, null)
        throw t
    }
}
