package io.github.geonhee15.audedit.ui.editor

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FitScreen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import io.github.geonhee15.audedit.model.formatTime
import io.github.geonhee15.audedit.ui.common.BusyOverlay
import io.github.geonhee15.audedit.ui.common.GradientButton
import io.github.geonhee15.audedit.ui.common.TextInputDialog
import io.github.geonhee15.audedit.ui.common.ToolButton
import io.github.geonhee15.audedit.ui.instruments.DrumScreen
import io.github.geonhee15.audedit.ui.instruments.PianoScreen
import io.github.geonhee15.audedit.ui.theme.Palette

private enum class Panel { None, Add, Speed, Pitch, Volume, Track, Export, Record, Drums, Piano }

@Composable
fun EditorScreen(c: EditorController, onBack: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var panel by remember { mutableStateOf(Panel.None) }
    var trackId by remember { mutableStateOf<String?>(null) }
    var renamingProject by remember { mutableStateOf(false) }
    var renamingClip by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    BackHandler(onBack = onBack)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        c.importUris(uris)
    }
    val saveWav = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-wav")) { uri ->
        val result = c.exportResult
        if (uri != null && result != null) c.saveToUri(result, uri)
    }
    val saveM4a = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/mp4")) { uri ->
        val result = c.exportResult
        if (uri != null && result != null) c.saveToUri(result, uri)
    }

    // Drive the playhead from the audio clock and keep it on screen.
    LaunchedEffect(c.isPlaying) {
        while (c.isPlaying) {
            withFrameNanos { }
            c.playhead = c.engine.position
            val x = c.frameToScreen(c.playhead)
            if (x > c.viewportWidth * 0.9f || x < 0f) {
                c.scrollX = (c.frameToPx(c.playhead) - c.viewportWidth * 0.1f).coerceAtLeast(0f)
            }
        }
    }
    DisposableEffect(c.isPlaying) {
        view.keepScreenOn = c.isPlaying
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(c.message) {
        val text = c.message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        if (c.message == text) c.message = null
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.Background)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            TopBar(c, onBack = onBack, onRename = { renamingProject = true }, onExport = { panel = Panel.Export })
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                Timeline(
                    c,
                    onTrackSettings = {
                        trackId = it.id
                        panel = Panel.Track
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                if (c.project.clipCount == 0) EmptyHint(Modifier.align(Alignment.Center))
            }
            AnimatedVisibility(
                visible = c.selectedClip != null,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                ClipToolbar(
                    c,
                    onSpeed = { panel = Panel.Speed },
                    onPitch = { panel = Panel.Pitch },
                    onVolume = { panel = Panel.Volume },
                    onRename = { renamingClip = true },
                )
            }
            TransportBar(c, onAdd = { panel = Panel.Add })
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(bottom = 96.dp),
        ) { data ->
            Snackbar(containerColor = Palette.SurfaceHigher, contentColor = Palette.Text, shape = RoundedCornerShape(14.dp)) {
                Text(data.visuals.message)
            }
        }

        val close = { panel = Panel.None }
        when (panel) {
            Panel.Add -> AddAudioSheet(
                onDismiss = close,
                onFile = {
                    close()
                    importLauncher.launch(arrayOf("audio/*", "video/*", "application/ogg"))
                },
                onRecord = {
                    c.pause()
                    panel = Panel.Record
                },
                onDrums = {
                    c.pause()
                    panel = Panel.Drums
                },
                onPiano = {
                    c.pause()
                    panel = Panel.Piano
                },
            )

            Panel.Speed -> c.selectedClip?.let { SpeedSheet(c, it, close) } ?: close()
            Panel.Pitch -> c.selectedClip?.let { PitchSheet(c, it, close) } ?: close()
            Panel.Volume -> c.selectedClip?.let { VolumeSheet(c, it.id, close) } ?: close()
            Panel.Track -> c.project.tracks.firstOrNull { it.id == trackId }?.let { TrackSheet(c, it.id, close) } ?: close()
            Panel.Export -> ExportSheet(c, close)
            Panel.Record -> RecordDialog(c, close)
            Panel.Drums -> DrumScreen(c, close)
            Panel.Piano -> PianoScreen(c, close)
            Panel.None -> {}
        }

        c.busy?.let { BusyOverlay(it.message, it.progress, onCancel = if (it.progress != null) c::cancelBusy else null) }
    }

    if (renamingProject) {
        TextInputDialog(
            title = "프로젝트 이름",
            initial = c.project.name,
            confirmLabel = "저장",
            onDismiss = { renamingProject = false },
            onConfirm = {
                c.renameProject(it)
                renamingProject = false
            },
        )
    }
    if (renamingClip) {
        val clip = c.selectedClip
        if (clip == null) {
            renamingClip = false
        } else {
            TextInputDialog(
                title = "클립 이름",
                initial = clip.name,
                confirmLabel = "저장",
                onDismiss = { renamingClip = false },
                onConfirm = {
                    c.renameClip(clip.id, it)
                    renamingClip = false
                },
            )
        }
    }

    c.exportResult?.let { result ->
        AlertDialog(
            onDismissRequest = { c.exportResult = null },
            containerColor = Palette.SurfaceHigh,
            title = { Text("내보내기 완료", fontWeight = FontWeight.SemiBold) },
            text = {
                Column {
                    Text(result.displayName, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "${formatTime(c.engine.graph.length, tenths = false)}  ·  ${formatSize(result.file.length())}",
                        color = Palette.TextDim,
                        fontSize = 13.sp,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        c.saveToMusic(result)
                        c.exportResult = null
                    } else if (result.mime == "audio/x-wav") {
                        saveWav.launch(result.displayName)
                    } else {
                        saveM4a.launch(result.displayName)
                    }
                }) { Text("기기에 저장") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { c.exportResult = null }) { Text("닫기", color = Palette.TextDim) }
                    TextButton(onClick = { share(context, result) }) { Text("공유") }
                }
            },
        )
    }
}

