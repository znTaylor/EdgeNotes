package com.nullptr.evernotes.ui.note

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.nullptr.evernotes.AppContainer
import com.nullptr.evernotes.data.session.Session
import com.nullptr.evernotes.data.sync.describe
import com.nullptr.evernotes.i18n.AppI18n
import com.nullptr.evernotes.i18n.tr
import com.nullptr.evernotes.ui.common.ModernTextField
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private enum class VoicePhase {
    Idle,
    Recording,
    Transcribing,
    Ready,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoiceNoteSheet(
    container: AppContainer,
    session: Session,
    canInsertIntoCurrentNote: Boolean,
    onInsertIntoNote: (transcript: String, audioFile: File?) -> Unit,
    onCreateNewNote: (transcript: String, audioFile: File?) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var phase by remember { mutableStateOf(VoicePhase.Idle) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recordedFile by remember { mutableStateOf<File?>(null) }
    var handedOffFile by remember { mutableStateOf(false) }
    var transcript by remember { mutableStateOf("") }
    var attachAudio by remember { mutableStateOf(true) }
    var usedRelay by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun releaseRecorderSafely() {
        val r = recorder ?: return
        recorder = null
        runCatching { r.stop() }
        runCatching { r.reset() }
        runCatching { r.release() }
    }

    fun transcribeCurrentFile() {
        val file = recordedFile ?: return
        phase = VoicePhase.Transcribing
        errorMessage = null
        scope.launch {
            runCatching {
                container.speech.transcribeAudioFile(session, file, "audio/mp4")
            }.onSuccess { result ->
                transcript = result.text
                usedRelay = result.usedRelay
                phase = VoicePhase.Ready
            }.onFailure { err ->
                errorMessage = describe(err)
                phase = VoicePhase.Ready
            }
        }
    }

    fun startRecording() {
        errorMessage = null
        transcript = ""
        usedRelay = false
        recordedFile?.delete()
        val dir = File(context.cacheDir, "shared_resources").apply { mkdirs() }
        val file = File(dir, "voice-${System.currentTimeMillis()}.m4a")
        val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(44100)
            rec.setAudioEncodingBitRate(64_000)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
            recorder = rec
            recordedFile = file
            elapsedSeconds = 0
            phase = VoicePhase.Recording
        } catch (e: Exception) {
            runCatching { rec.release() }
            file.delete()
            val detail = e.message ?: AppI18n.t("请检查麦克风权限", "check microphone permission")
            errorMessage = AppI18n.t("无法启动录音：$detail", "Unable to start recording: $detail")
            phase = VoicePhase.Idle
        }
    }

    fun stopAndTranscribe() {
        releaseRecorderSafely()
        val file = recordedFile
        if (file == null || !file.isFile || file.length() <= 0L) {
            errorMessage = AppI18n.t("未录制到有效音频", "No valid audio recorded")
            phase = VoicePhase.Idle
            return
        }
        transcribeCurrentFile()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startRecording()
        else errorMessage = AppI18n.t("需要麦克风权限才能进行语音速记", "Microphone permission is required for voice notes")
    }

    LaunchedEffect(phase) {
        while (phase == VoicePhase.Recording) {
            delay(1000)
            elapsedSeconds += 1
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            releaseRecorderSafely()
            if (!handedOffFile) {
                recordedFile?.delete()
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (phase == VoicePhase.Recording) releaseRecorderSafely()
            onDismiss()
        },
        sheetState = sheetState,
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(tr("语音速记（录音转文字）", "Voice Note (Speech to Text)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            errorMessage?.let { err ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }

            when (phase) {
                VoicePhase.Idle -> {
                    Text(
                        tr(
                            "点击下方按钮开始录音，停止后将自动调用你在 EdgeEver 服务端配置的语音识别模型转成文字。",
                            "Tap below to start recording. Once stopped, your configured EdgeEver speech model will transcribe it to text.",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        onClick = {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO,
                            ) == PackageManager.PERMISSION_GRANTED
                            if (granted) startRecording()
                            else permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("开始录音", "Start recording"))
                    }
                }

                VoicePhase.Recording -> {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(vertical = 20.dp),
                        ) {
                            val mins = elapsedSeconds / 60
                            val secs = elapsedSeconds % 60
                            Text(
                                text = "%02d:%02d".format(mins, secs),
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(tr("正在录音…", "Recording…"), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Button(
                        onClick = ::stopAndTranscribe,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("停止并转写", "Stop & transcribe"))
                    }
                }

                VoicePhase.Transcribing -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(tr("正在上传并识别语音…", "Uploading and transcribing audio…"))
                    }
                }

                VoicePhase.Ready -> {
                    ModernTextField(
                        value = transcript,
                        onValueChange = { transcript = it },
                        label = if (usedRelay) {
                            tr("转写结果（经中继，可编辑）", "Transcript (via relay, editable)")
                        } else {
                            tr("转写结果（可编辑）", "Transcript (editable)")
                        },
                        minLines = 3,
                        maxLines = 8,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        Text(tr("同时附上原始录音附件 (.m4a)", "Also attach original recording (.m4a)"), modifier = Modifier.weight(1f))
                        Switch(checked = attachAudio, onCheckedChange = { attachAudio = it })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        if (errorMessage != null) {
                            OutlinedButton(onClick = ::transcribeCurrentFile) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(tr("重试转写", "Retry"))
                            }
                        } else {
                            TextButton(onClick = ::startRecording) { Text(tr("重录", "Re-record")) }
                        }
                        Spacer(Modifier.weight(1f))
                        if (canInsertIntoCurrentNote) {
                            Button(
                                enabled = transcript.isNotBlank() || attachAudio,
                                onClick = {
                                    val audio = if (attachAudio || transcript.isBlank()) {
                                        handedOffFile = true
                                        recordedFile
                                    } else null
                                    onInsertIntoNote(transcript.trim(), audio)
                                },
                            ) {
                                Icon(
                                    if (transcript.isBlank()) Icons.Default.AttachFile else Icons.Default.PlaylistAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(if (transcript.isBlank()) tr("仅附录音", "Attach audio only") else tr("插入正文", "Insert into note"))
                            }
                        }
                        OutlinedButton(
                            enabled = transcript.isNotBlank(),
                            onClick = {
                                val audio = if (attachAudio) {
                                    handedOffFile = true
                                    recordedFile
                                } else null
                                onCreateNewNote(transcript.trim(), audio)
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Filled.NoteAdd, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(tr("存为新笔记", "Save as new note"))
                        }
                    }
                }
            }
        }
    }
}
