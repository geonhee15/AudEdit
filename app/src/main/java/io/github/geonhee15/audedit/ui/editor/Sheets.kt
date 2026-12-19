package io.github.geonhee15.audedit.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.geonhee15.audedit.audio.FX_ECHO
import io.github.geonhee15.audedit.audio.FX_NONE
import io.github.geonhee15.audedit.audio.FX_PHONE
import io.github.geonhee15.audedit.audio.FX_REVERB
import io.github.geonhee15.audedit.audio.FX_ROBOT
import io.github.geonhee15.audedit.audio.RenderParams
import io.github.geonhee15.audedit.audio.SAMPLE_RATE
import io.github.geonhee15.audedit.model.Clip
import io.github.geonhee15.audedit.model.formatTime
import io.github.geonhee15.audedit.ui.common.GradientButton
import io.github.geonhee15.audedit.ui.common.appSwitchColors
import io.github.geonhee15.audedit.ui.common.Pill
import io.github.geonhee15.audedit.ui.common.SheetTitle
import io.github.geonhee15.audedit.ui.common.TextInputDialog
import io.github.geonhee15.audedit.ui.common.ToolButton
import io.github.geonhee15.audedit.ui.theme.Palette
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Surface,
        contentColor = Palette.Text,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 20.dp),
            content = content,
        )
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = Color.White,
    activeTrackColor = Palette.Violet,
    inactiveTrackColor = Palette.SurfaceHigher,
    activeTickColor = Color.Transparent,
    inactiveTickColor = Color.Transparent,
)

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    onFinished: () -> Unit = {},
    steps: Int = 0,
) {
    Column(Modifier.padding(horizontal = 22.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(valueText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onChange,
            onValueChangeFinished = onFinished,
            valueRange = range,
            steps = steps,
            colors = sliderColors(),
        )
    }
}

// ------------------------------------------------------------------ add audio

@Composable
fun AddAudioSheet(
    onDismiss: () -> Unit,
    onFile: () -> Unit,
    onRecord: () -> Unit,
    onDrums: () -> Unit,
    onPiano: () -> Unit,
) {
    Sheet(onDismiss) {
        SheetTitle("오디오 추가", "재생 헤드 위치에 새 클립으로 들어가요")
        Spacer(Modifier.height(14.dp))
        AddOption(Icons.Rounded.FolderOpen, Palette.Cyan, "파일에서 가져오기", "기기에 있는 음악·녹음·영상의 소리", onFile)
        AddOption(Icons.Rounded.Mic, Palette.Red, "녹음하기", "지금 바로 녹음해서 추가", onRecord)
        AddOption(Icons.Rounded.Album, Palette.Amber, "드럼", "16스텝 시퀀서로 비트 만들기", onDrums)
        AddOption(Icons.Rounded.Piano, Palette.Violet, "피아노", "건반을 연주해서 녹음", onPiano)
    }
}

@Composable
private fun AddOption(icon: ImageVector, color: Color, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(15.dp))
                .background(color.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(25.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = Palette.TextDim, fontSize = 13.sp)
        }
    }
}

// ------------------------------------------------------------------ speed

@Composable
fun SpeedSheet(c: EditorController, clip: Clip, onDismiss: () -> Unit) {
    var speed by remember { mutableFloatStateOf(clip.speed) }
    var keepPitch by remember { mutableStateOf(clip.keepPitch) }
    val newLength = ((clip.srcEnd - clip.srcStart) / speed.toDouble()).toLong()

    Sheet(onDismiss) {
        SheetTitle("속도", "길이 ${formatTime(clip.length)}  →  ${formatTime(newLength)}")
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (preset in listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)) {
                Pill(formatSpeed(preset), abs(speed - preset) < 0.001f, { speed = preset })
            }
        }
        Spacer(Modifier.height(14.dp))
        LabeledSlider(
            label = "배속",
            valueText = formatSpeed(speed),
            value = speed,
            range = 0.25f..4f,
            onChange = { speed = (it * 20).roundToInt() / 20f },
        )
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { keepPitch = !keepPitch }
                .padding(horizontal = 22.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("음정 유지", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(
                    if (keepPitch) "빠르거나 느려져도 원래 음 높이 그대로" else "테이프처럼 속도에 따라 음 높이도 변해요",
                    color = Palette.TextDim,
                    fontSize = 12.sp,
                )
            }
            Switch(
                checked = keepPitch,
                onCheckedChange = { keepPitch = it },
                colors = appSwitchColors(),
            )
        }
        Spacer(Modifier.height(14.dp))
        GradientButton(
            text = "적용",
            onClick = {
                c.applyParams(clip.id, RenderParams(speed, keepPitch, clip.pitch, clip.fx))
                onDismiss()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
        )
    }
}

