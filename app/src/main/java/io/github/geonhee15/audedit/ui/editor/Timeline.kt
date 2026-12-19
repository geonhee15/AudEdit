package io.github.geonhee15.audedit.ui.editor

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.ZoomIn
import androidx.compose.material.icons.rounded.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.geonhee15.audedit.audio.PEAK_BUCKET
import io.github.geonhee15.audedit.audio.SAMPLE_RATE
import io.github.geonhee15.audedit.model.Clip
import io.github.geonhee15.audedit.model.Track
import io.github.geonhee15.audedit.ui.theme.Palette
import io.github.geonhee15.audedit.ui.theme.trackColor
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

val HEADER_WIDTH = 92.dp
val TRACK_HEIGHT = 76.dp
val RULER_HEIGHT = 30.dp
private val HANDLE_WIDTH = 22.dp
private val LEFT_PAD = 12.dp

private enum class Zone { Body, Left, Right }

private class Hit(val clip: Clip, val trackIndex: Int, val zone: Zone)

private enum class Mode { Pending, Pan, Zoom, Move, TrimLeft, TrimRight }

@Composable
fun Timeline(
    c: EditorController,
    onTrackSettings: (Track) -> Unit,
    modifier: Modifier = Modifier,
) {
    val vScroll = rememberScrollState()
    val measurer = rememberTextMeasurer()
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    Row(modifier.background(Palette.Background)) {
        Column(
            Modifier
                .width(HEADER_WIDTH)
                .fillMaxHeight()
                .background(Palette.Surface)
        ) {
            Row(
                Modifier
                    .height(RULER_HEIGHT)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                CornerButton(Icons.Rounded.ZoomOut, "축소") { c.zoomAround(1 / 1.5f) }
                CornerButton(Icons.Rounded.ZoomIn, "확대") { c.zoomAround(1.5f) }
            }
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(vScroll)
            ) {
                for (track in c.project.tracks) {
                    TrackHeader(
                        track = track,
                        selected = track.id == c.selectedTrackId,
                        onClick = { c.selectTrack(track.id) },
                        onMute = { c.toggleMute(track.id) },
                        onSolo = { c.toggleSolo(track.id) },
                        onSettings = {
                            c.selectTrack(track.id)
                            onTrackSettings(track)
                        },
                    )
                }
                Box(
                    Modifier
                        .height(TRACK_HEIGHT)
                        .fillMaxWidth()
                        .padding(8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, Palette.Outline, RoundedCornerShape(12.dp))
                        .clickable { c.addTrack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.Add, contentDescription = null, tint = Palette.TextDim, modifier = Modifier.size(18.dp))
                        Text("레이어", color = Palette.TextDim, fontSize = 11.sp)
                    }
                }
            }
        }

        val fling = remember { arrayOfNulls<Job>(1) }
        val leftPad = with(LocalDensity.current) { LEFT_PAD.toPx() }
        Canvas(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .clipToBounds()
                .onSizeChanged {
                    c.viewportWidth = it.width.toFloat().coerceAtLeast(1f)
                    c.leftPad = leftPad
                }
                .pointerInput(c) {
                    val rulerH = RULER_HEIGHT.toPx()
                    val trackH = TRACK_HEIGHT.toPx()
                    val handleW = HANDLE_WIDTH.toPx()
                    val slop = viewConfiguration.touchSlop
                    val longPress = viewConfiguration.longPressTimeoutMillis
                    val snapPx = 10.dp.toPx()

                    fun frameAt(x: Float): Long = c.screenToFrame(x).coerceAtLeast(0)

                    fun hitTest(p: Offset): Hit? {
                        val index = floor((p.y - rulerH + vScroll.value) / trackH).toInt()
                        val track = c.project.tracks.getOrNull(index) ?: return null
                        for (clip in track.clips.asReversed()) {
                            val x0 = c.frameToScreen(clip.start)
                            val x1 = x0 + c.frameToPx(clip.length)
                            val selected = clip.id == c.selectedClipId
                            val outside = if (selected) handleW * 0.6f else 0f
                            if (p.x < x0 - outside || p.x > x1 + outside) continue
                            if (!selected) return Hit(clip, index, Zone.Body)
                            val inside = minOf(handleW, (x1 - x0) / 3f)
                            return when {
                                p.x < x0 + inside -> Hit(clip, index, Zone.Left)
                                p.x > x1 - inside -> Hit(clip, index, Zone.Right)
                                else -> Hit(clip, index, Zone.Body)
                            }
                        }
                        return null
                    }

                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        fling[0]?.cancel()
                        val start = down.position

                        if (start.y < rulerH) {
                            // Scrub the playhead along the ruler.
                            c.scrubStart()
                            c.seek(frameAt(start.x))
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                c.seek(frameAt(change.position.x))
                                change.consume()
                            }
                            c.scrubEnd()
                            return@awaitEachGesture
                        }

                        val hit = hitTest(start)
                        val onSelected = hit != null && hit.clip.id == c.selectedClipId
                        var mode = Mode.Pending
                        var original: Clip? = hit?.clip
                        if (onSelected && hit.zone != Zone.Body) {
                            mode = if (hit.zone == Zone.Left) Mode.TrimLeft else Mode.TrimRight
                            c.beginGesture()
                        }
                        val velocity = VelocityTracker()
                        velocity.addPosition(down.uptimeMillis, start)
                        var last = start
                        var lastTime = down.uptimeMillis
                        var zoomDist = 1f
                        var zoomPx = c.pxPerSec
                        var zoomTime = 0f

                        while (true) {
                            val waitForLongPress = mode == Mode.Pending && hit != null && !onSelected
                            val event = if (waitForLongPress) {
                                val remaining = longPress - (lastTime - down.uptimeMillis)
                                withTimeoutOrNull(remaining.coerceAtLeast(1)) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }
                            if (event == null) {
                                // Long press on a clip: pick it up.
                                c.selectClip(hit!!.clip.id)
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                original = c.project.findClip(hit.clip.id)
                                mode = Mode.Move
                                c.beginGesture()
                                continue
                            }
                            val pressed = event.changes.filter { it.pressed }
                            if (pressed.isEmpty()) break
                            lastTime = pressed[0].uptimeMillis

                            if (pressed.size >= 2 && (mode == Mode.Pending || mode == Mode.Pan || mode == Mode.Zoom)) {
                                val a = pressed[0].position
                                val b = pressed[1].position
                                val dist = abs(a.x - b.x).coerceAtLeast(24f)
                                val cx = (a.x + b.x) / 2
                                if (mode != Mode.Zoom) {
                                    mode = Mode.Zoom
                                    zoomDist = dist
                                    zoomPx = c.pxPerSec
                                    zoomTime = (c.scrollX + cx - c.leftPad) / c.pxPerSec
                                } else {
                                    c.setZoom(zoomPx * dist / zoomDist, zoomTime, cx)
                                }
                                pressed.forEach { it.consume() }
                                continue
                            }

                            val change = pressed.firstOrNull { it.id == down.id } ?: pressed[0]
                            val pos = change.position
                            when (mode) {
                                Mode.Pending -> if ((pos - start).getDistance() > slop) {
                                    if (onSelected) {
                                        mode = Mode.Move
                                        c.beginGesture()
                                    } else {
                                        mode = Mode.Pan
                                    }
                                }

                                Mode.Pan -> {
                                    velocity.addPosition(change.uptimeMillis, pos)
                                    c.scrollBy(-(pos.x - last.x))
                                    vScroll.dispatchRawDelta(-(pos.y - last.y))
                                }

                                Mode.Zoom -> {
                                    // One finger lifted: carry on as a pan from here.
                                    mode = Mode.Pan
                                    velocity.resetTracking()
                                }

                                Mode.Move -> original?.let { o ->
                                    val threshold = c.pxToFrame(snapPx)
                                    var target = (o.start + c.pxToFrame(pos.x - start.x)).coerceAtLeast(0)
                                    val snappedStart = c.snap(target, o.id, threshold)
                                    if (snappedStart != target) {
                                        target = snappedStart
                                    } else {
                                        val snappedEnd = c.snap(target + o.length, o.id, threshold)
                                        if (snappedEnd != target + o.length) target = snappedEnd - o.length
                                    }
                                    val index = floor((pos.y - rulerH + vScroll.value) / trackH).toInt()
                                        .coerceIn(0, (c.project.tracks.size - 1).coerceAtLeast(0))
                                    c.moveClip(o.id, target, index)
                                }

                                Mode.TrimLeft, Mode.TrimRight -> original?.let { o ->
                                    val left = mode == Mode.TrimLeft
                                    val edge = if (left) o.start else o.end
                                    val target = edge + c.pxToFrame(pos.x - start.x)
                                    val snapped = c.snap(target, o.id, c.pxToFrame(snapPx))
                                    c.trimClip(o, left, snapped - edge)
                                }
                            }
                            last = pos
                            change.consume()
                        }

                        when (mode) {
                            Mode.Pending -> {
                                // A plain tap.
                                if (hit != null && !onSelected) {
                                    c.selectClip(hit.clip.id)
                                } else {
                                    if (hit == null) {
                                        c.selectClip(null)
                                        val index = floor((start.y - rulerH + vScroll.value) / trackH).toInt()
                                        c.project.tracks.getOrNull(index)?.let { c.selectTrack(it.id) }
                                    }
                                    c.seek(frameAt(start.x))
                                }
                            }

                            Mode.Pan -> {
                                val vx = velocity.calculateVelocity().x
                                if (abs(vx) > 300f) {
                                    fling[0] = scope.launch {
                                        var prev = 0f
                                        AnimationState(initialValue = 0f, initialVelocity = -vx)
                                            .animateDecay(exponentialDecay(frictionMultiplier = 1.4f)) {
                                                c.scrollBy(value - prev)
                                                prev = value
                                            }
                                    }
                                }
                            }

                            Mode.Move, Mode.TrimLeft, Mode.TrimRight -> c.endGesture()
                            Mode.Zoom -> {}
                        }
                    }
                }
        ) {
            drawTimeline(c, vScroll, measurer)
        }
    }
}

