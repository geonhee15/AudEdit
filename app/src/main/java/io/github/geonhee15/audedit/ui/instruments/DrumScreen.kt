package io.github.geonhee15.audedit.ui.instruments

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.geonhee15.audedit.audio.DRUM_COUNT
import io.github.geonhee15.audedit.audio.DRUM_NAMES
import io.github.geonhee15.audedit.audio.DRUM_STEPS
import io.github.geonhee15.audedit.audio.LiveSynth
import io.github.geonhee15.audedit.audio.drumPatternEvents
import io.github.geonhee15.audedit.audio.renderEvents
import io.github.geonhee15.audedit.ui.common.GradientButton
import io.github.geonhee15.audedit.ui.common.Pill
import io.github.geonhee15.audedit.ui.editor.DialogHeader
import io.github.geonhee15.audedit.ui.editor.EditorController
import io.github.geonhee15.audedit.ui.editor.FullScreenDialog
import io.github.geonhee15.audedit.ui.editor.RoundAction
import io.github.geonhee15.audedit.ui.theme.Palette
import io.github.geonhee15.audedit.ui.theme.trackColor
import kotlin.math.roundToInt

private fun emptyPattern() = Array(DRUM_COUNT) { BooleanArray(DRUM_STEPS) }

/** Builds a pattern from one string per drum: 'x' is a hit, anything else a rest. */
private fun pattern(vararg rows: String): Array<BooleanArray> =
    Array(DRUM_COUNT) { d -> BooleanArray(DRUM_STEPS) { s -> rows.getOrNull(d)?.getOrNull(s) == 'x' } }

private val DRUM_PRESETS = listOf(
    "기본" to pattern(
        "x.......x.......",
        "....x.......x...",
        "x.x.x.x.x.x.x.x.",
    ),
    "힙합" to pattern(
        "x.....x...x.....",
        "....x.......x...",
        "x.x.x.x.x.x.x.xx",
        "................",
        "....x.......x...",
    ),
    "댄스" to pattern(
        "x...x...x...x...",
        "....x.......x...",
        "................",
        "..x...x...x...x.",
        "............x...",
    ),
    "록" to pattern(
        "x.......x.x.....",
        "....x.......x...",
        "x.x.x.x.x.x.x.x.",
        "................",
        "................",
        "..............x.",
        ".............x..",
        "x...............",
    ),
)

@Composable
fun DrumScreen(c: EditorController, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val synth = remember { LiveSynth(context) }
    var grid by remember { mutableStateOf(DRUM_PRESETS[0].second.map { it.copyOf() }.toTypedArray()) }
    var bpm by remember { mutableFloatStateOf(100f) }
    var repeats by remember { mutableIntStateOf(2) }
    var playing by remember { mutableStateOf(false) }
    var step by remember { mutableIntStateOf(-1) }
    val hasHits = grid.any { row -> row.any { it } }

    DisposableEffect(Unit) {
        synth.start()
        onDispose { synth.stop() }
    }
    // Keep the running sequencer in step with edits.
    LaunchedEffect(grid, bpm, playing) {
        if (playing) synth.setSequence(grid, bpm) else synth.setSequence(null, bpm)
    }
    LaunchedEffect(playing) {
        while (playing) {
            withFrameNanos { }
            step = synth.currentStep
        }
        step = -1
    }

    fun toggle(drum: Int, index: Int) {
        val next = Array(DRUM_COUNT) { grid[it].copyOf() }
        next[drum][index] = !next[drum][index]
        if (next[drum][index] && !playing) synth.drum(drum)
        grid = next
    }

    FullScreenDialog(onDismiss) {
        Column(Modifier.fillMaxSize()) {
            DialogHeader("드럼", onClose = onDismiss) {
                TextButton(onClick = { grid = emptyPattern() }) { Text("지우기", color = Palette.TextDim) }
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
            ) {
                Row(
                    Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for ((name, preset) in DRUM_PRESETS) {
                        Pill(name, grid.contentDeepEquals(preset), { grid = preset.map { it.copyOf() }.toTypedArray() }, color = Palette.Amber)
                    }
                }
                Spacer(Modifier.height(14.dp))

                Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (drum in 0 until DRUM_COUNT) {
                        DrumRow(
                            name = DRUM_NAMES[drum],
                            color = trackColor(drum),
                            row = grid[drum],
                            activeStep = step,
                            onLabel = { synth.drum(drum) },
                            onToggle = { toggle(drum, it) },
                        )
                    }
                }
                Spacer(Modifier.height(18.dp))

                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(74.dp)) {
                        Text("템포", color = Palette.TextDim, fontSize = 12.sp)
                        Text("${bpm.roundToInt()} BPM", fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                    Stepper(Icons.Rounded.Remove) { bpm = (bpm - 1).coerceAtLeast(60f) }
                    Slider(
                        value = bpm,
                        onValueChange = { bpm = it.roundToInt().toFloat() },
                        valueRange = 60f..200f,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Palette.Amber,
                            inactiveTrackColor = Palette.SurfaceHigher,
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 6.dp),
                    )
                    Stepper(Icons.Rounded.Add) { bpm = (bpm + 1).coerceAtMost(200f) }
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(74.dp)) {
                        Text("길이", color = Palette.TextDim, fontSize = 12.sp)
                        Text("${repeats}마디", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in listOf(1, 2, 4, 8)) {
                            Pill("$option", repeats == option, { repeats = option }, color = Palette.Amber)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RoundAction(
                    if (playing) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    if (playing) "정지" else "미리듣기",
                    Palette.SurfaceHigher, 54.dp,
                ) { playing = !playing }
                GradientButton(
                    text = "프로젝트에 추가",
                    enabled = hasHits,
                    onClick = {
                        val snapshot = Array(DRUM_COUNT) { grid[it].copyOf() }
                        val tempo = bpm
                        val bars = repeats
                        c.addRendered("드럼 ${tempo.roundToInt()}BPM", "드럼") { sink ->
                            val (events, total) = drumPatternEvents(snapshot, tempo, bars)
                            renderEvents(events, total, sink, fadeOutFrames = 220)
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

@Composable
private fun DrumRow(
    name: String,
    color: Color,
    row: BooleanArray,
    activeStep: Int,
    onLabel: () -> Unit,
    onToggle: (Int) -> Unit,
) {
    Row(Modifier.height(36.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .width(58.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(color.copy(alpha = 0.16f))
                .clickable(onClick = onLabel)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(name, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Clip)
        }
        Spacer(Modifier.width(5.dp))
        Row(
            Modifier
                .weight(1f)
                .fillMaxHeight()
        ) {
            for (s in 0 until DRUM_STEPS) {
                val on = row[s]
                val current = s == activeStep
                val beat = (s / 4) % 2 == 0
                val shape = RoundedCornerShape(6.dp)
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        // A little extra air between beats makes the grid readable.
                        .padding(start = if (s % 4 == 0 && s > 0) 3.dp else 1.dp, end = 1.dp)
                        .clip(shape)
                        .background(
                            when {
                                on -> color
                                beat -> Palette.SurfaceHigher
                                else -> Palette.SurfaceHigh
                            }
                        )
                        .border(1.5.dp, if (current) Color.White else Color.Transparent, shape)
                        .clickable { onToggle(s) }
                )
            }
        }
    }
}

@Composable
private fun Stepper(icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Box(
        Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(Palette.SurfaceHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Palette.Text, modifier = Modifier.size(18.dp))
    }
}
