package io.github.geonhee15.audedit.ui.editor

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import io.github.geonhee15.audedit.audio.PlaybackEngine
import io.github.geonhee15.audedit.audio.Recorder
import io.github.geonhee15.audedit.audio.RenderClip
import io.github.geonhee15.audedit.audio.RenderGraph
import io.github.geonhee15.audedit.audio.RenderTrack
import io.github.geonhee15.audedit.audio.WavFile
import io.github.geonhee15.audedit.model.formatTime
import io.github.geonhee15.audedit.model.newId
import io.github.geonhee15.audedit.ui.common.GradientButton
import io.github.geonhee15.audedit.ui.common.appSwitchColors
import io.github.geonhee15.audedit.ui.theme.Palette
import java.io.File

private enum class RecState { Ready, Recording, Done }

/**
 * Full-screen panel shared by the recorder and the instruments. It is drawn inside the
 * editor's own window (not a platform dialog) so insets and orientation behave the same.
 */
@Composable
fun FullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Background)
            // Swallow touches so nothing reaches the editor underneath.
            .pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        content()
    }
}

@Composable
fun DialogHeader(title: String, onClose: () -> Unit, actions: @Composable () -> Unit = {}) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "닫기") }
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        actions()
    }
}

@Composable
fun RecordDialog(c: EditorController, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        asked = true
    }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.RECORD_AUDIO) }

    var state by remember { mutableStateOf(RecState.Ready) }
    var file by remember { mutableStateOf<File?>(null) }
    var recorder by remember { mutableStateOf<Recorder?>(null) }
    var frames by remember { mutableLongStateOf(0L) }
    var history by remember { mutableStateOf(FloatArray(0)) }
    var monitor by remember { mutableStateOf(false) }
    var startAt by remember { mutableLongStateOf(0L) }
    var previewing by remember { mutableStateOf(false) }
    val preview = remember { PlaybackEngine() }
    val hasProjectAudio = c.project.clipCount > 0
    val takeNumber = remember { c.project.tracks.sumOf { t -> t.clips.count { it.name.startsWith("녹음") } } + 1 }

    fun discard() {
        preview.stop()
        previewing = false
        recorder?.stop()
        recorder = null
        file?.delete()
        file = null
        frames = 0
        history = FloatArray(0)
    }

    fun startRecording() {
        discard()
        val out = File(c.audioDir, "${newId()}.wav")
        val rec = Recorder(out)
        if (monitor && hasProjectAudio) c.play()
        startAt = c.playhead
        if (!rec.start()) {
            c.pause()
            c.message = "마이크를 사용할 수 없어요"
            return
        }
        file = out
        recorder = rec
        state = RecState.Recording
    }

    fun stopRecording() {
        val rec = recorder ?: return
        frames = rec.stop()
        history = rec.peakHistory(Int.MAX_VALUE)
        c.pause()
        state = if (frames > 0) RecState.Done else RecState.Ready
        if (frames <= 0) discard()
    }

    fun close() {
        discard()
        c.pause()
        onDismiss()
    }

    LaunchedEffect(state) {
        while (state == RecState.Recording) {
            withFrameNanos { }
            val rec = recorder ?: break
            frames = rec.frames
            history = rec.peakHistory(90)
        }
    }
    DisposableEffect(state) {
        view.keepScreenOn = state == RecState.Recording
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(Unit) {
        preview.onFinished = { previewing = false }
        onDispose {
            preview.onFinished = null
            preview.stop()
            recorder?.stop()
        }
    }

    FullScreenDialog(onDismiss = { if (state != RecState.Recording) close() }) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader("녹음", onClose = { close() })
            if (!granted) {
                PermissionNeeded(
                    asked = asked,
                    onRequest = { permission.launch(Manifest.permission.RECORD_AUDIO) },
                    onSettings = {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            )
                        }
                    },
                )
                return@Column
            }
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    formatTime(frames),
                    fontSize = 54.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = if (state == RecState.Recording) Palette.Red else Palette.Text,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    when (state) {
                        RecState.Ready -> "버튼을 눌러 녹음을 시작하세요"
                        RecState.Recording -> "녹음 중…"
                        RecState.Done -> "녹음 완료"
                    },
                    color = Palette.TextDim,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.height(26.dp))
                LevelBars(
                    history,
                    color = if (state == RecState.Recording) Palette.Red else Palette.Violet,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Palette.Surface)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
                Spacer(Modifier.height(22.dp))
                if (state == RecState.Ready && hasProjectAudio) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Palette.Surface)
                            .clickable { monitor = !monitor }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("프로젝트 들으면서 녹음", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("이어폰을 쓰면 반주가 같이 녹음되지 않아요", color = Palette.TextDim, fontSize = 12.sp)
                        }
                        Switch(
                            checked = monitor,
                            onCheckedChange = { monitor = it },
                            colors = appSwitchColors(),
                        )
                    }
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                when (state) {
                    RecState.Ready -> RoundAction(Icons.Rounded.Mic, "녹음 시작", Palette.Red, 78.dp) { startRecording() }
                    RecState.Recording -> RoundAction(Icons.Rounded.Stop, "정지", Palette.Red, 78.dp) { stopRecording() }
                    RecState.Done -> Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        RoundAction(
                            if (previewing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            if (previewing) "정지" else "들어보기",
                            Palette.SurfaceHigher, 54.dp,
                        ) {
                            val f = file
                            if (previewing) {
                                preview.stop()
                                previewing = false
                            } else if (f != null) {
                                runCatching {
                                    val wav = WavFile.open(f)
                                    preview.graph = RenderGraph(
                                        listOf(RenderTrack(listOf(RenderClip(wav, 0, wav.frames, 0, false, 1f, 0, 0)), 1f, 1f))
                                    )
                                    preview.play(0)
                                    previewing = true
                                }
                            }
                        }
                        RoundAction(Icons.Rounded.Refresh, "다시 녹음", Palette.SurfaceHigher, 54.dp) {
                            discard()
                            state = RecState.Ready
                        }
                        GradientButton(
                            text = "프로젝트에 추가",
                            onClick = {
                                val f = file
                                preview.stop()
                                if (f != null) {
                                    file = null
                                    c.addRecording(f, frames, "녹음 $takeNumber", startAt)
                                }
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f),
                            height = 54.dp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionNeeded(asked: Boolean, onRequest: () -> Unit, onSettings: () -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.Mic, contentDescription = null, tint = Palette.TextFaint, modifier = Modifier.size(54.dp))
        Spacer(Modifier.height(16.dp))
        Text("마이크 권한이 필요해요", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(
            "녹음하려면 마이크 사용을 허용해 주세요.\n녹음한 소리는 이 기기 안에만 저장돼요.",
            color = Palette.TextDim,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))
        GradientButton("권한 허용", onClick = onRequest)
        if (asked) {
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onSettings) { Text("설정에서 직접 허용하기", color = Palette.TextDim) }
        }
    }
}

@Composable
fun RoundAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    color: Color,
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
            .border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(size * 0.46f))
    }
}

/** Recent input levels as bars, newest on the right. */
@Composable
private fun LevelBars(levels: FloatArray, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val gap = 5.dp.toPx()
        val count = (size.width / gap).toInt().coerceAtLeast(1)
        val barWidth = gap * 0.55f
        // When there are more values than bars (a finished take), squeeze them to fit.
        for (i in 0 until count) {
            val level = if (levels.size <= count) {
                val index = levels.size - count + i
                if (index >= 0) levels[index] else 0f
            } else {
                val from = i * levels.size / count
                val to = maxOf(from + 1, (i + 1) * levels.size / count)
                var peak = 0f
                for (k in from until minOf(to, levels.size)) if (levels[k] > peak) peak = levels[k]
                peak
            }
            val h = (size.height * level.coerceIn(0f, 1f)).coerceAtLeast(barWidth)
            drawRoundRect(
                color = if (level > 0f) color else Palette.Outline,
                topLeft = Offset(i * gap + (gap - barWidth) / 2, (size.height - h) / 2),
                size = Size(barWidth, h),
                cornerRadius = CornerRadius(barWidth / 2),
            )
        }
    }
}