private fun DrawScope.drawTimeline(c: EditorController, vScroll: ScrollState, measurer: TextMeasurer) {
    val rulerH = RULER_HEIGHT.toPx()
    val trackH = TRACK_HEIGHT.toPx()
    val px = c.pxPerSec
    val sx = c.scrollX - c.leftPad
    val vy = vScroll.value.toFloat()
    val project = c.project

    // Pick the smallest "nice" grid interval that leaves room for a label.
    val minGap = 72.dp.toPx()
    val step = GRID_STEPS.firstOrNull { it * px >= minGap } ?: GRID_STEPS.last()
    val stepPx = step * px
    val firstTick = floor(sx / stepPx).toInt().coerceAtLeast(0)

    clipRect(top = rulerH) {
        project.tracks.forEachIndexed { i, track ->
            val y = rulerH + i * trackH - vy
            if (y > size.height || y + trackH < rulerH) return@forEachIndexed
            if (track.id == c.selectedTrackId) {
                drawRect(Color.White.copy(alpha = 0.035f), Offset(0f, y), Size(size.width, trackH))
            }
            drawLine(Palette.Outline.copy(alpha = 0.7f), Offset(0f, y + trackH), Offset(size.width, y + trackH), 1f)
        }
        var tick = firstTick
        while (true) {
            val x = tick * stepPx - sx
            if (x > size.width) break
            if (x >= 0f) drawLine(Color.White.copy(alpha = 0.05f), Offset(x, rulerH), Offset(x, size.height), 1f)
            tick++
        }
        // End-of-project marker.
        if (project.length > 0) {
            val endX = c.frameToScreen(project.length)
            if (endX in 0f..size.width) {
                drawLine(Palette.Violet.copy(alpha = 0.35f), Offset(endX, rulerH), Offset(endX, size.height), 2f)
            }
        }
        project.tracks.forEachIndexed { i, track ->
            val y = rulerH + i * trackH - vy
            if (y > size.height || y + trackH < rulerH) return@forEachIndexed
            // Draw the selected clip last so its handles stay on top.
            for (clip in track.clips) if (clip.id != c.selectedClipId) drawClip(c, clip, track, y, false, measurer)
            for (clip in track.clips) if (clip.id == c.selectedClipId) drawClip(c, clip, track, y, true, measurer)
        }
    }

    // Ruler.
    drawRect(Palette.Surface, Offset.Zero, Size(size.width, rulerH))
    drawLine(Palette.Outline, Offset(0f, rulerH), Offset(size.width, rulerH), 1f)
    val labelStyle = TextStyle(color = Palette.TextDim, fontSize = 10.sp)
    var tick = firstTick
    while (true) {
        val x = tick * stepPx - sx
        if (x > size.width) break
        if (x >= -stepPx) {
            drawLine(Palette.TextFaint, Offset(x, rulerH * 0.55f), Offset(x, rulerH), 1f)
            for (minor in 1..3) {
                val mx = x + stepPx * minor / 4f
                drawLine(Palette.Outline, Offset(mx, rulerH * 0.78f), Offset(mx, rulerH), 1f)
            }
            if (x >= -2f) {
                val label = measurer.measure(rulerLabel(tick * step, step), labelStyle, maxLines = 1)
                if (x + 5.dp.toPx() + label.size.width < size.width) {
                    drawText(label, topLeft = Offset(x + 5.dp.toPx(), (rulerH - label.size.height) / 2 - 2.dp.toPx()))
                }
            }
        }
        tick++
    }

    // Playhead.
    val playX = c.frameToScreen(c.playhead)
    if (playX >= -8f && playX <= size.width + 8f) {
        drawLine(Color.White, Offset(playX, rulerH * 0.5f), Offset(playX, size.height), 2.dp.toPx())
        val head = 6.dp.toPx()
        val path = Path().apply {
            moveTo(playX - head, rulerH * 0.3f)
            lineTo(playX + head, rulerH * 0.3f)
            lineTo(playX + head, rulerH * 0.62f)
            lineTo(playX, rulerH * 0.95f)
            lineTo(playX - head, rulerH * 0.62f)
            close()
        }
        drawPath(path, Color.White)
    }
}