private fun share(context: Context, result: ExportResult) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", result.file)
        val intent = Intent(Intent.ACTION_SEND)
            .setType(result.mime)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, "오디오 공유"))
    }
}

private fun formatSize(bytes: Long): String =
    if (bytes >= 1_000_000) String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else "${(bytes / 1000).coerceAtLeast(1)} KB"

@Composable
private fun TopBar(c: EditorController, onBack: () -> Unit, onRename: () -> Unit, onExport: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "뒤로")
        }
        Column(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onRename)
                .padding(horizontal = 6.dp, vertical = 4.dp)
        ) {
            Text(c.project.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "레이어 ${c.project.tracks.size}  ·  ${formatTime(c.project.length, tenths = false)}",
                color = Palette.TextDim,
                fontSize = 11.sp,
                maxLines = 1,
            )
        }
        BarIcon(Icons.AutoMirrored.Rounded.Undo, "실행 취소", c.canUndo, c::undo)
        BarIcon(Icons.AutoMirrored.Rounded.Redo, "다시 실행", c.canRedo, c::redo)
        BarIcon(Icons.Rounded.FitScreen, "화면에 맞추기", c.project.length > 0, c::zoomToFit)
        BarIcon(Icons.Rounded.IosShare, "내보내기", c.project.clipCount > 0, onExport, tint = Palette.Cyan)
    }
}

@Composable
private fun BarIcon(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, tint: Color = Palette.Text) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(42.dp)) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier
            .size(22.dp)
            .alpha(if (enabled) 1f else 0.3f))
    }
}

@Composable
private fun EmptyHint(modifier: Modifier = Modifier) {
    Column(modifier.padding(start = HEADER_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = Palette.TextFaint, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(10.dp))
        Text(
            "아래 '오디오 추가'를 눌러\n파일을 불러오거나 녹음해 보세요",
            color = Palette.TextFaint,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun ClipToolbar(
    c: EditorController,
    onSpeed: () -> Unit,
    onPitch: () -> Unit,
    onVolume: () -> Unit,
    onRename: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        ToolButton(Icons.Rounded.ContentCut, "자르기", c::splitAtPlayhead)
        ToolButton(Icons.Rounded.Speed, "속도", onSpeed)
        ToolButton(Icons.Rounded.GraphicEq, "변조", onPitch)
        ToolButton(Icons.AutoMirrored.Rounded.VolumeUp, "볼륨·페이드", onVolume)
        ToolButton(Icons.Rounded.SwapHoriz, "역재생", c::toggleReverse)
        ToolButton(Icons.Rounded.ContentCopy, "복제", c::duplicateSelectedClip)
        ToolButton(Icons.Rounded.Edit, "이름", onRename)
        ToolButton(Icons.Rounded.DeleteOutline, "삭제", c::deleteSelectedClip, tint = Palette.Red)
    }
}

@Composable
private fun TransportBar(c: EditorController, onAdd: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Surface)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.width(92.dp)) {
            Text(
                formatTime(c.playhead),
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
            Text(
                "/ ${formatTime(c.project.length)}",
                color = Palette.TextDim,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
            )
        }
        IconButton(onClick = { c.seek(0); c.scrollX = 0f }) {
            Icon(Icons.Rounded.SkipPrevious, contentDescription = "처음으로", modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(2.dp))
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(Palette.AccentBrush)
                .clickable { c.togglePlay() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (c.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = if (c.isPlaying) "일시정지" else "재생",
                tint = Color.White,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.weight(1f))
        GradientButton(text = "오디오 추가", icon = Icons.Rounded.Add, onClick = onAdd, height = 48.dp, brush = Palette.WarmBrush)
    }
}
