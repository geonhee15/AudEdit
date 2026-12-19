package io.github.geonhee15.audedit.ui.instruments

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.geonhee15.audedit.audio.LiveSynth
import io.github.geonhee15.audedit.audio.SAMPLE_RATE
import io.github.geonhee15.audedit.audio.TimedEvent
import io.github.geonhee15.audedit.audio.renderEvents
import io.github.geonhee15.audedit.model.formatTime
import io.github.geonhee15.audedit.ui.common.GradientButton
import io.github.geonhee15.audedit.ui.common.appSwitchColors
import io.github.geonhee15.audedit.ui.editor.DialogHeader
import io.github.geonhee15.audedit.ui.editor.EditorController
import io.github.geonhee15.audedit.ui.editor.FullScreenDialog
import io.github.geonhee15.audedit.ui.editor.RoundAction
import io.github.geonhee15.audedit.ui.theme.Palette
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class PianoState { Idle, Recording, Done }

@Composable
fun PianoScreen(c: EditorController, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val synth = remember { LiveSynth(context) }
    val pressed = remember { mutableStateMapOf<Int, Int>() }
    val events = remember { ArrayList<TimedEvent>() }
    var octave by remember { mutableIntStateOf(3) }
    var state by remember { mutableStateOf(PianoState.Idle) }
    var startNanos by remember { mutableLongStateOf(0L) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var total by remember { mutableLongStateOf(0L) }
    var startAt by remember { mutableLongStateOf(0L) }
    var monitor by remember { mutableStateOf(false) }
    var previewJob by remember { mutableStateOf<Job?>(null) }
    val hasProjectAudio = c.project.clipCount > 0
    val takeNumber = remember { c.project.tracks.sumOf { t -> t.clips.count { it.name.startsWith("피아노") } } + 1 }

    fun now(): Long = (System.nanoTime() - startNanos) * SAMPLE_RATE / 1_000_000_000L

    fun noteOn(note: Int, velocity: Float) {
        synth.noteOn(note, velocity)
        pressed[note] = (pressed[note] ?: 0) + 1
        if (state == PianoState.Recording) events.add(TimedEvent(now(), TimedEvent.NOTE_ON, note, velocity))
    }

    fun noteOff(note: Int) {
        val count = (pressed[note] ?: 0) - 1
        if (count > 0) {
            pressed[note] = count
            return
        }
        pressed.remove(note)
        synth.noteOff(note)
        if (state == PianoState.Recording) events.add(TimedEvent(now(), TimedEvent.NOTE_OFF, note))
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        synth.allOff()
    }

    fun startRecording() {
        stopPreview()
        events.clear()
        if (monitor && hasProjectAudio) c.play()
        startAt = c.playhead
        startNanos = System.nanoTime()
        elapsed = 0
        // Keys already held down carry over into the take.
        for (note in pressed.keys.toList()) events.add(TimedEvent(0, TimedEvent.NOTE_ON, note, 0.8f))
        state = PianoState.Recording
    }

    fun stopRecording() {
        val end = now()
        for (note in pressed.keys.toList()) events.add(TimedEvent(end, TimedEvent.NOTE_OFF, note))
        c.pause()
        if (events.none { it.type == TimedEvent.NOTE_ON }) {
            events.clear()
            state = PianoState.Idle
            c.message = "연주한 음이 없어요"
        } else {
            // Leave room for the last notes to ring out.
            total = end + (SAMPLE_RATE * 1.5).toLong()
            elapsed = total
            state = PianoState.Done
        }
    }

    fun close() {
        stopPreview()
        c.pause()
        onDismiss()
    }

    DisposableEffect(Unit) {
        synth.start()
        onDispose {
            previewJob?.cancel()
            synth.stop()
        }
    }
    DisposableEffect(state) {
        view.keepScreenOn = state == PianoState.Recording
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(state) {
        while (state == PianoState.Recording) {
            withFrameNanos { }
            elapsed = now()
        }
    }

    FullScreenDialog(onDismiss = { if (state != PianoState.Recording) close() }) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val keyboardHeight = (maxHeight * 0.42f).coerceIn(140.dp, 270.dp)
            Column(Modifier.fillMaxSize()) {
                DialogHeader("피아노", onClose = { close() }) {
                    OctaveButton(Icons.Rounded.Remove, octave > 1) { octave-- }
                    Text(
                        "C$octave",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp),
                    )
                    OctaveButton(Icons.Rounded.Add, octave < 6) { octave++ }
                    Spacer(Modifier.width(10.dp))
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
                        formatTime(elapsed),
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = if (state == PianoState.Recording) Palette.Red else Palette.Text,
                    )
                    Text(
                        when (state) {
                            PianoState.Idle -> "자유롭게 연주하거나, 녹음을 눌러 담아보세요"
                            PianoState.Recording -> "녹음 중…"
                            PianoState.Done -> "녹음 완료"
                        },
                        color = Palette.TextDim,
                        fontSize = 13.sp,
                    )
                    if (state == PianoState.Idle && hasProjectAudio) {
                        Spacer(Modifier.height(14.dp))
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Palette.Surface)
                                .clickable { monitor = !monitor }
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("프로젝트 들으면서 녹음", fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                            Switch(
                                checked = monitor,
                                onCheckedChange = { monitor = it },
                                colors = appSwitchColors(),
                            )
                        }
                    }
                }

                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                ) {
                    when (state) {
                        PianoState.Idle -> RoundAction(Icons.Rounded.FiberManualRecord, "녹음", Palette.Red, 58.dp) { startRecording() }
                        PianoState.Recording -> RoundAction(Icons.Rounded.Stop, "정지", Palette.Red, 58.dp) { stopRecording() }
                        PianoState.Done -> {
                            RoundAction(
                                if (previewJob != null) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                                if (previewJob != null) "정지" else "들어보기",
                                Palette.SurfaceHigher, 52.dp,
                            ) {
                                if (previewJob != null) {
                                    stopPreview()
                                } else {
                                    val take = events.sortedBy { it.frame }
                                    previewJob = scope.launch {
                                        val begin = System.nanoTime()
                                        for (e in take) {
                                            val wait = e.frame * 1000L / SAMPLE_RATE - (System.nanoTime() - begin) / 1_000_000L
                                            if (wait > 0) delay(wait)
                                            if (e.type == TimedEvent.NOTE_ON) synth.noteOn(e.value, e.velocity) else synth.noteOff(e.value)
                                        }
                                        delay(1200)
                                        previewJob = null
                                    }
                                }
                            }
                            RoundAction(Icons.Rounded.Refresh, "다시", Palette.SurfaceHigher, 52.dp) {
                                stopPreview()
                                events.clear()
                                elapsed = 0
                                state = PianoState.Idle
                            }
                            GradientButton(
                                text = "프로젝트에 추가",
                                onClick = {
                                    stopPreview()
                                    val take = events.toList()
                                    val length = total
                                    c.addRendered("피아노 $takeNumber", "피아노", at = startAt) { sink ->
                                        renderEvents(take, length, sink, fadeOutFrames = 4000)
                                    }
                                    onDismiss()
                                },
                                modifier = Modifier.weight(1f),
                                height = 52.dp,
                            )
                        }
                    }
                }

                Keyboard(
                    baseNote = 12 * (octave + 1),
                    pressed = pressed,
                    onNoteOn = ::noteOn,
                    onNoteOff = ::noteOff,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(keyboardHeight),
                )
            }
        }
    }
}