private fun DrawScope.drawClip(
    c: EditorController,
    clip: Clip,
    track: Track,
    laneTop: Float,
    selected: Boolean,
    measurer: TextMeasurer,
) {
    val x0 = c.frameToScreen(clip.start)
    val w = c.frameToPx(clip.length).coerceAtLeast(2f)
    if (x0 > size.width || x0 + w < 0f) return
    val inset = 5.dp.toPx()
    val top = laneTop + inset
    val h = TRACK_HEIGHT.toPx() - inset * 2
    val base = trackColor(track.color)
    val dim = track.muted
    val color = if (dim) base.copy(alpha = 0.45f) else base
    val radius = CornerRadius(minOf(9.dp.toPx(), w / 2))

    drawRoundRect(base.copy(alpha = if (dim) 0.10f else if (selected) 0.34f else 0.22f), Offset(x0, top), Size(w, h), radius)

    val visLeft = maxOf(x0, 0f)
    val visRight = minOf(x0 + w, size.width)
    val labelH = 15.dp.toPx()

    clipRect(left = visLeft, top = top, right = visRight, bottom = top + h) {
        val peaks = c.peaks[c.pcmFile(clip).path]
        if (peaks != null && peaks.isNotEmpty()) {
            val bar = 3.dp.toPx()
            val mid = top + labelH + (h - labelH) / 2
            val amp = (h - labelH) / 2 - 3.dp.toPx()
            val gain = clip.gain.coerceIn(0f, 2f)
            val offset = c.pcmOffset(clip)
            val length = clip.length
            val framesPerPx = SAMPLE_RATE / c.pxPerSec
            val points = ArrayList<Offset>(((visRight - visLeft) / bar).toInt() * 2 + 4)
            var x = x0 + floor((visLeft - x0) / bar) * bar
            while (x < visRight) {
                val t0 = ((x - x0) * framesPerPx).toLong().coerceIn(0, length - 1)
                val t1 = ((x + bar - x0) * framesPerPx).toLong().coerceIn(t0 + 1, length)
                val f0 = if (clip.reversed) offset + length - t1 else offset + t0
                val f1 = if (clip.reversed) offset + length - t0 else offset + t1
                val b0 = (f0 / PEAK_BUCKET).toInt().coerceIn(0, peaks.size - 1)
                val b1 = ((f1 - 1) / PEAK_BUCKET).toInt().coerceIn(b0, peaks.size - 1)
                val stride = maxOf(1, (b1 - b0) / 24)
                var peak = 0
                var b = b0
                while (b <= b1) {
                    val v = peaks[b].toInt() and 0xFF
                    if (v > peak) peak = v
                    b += stride
                }
                val half = (peak / 255f * gain * amp).coerceIn(1f, amp)
                points.add(Offset(x + bar / 2, mid - half))
                points.add(Offset(x + bar / 2, mid + half))
                x += bar
            }
            drawPoints(points, PointMode.Lines, color, strokeWidth = bar * 0.55f, cap = StrokeCap.Round)
        }

        // Fades are shown as shaded ramps.
        if (clip.fadeIn > 0) {
            val fw = c.frameToPx(clip.fadeIn)
            val path = Path().apply {
                moveTo(x0, top)
                lineTo(x0 + fw, top)
                lineTo(x0, top + h)
                close()
            }
            drawPath(path, Color.Black.copy(alpha = 0.4f))
            drawLine(Color.White.copy(alpha = 0.7f), Offset(x0, top + h), Offset(x0 + fw, top), 1.5.dp.toPx())
        }
        if (clip.fadeOut > 0) {
            val fw = c.frameToPx(clip.fadeOut)
            val path = Path().apply {
                moveTo(x0 + w, top)
                lineTo(x0 + w - fw, top)
                lineTo(x0 + w, top + h)
                close()
            }
            drawPath(path, Color.Black.copy(alpha = 0.4f))
            drawLine(Color.White.copy(alpha = 0.7f), Offset(x0 + w - fw, top), Offset(x0 + w, top + h), 1.5.dp.toPx())
        }

        val textWidth = (visRight - visLeft - 14.dp.toPx()).roundToInt()
        if (textWidth > 30.dp.toPx()) {
            val layout = measurer.measure(
                clipLabel(clip),
                TextStyle(color = Color.White.copy(alpha = if (dim) 0.5f else 0.92f), fontSize = 10.sp, fontWeight = FontWeight.Medium),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = textWidth),
            )
            drawText(layout, topLeft = Offset(visLeft + 7.dp.toPx(), top + 3.dp.toPx()))
        }
    }

    if (selected) {
        drawRoundRect(Color.White, Offset(x0, top), Size(w, h), radius, style = Stroke(2.dp.toPx()))
        val gripW = 5.dp.toPx()
        val gripH = h * 0.42f
        val gy = top + (h - gripH) / 2
        val pad = 4.dp.toPx()
        if (w > gripW * 4 + pad * 2) {
            drawRoundRect(Color.White, Offset(x0 + pad, gy), Size(gripW, gripH), CornerRadius(gripW / 2))
            drawRoundRect(Color.White, Offset(x0 + w - pad - gripW, gy), Size(gripW, gripH), CornerRadius(gripW / 2))
        }
    }
}