// ------------------------------------------------------------------ pitch / voice changer

private class VoicePreset(val label: String, val pitch: Float, val fx: String = FX_NONE)

private val VOICE_PRESETS = listOf(
    VoicePreset("원래대로", 0f),
    VoicePreset("헬륨", 5f),
    VoicePreset("다람쥐", 9f),
    VoicePreset("굵은 목소리", -4f),
    VoicePreset("괴물", -9f),
    VoicePreset("로봇", 0f, FX_ROBOT),
    VoicePreset("무전기", 0f, FX_PHONE),
)

@Composable
fun PitchSheet(c: EditorController, clip: Clip, onDismiss: () -> Unit) {
    var pitch by remember { mutableFloatStateOf(clip.pitch) }
    var fx by remember { mutableStateOf(clip.fx) }

    Sheet(onDismiss) {
        SheetTitle("변조", "음 높이를 바꾸거나 효과를 입혀요")
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (preset in VOICE_PRESETS) {
                Pill(
                    preset.label,
                    abs(pitch - preset.pitch) < 0.001f && fx == preset.fx,
                    {
                        pitch = preset.pitch
                        fx = preset.fx
                    },
                    color = Palette.Pink,
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        LabeledSlider(
            label = "음 높이 (반음)",
            valueText = if (pitch == 0f) "0" else formatPitch(pitch),
            value = pitch,
            range = -12f..12f,
            steps = 23,
            onChange = { pitch = it.roundToInt().toFloat() },
        )
        Text("효과", color = Palette.TextDim, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 22.dp))
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (option in listOf(FX_NONE, FX_ROBOT, FX_ECHO, FX_PHONE, FX_REVERB)) {
                Pill(fxLabel(option), fx == option, { fx = option }, color = Palette.Cyan)
            }
        }
        Spacer(Modifier.height(20.dp))
        GradientButton(
            text = "적용",
            onClick = {
                c.applyParams(clip.id, RenderParams(clip.speed, clip.keepPitch, pitch, fx))
                onDismiss()
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
        )
    }
}

// ------------------------------------------------------------------ volume & fades

@Composable
fun VolumeSheet(c: EditorController, clipId: String, onDismiss: () -> Unit) {
    val clip = c.project.findClip(clipId) ?: return
    val maxFade = (clip.length / 2f / SAMPLE_RATE).coerceIn(0.05f, 10f)
    val finish = { c.endGesture() }

    Sheet({
        c.endGesture()
        onDismiss()
    }) {
        SheetTitle("볼륨 · 페이드", clip.name)
        Spacer(Modifier.height(14.dp))
        LabeledSlider(
            label = "볼륨",
            valueText = "${(clip.gain * 100).roundToInt()}%",
            value = clip.gain,
            range = 0f..2f,
            onChange = { v ->
                c.beginGesture()
                c.updateClip(clipId) { it.copy(gain = (v * 100).roundToInt() / 100f) }
            },
            onFinished = finish,
        )
        LabeledSlider(
            label = "페이드 인",
            valueText = String.format(java.util.Locale.US, "%.1f초", clip.fadeIn.toFloat() / SAMPLE_RATE),
            value = clip.fadeIn.toFloat() / SAMPLE_RATE,
            range = 0f..maxFade,
            onChange = { v ->
                c.beginGesture()
                c.updateClip(clipId) { it.copy(fadeIn = (v * SAMPLE_RATE).toLong()) }
            },
            onFinished = finish,
        )
        LabeledSlider(
            label = "페이드 아웃",
            valueText = String.format(java.util.Locale.US, "%.1f초", clip.fadeOut.toFloat() / SAMPLE_RATE),
            value = clip.fadeOut.toFloat() / SAMPLE_RATE,
            range = 0f..maxFade,
            onChange = { v ->
                c.beginGesture()
                c.updateClip(clipId) { it.copy(fadeOut = (v * SAMPLE_RATE).toLong()) }
            },
            onFinished = finish,
        )
    }
}

// ------------------------------------------------------------------ layer settings

@Composable
fun TrackSheet(c: EditorController, trackId: String, onDismiss: () -> Unit) {
    val track = c.project.tracks.firstOrNull { it.id == trackId } ?: return
    val index = c.project.tracks.indexOf(track)
    var renaming by remember { mutableStateOf(false) }
    val finish = { c.endGesture() }

    Sheet({
        c.endGesture()
        onDismiss()
    }) {
        SheetTitle(track.name, "클립 ${track.clips.size}개")
        Spacer(Modifier.height(14.dp))
        LabeledSlider(
            label = "레이어 볼륨",
            valueText = "${(track.volume * 100).roundToInt()}%",
            value = track.volume,
            range = 0f..1.5f,
            onChange = { v ->
                c.beginGesture()
                c.updateTrack(trackId) { it.copy(volume = (v * 100).roundToInt() / 100f) }
            },
            onFinished = finish,
        )
        LabeledSlider(
            label = "좌우 밸런스",
            valueText = when {
                abs(track.pan) < 0.03f -> "가운데"
                track.pan < 0 -> "왼쪽 ${(-track.pan * 100).roundToInt()}"
                else -> "오른쪽 ${(track.pan * 100).roundToInt()}"
            },
            value = track.pan,
            range = -1f..1f,
            onChange = { v ->
                c.beginGesture()
                c.updateTrack(trackId) { it.copy(pan = if (abs(v) < 0.06f) 0f else (v * 100).roundToInt() / 100f) }
            },
            onFinished = finish,
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ToolButton(Icons.Rounded.Edit, "이름 바꾸기", { renaming = true })
            ToolButton(Icons.Rounded.ArrowUpward, "위로", { c.moveTrack(trackId, -1) }, enabled = index > 0)
            ToolButton(Icons.Rounded.ArrowDownward, "아래로", { c.moveTrack(trackId, 1) }, enabled = index < c.project.tracks.size - 1)
            ToolButton(
                Icons.Rounded.DeleteOutline, "레이어 삭제",
                {
                    onDismiss()
                    c.removeTrack(trackId)
                },
                tint = Palette.Red,
            )
        }
    }

    if (renaming) {
        TextInputDialog(
            title = "레이어 이름",
            initial = track.name,
            confirmLabel = "저장",
            onDismiss = { renaming = false },
            onConfirm = { name ->
                c.commit(c.project.mapTrack(trackId) { it.copy(name = name) })
                renaming = false
            },
        )
    }
}

// ------------------------------------------------------------------ export

@Composable
fun ExportSheet(c: EditorController, onDismiss: () -> Unit) {
    var format by remember { mutableStateOf("m4a") }
    Sheet(onDismiss) {
        SheetTitle("내보내기", "모든 레이어를 하나의 파일로 합쳐요  ·  ${formatTime(c.project.length, tenths = false)}")
        Spacer(Modifier.height(16.dp))
        FormatOption("M4A (AAC)", "용량이 작아 공유하기 좋아요", format == "m4a") { format = "m4a" }
        FormatOption("WAV", "무손실 원본 음질, 용량이 커요", format == "wav") { format = "wav" }
        Spacer(Modifier.height(18.dp))
        GradientButton(
            text = "내보내기",
            onClick = {
                onDismiss()
                c.export(format)
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
        )
    }
}

@Composable
private fun FormatOption(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 22.dp, vertical = 5.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Palette.Violet.copy(alpha = 0.18f) else Palette.SurfaceHigh)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, color = Palette.TextDim, fontSize = 12.sp)
        }
        Box(
            Modifier
                .size(20.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (selected) Palette.Violet else Palette.SurfaceHigher),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.White)
                )
            }
        }
    }
}