@Composable
private fun OctaveButton(icon: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Palette.SurfaceHigh)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = "옥타브", tint = if (enabled) Palette.Text else Palette.TextFaint, modifier = Modifier.size(18.dp))
    }
}

private val WHITE_OFFSETS = intArrayOf(0, 2, 4, 5, 7, 9, 11)

/** White keys that have a black key on their right-hand side. */
private fun hasSharp(whiteIndex: Int) = when (whiteIndex % 7) {
    0, 1, 3, 4, 5 -> true
    else -> false
}

private fun whiteNote(base: Int, index: Int) = base + 12 * (index / 7) + WHITE_OFFSETS[index % 7]

private const val BLACK_WIDTH = 0.62f
private const val BLACK_HEIGHT = 0.6f

@Composable
private fun Keyboard(
    baseNote: Int,
    pressed: Map<Int, Int>,
    onNoteOn: (Int, Float) -> Unit,
    onNoteOff: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val base by rememberUpdatedState(baseNote)
    val noteOn by rememberUpdatedState(onNoteOn)
    val noteOff by rememberUpdatedState(onNoteOff)
    val measurer = rememberTextMeasurer()

    Canvas(
        modifier
            .background(Color(0xFF07080B))
            .pointerInput(Unit) {
                val minKey = 46.dp.toPx()

                fun noteAt(p: Offset): Int {
                    val count = (size.width / minKey).toInt().coerceIn(7, 22)
                    val keyW = size.width.toFloat() / count
                    if (p.y < size.height * BLACK_HEIGHT) {
                        val boundary = (p.x / keyW).roundToInt()
                        if (boundary in 1 until count && hasSharp(boundary - 1) &&
                            abs(p.x - boundary * keyW) < keyW * BLACK_WIDTH / 2
                        ) {
                            return whiteNote(base, boundary - 1) + 1
                        }
                    }
                    return whiteNote(base, (p.x / keyW).toInt().coerceIn(0, count - 1))
                }

                awaitPointerEventScope {
                    val held = HashMap<PointerId, Int>()
                    while (true) {
                        val event = awaitPointerEvent()
                        for (change in event.changes) {
                            if (change.pressed) {
                                val note = noteAt(change.position)
                                val previous = held[change.id]
                                if (previous != note) {
                                    // Sliding onto another key plays it, like a glissando.
                                    if (previous != null) noteOff(previous)
                                    held[change.id] = note
                                    // Striking lower on the key plays louder.
                                    val velocity = 0.45f + 0.55f * (change.position.y / size.height).coerceIn(0f, 1f)
                                    noteOn(note, velocity)
                                }
                                change.consume()
                            } else {
                                held.remove(change.id)?.let { noteOff(it) }
                            }
                        }
                    }
                }
            }
    ) {
        val count = (size.width / 46.dp.toPx()).toInt().coerceIn(7, 22)
        val keyW = size.width / count
        val gap = 1.5.dp.toPx()
        val radius = CornerRadius(7.dp.toPx())
        val labelStyle = TextStyle(color = Color(0xFF8A8FA3), fontSize = 10.sp, fontWeight = FontWeight.Medium)

        for (i in 0 until count) {
            val note = whiteNote(base, i)
            val down = pressed.containsKey(note)
            drawRoundRect(
                color = if (down) Color(0xFFC9B8FF) else Color(0xFFF4F5FA),
                topLeft = Offset(i * keyW + gap / 2, 0f),
                size = Size(keyW - gap, size.height - gap),
                cornerRadius = radius,
            )
            if (i % 7 == 0) {
                val label = measurer.measure("C${note / 12 - 1}", labelStyle)
                drawText(label, topLeft = Offset(i * keyW + (keyW - label.size.width) / 2, size.height - label.size.height - 10.dp.toPx()))
            }
        }
        val blackW = keyW * BLACK_WIDTH
        val blackH = size.height * BLACK_HEIGHT
        for (i in 0 until count - 1) {
            if (!hasSharp(i)) continue
            val note = whiteNote(base, i) + 1
            val down = pressed.containsKey(note)
            drawRoundRect(
                color = if (down) Palette.Violet else Color(0xFF15161D),
                topLeft = Offset((i + 1) * keyW - blackW / 2, 0f),
                size = Size(blackW, blackH),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
        }
    }
}