private fun clipLabel(clip: Clip): String {
    val sb = StringBuilder(clip.name)
    if (abs(clip.speed - 1f) > 0.001f) sb.append("  ·  ").append(formatSpeed(clip.speed))
    if (abs(clip.pitch) > 0.001f) sb.append("  ·  ").append(formatPitch(clip.pitch))
    if (clip.fx != "none") sb.append("  ·  ").append(fxLabel(clip.fx))
    if (clip.reversed) sb.append("  ·  역재생")
    return sb.toString()
}

private fun rulerLabel(seconds: Float, step: Float): String {
    val total = (seconds * 10).roundToInt()
    val m = total / 600
    val s = (total / 10) % 60
    val t = total % 10
    val base = "$m:${s.toString().padStart(2, '0')}"
    return if (step < 1f) "$base.$t" else base
}

private val GRID_STEPS = floatArrayOf(0.1f, 0.2f, 0.5f, 1f, 2f, 5f, 10f, 15f, 30f, 60f, 120f, 300f, 600f)

@Composable
private fun CornerButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier
            .size(width = 40.dp, height = RULER_HEIGHT)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = Palette.TextDim, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun TrackHeader(
    track: Track,
    selected: Boolean,
    onClick: () -> Unit,
    onMute: () -> Unit,
    onSolo: () -> Unit,
    onSettings: () -> Unit,
) {
    Row(
        Modifier
            .height(TRACK_HEIGHT)
            .fillMaxWidth()
            .background(if (selected) Palette.SurfaceHigh else Palette.Surface)
            .clickable(onClick = onClick)
    ) {
        Box(
            Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(trackColor(track.color).copy(alpha = if (track.muted) 0.35f else 1f))
        )
        Column(
            Modifier
                .fillMaxHeight()
                .padding(start = 7.dp, end = 5.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                track.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = if (track.muted) Palette.TextFaint else Palette.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                MiniToggle("M", track.muted, Palette.Amber, onMute)
                MiniToggle("S", track.solo, Palette.Green, onSolo)
                Box(
                    Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Palette.SurfaceHigher)
                        .clickable(onClick = onSettings),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.MoreHoriz, contentDescription = "레이어 설정", tint = Palette.TextDim, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun MiniToggle(label: String, active: Boolean, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) color else Palette.SurfaceHigher)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (active) Color(0xFF14151C) else Palette.TextDim,
        )
    }
}

fun formatSpeed(speed: Float): String {
    val text = if (abs(speed * 100 - (speed * 100).roundToInt()) < 0.01f && (speed * 100).roundToInt() % 10 == 0) {
        val tenths = (speed * 10).roundToInt()
        if (tenths % 10 == 0) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
    } else {
        String.format(java.util.Locale.US, "%.2f", speed)
    }
    return "${text}x"
}

fun formatPitch(pitch: Float): String {
    val rounded = pitch.roundToInt()
    return if (rounded > 0) "+$rounded" else "$rounded"
}

fun fxLabel(fx: String): String = when (fx) {
    "robot" -> "로봇"
    "echo" -> "에코"
    "phone" -> "전화기"
    "reverb" -> "울림"
    else -> "없음"
}
