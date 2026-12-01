package com.nullptr.evernotes.ui.note

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.createBitmap
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private class PdfDocumentHandle(
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
) {
    val mutex = Mutex()
    val pageCount = renderer.pageCount

    fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PdfPreviewDialog(
    file: File,
    filename: String,
    onOpenExternal: () -> Unit,
    onShare: () -> Unit,
    onSaveAs: () -> Unit,
    onDismiss: () -> Unit,
) {
    var handle by remember(file) { mutableStateOf<PdfDocumentHandle?>(null) }
    var loadError by remember(file) { mutableStateOf<String?>(null) }
    var scale by remember(file) { mutableFloatStateOf(1f) }
    val listState = rememberLazyListState()
    val currentPage by remember { derivedStateOf { listState.firstVisibleItemIndex + 1 } }

    LaunchedEffect(file) {
        loadError = null
        handle?.close()
        handle = null
        runCatching {
            withContext(Dispatchers.IO) {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    val renderer = PdfRenderer(pfd)
                    PdfDocumentHandle(pfd, renderer)
                } catch (t: Throwable) {
                    runCatching { pfd.close() }
                    throw t
                }
            }
        }.onSuccess {
            handle = it
        }.onFailure {
            loadError = it.message ?: AppI18n.t(
                "无法解析该 PDF 文件（可能已加密或损坏）",
                "Unable to open this PDF (it may be encrypted or corrupted)",
            )
        }
    }

    DisposableEffect(handle) {
        val current = handle
        onDispose { current?.close() }
    }

    val widthPx = with(LocalDensity.current) {
        (LocalConfiguration.current.screenWidthDp.dp * 1.5f).roundToPx().coerceIn(720, 2048)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = tr("关闭", "Close"))
                        }
                    },
                    title = {
                        Column {
                            Text(filename, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
                            handle?.let { doc ->
                                val safePage = currentPage.coerceIn(1, doc.pageCount.coerceAtLeast(1))
                                Text(
                                    tr("第 $safePage / ${doc.pageCount} 页", "Page $safePage / ${doc.pageCount}"),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    actions = {
                        IconButton(onClick = onOpenExternal) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = tr("用其他应用打开", "Open with another app"))
                        }
                        IconButton(onClick = onShare) {
                            Icon(Icons.Default.Share, contentDescription = tr("分享", "Share"))
                        }
                        IconButton(onClick = onSaveAs) {
                            Icon(Icons.Default.Download, contentDescription = tr("保存到设备", "Save to device"))
                        }
                    },
                )
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                when {
                    loadError != null -> Column(
                        modifier = Modifier.align(Alignment.Center).padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(loadError.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        Button(onClick = onOpenExternal) { Text(tr("用其他应用打开", "Open with another app")) }
                    }
                    handle == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    else -> {
                        val doc = handle!!
                        if (doc.pageCount <= 0) {
                            Text(tr("PDF 没有可显示的页面", "This PDF has no displayable pages"), modifier = Modifier.align(Alignment.Center))
                        } else {
                            LazyColumn(
                                state = listState,
                                contentPadding = PaddingValues(12.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .pointerInput(file) {
                                        detectTransformGestures { _, _, zoom, _ ->
                                            scale = (scale * zoom).coerceIn(1f, 3f)
                                        }
                                    }
                                    .graphicsLayer(scaleX = scale, scaleY = scale),
                            ) {
                                items(doc.pageCount, key = { it }) { pageIndex ->
                                    PdfPageCard(doc = doc, pageIndex = pageIndex, targetWidthPx = widthPx)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PdfPageCard(
    doc: PdfDocumentHandle,
    pageIndex: Int,
    targetWidthPx: Int,
) {
    var aspectRatio by remember(doc, pageIndex) { mutableFloatStateOf(0.75f) }
    var pageWidth by remember(doc, pageIndex) { mutableIntStateOf(0) }

    val bitmap by produceState<Bitmap?>(initialValue = null, doc, pageIndex, targetWidthPx) {
        value = withContext(Dispatchers.IO) {
            doc.mutex.withLock {
                runCatching {
                    doc.renderer.openPage(pageIndex).use { page ->
                        val ratio = if (page.height > 0) page.width.toFloat() / page.height.toFloat() else 0.75f
                        aspectRatio = ratio.coerceIn(0.3f, 3f)
                        val w = targetWidthPx
                        val h = (w / aspectRatio).toInt().coerceAtLeast(1)
                        pageWidth = w
                        val bmp = createBitmap(w, h)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }.getOrNull()
            }
        }
    }

    DisposableEffect(bitmap) {
        val current = bitmap
        onDispose {
            if (current != null && !current.isRecycled) {
                current.recycle()
            }
        }
    }

    Surface(
        shadowElevation = 2.dp,
        color = Color.White,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(aspectRatio),
    ) {
        val bmp = bitmap
        if (bmp != null && !bmp.isRecycled) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = tr("第 ${pageIndex + 1} 页", "Page ${pageIndex + 1}"),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(tr("第 ${pageIndex + 1} 页", "Page ${pageIndex + 1}"), color = Color.Gray)
                }
            }
        }
    }
}
