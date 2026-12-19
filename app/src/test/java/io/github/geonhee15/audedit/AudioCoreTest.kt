package io.github.geonhee15.audedit

import io.github.geonhee15.audedit.audio.ArrayPcm
import io.github.geonhee15.audedit.audio.ArraySink
import io.github.geonhee15.audedit.audio.DRUM_COUNT
import io.github.geonhee15.audedit.audio.DRUM_STEPS
import io.github.geonhee15.audedit.audio.FX_ECHO
import io.github.geonhee15.audedit.audio.FX_PHONE
import io.github.geonhee15.audedit.audio.FX_REVERB
import io.github.geonhee15.audedit.audio.FX_ROBOT
import io.github.geonhee15.audedit.audio.Mixer
import io.github.geonhee15.audedit.audio.PcmSource
import io.github.geonhee15.audedit.audio.RenderClip
import io.github.geonhee15.audedit.audio.RenderGraph
import io.github.geonhee15.audedit.audio.RenderParams
import io.github.geonhee15.audedit.audio.RenderTrack
import io.github.geonhee15.audedit.audio.SAMPLE_RATE
import io.github.geonhee15.audedit.audio.SynthCore
import io.github.geonhee15.audedit.audio.TimedEvent
import io.github.geonhee15.audedit.audio.WavFile
import io.github.geonhee15.audedit.audio.WavWriter
import io.github.geonhee15.audedit.audio.computePeaks
import io.github.geonhee15.audedit.audio.drumPatternEvents
import io.github.geonhee15.audedit.audio.processAudio
import io.github.geonhee15.audedit.audio.renderEvents
import io.github.geonhee15.audedit.audio.softClip
import io.github.geonhee15.audedit.model.Clip
import io.github.geonhee15.audedit.model.Project
import io.github.geonhee15.audedit.model.Track
import io.github.geonhee15.audedit.model.formatTime
import io.github.geonhee15.audedit.model.splitClip
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class AudioCoreTest {
    private fun sine(freq: Double, seconds: Double, amp: Float = 0.5f): ArrayPcm {
        val n = (seconds * SAMPLE_RATE).toInt()
        val data = FloatArray(n) { (sin(2 * PI * freq * it / SAMPLE_RATE) * amp).toFloat() }
        return ArrayPcm(data, data.copyOf())
    }

    private fun all(src: PcmSource): Pair<FloatArray, FloatArray> {
        val l = FloatArray(src.frames.toInt())
        val r = FloatArray(src.frames.toInt())
        src.read(0, l, r, l.size)
        return l to r
    }

    /** Frequency estimated from zero crossings over the middle of the signal. */
    private fun frequency(x: FloatArray): Double {
        val from = x.size / 10
        val to = x.size - x.size / 10
        var crossings = 0
        for (i in from + 1 until to) if (x[i - 1] < 0 && x[i] >= 0) crossings++
        return crossings.toDouble() * SAMPLE_RATE / (to - from)
    }

    private fun rms(x: FloatArray): Double {
        val from = x.size / 10
        val to = x.size - x.size / 10
        var sum = 0.0
        for (i in from until to) sum += x[i] * x[i]
        return sqrt(sum / (to - from))
    }

    private fun process(src: PcmSource, params: RenderParams): FloatArray {
        val sink = ArraySink()
        processAudio(src, params, sink)
        return all(sink.toPcm()).first
    }

    @Test
    fun wavRoundTrip() {
        val file = File.createTempFile("audedit", ".wav")
        try {
            val src = sine(440.0, 0.5)
            val (l, r) = all(src)
            val writer = WavWriter(file)
            writer.write(l, r, 10000)
            writer.write(l.copyOfRange(10000, l.size), r.copyOfRange(10000, r.size), l.size - 10000)
            writer.close()
            assertEquals(44L + l.size * 4L, file.length())

            val wav = WavFile.open(file)
            assertEquals(l.size.toLong(), wav.frames)
            val bl = FloatArray(300)
            val br = FloatArray(300)
            // Straddles the start: the first 100 frames lie before the file.
            wav.read(-100, bl, br, 300)
            for (i in 0 until 100) assertEquals(0f, bl[i], 0f)
            for (i in 100 until 300) assertEquals(l[i - 100], bl[i], 1e-4f)
            // Straddles the end.
            wav.read(wav.frames - 50, bl, br, 300)
            for (i in 0 until 50) assertEquals(r[r.size - 50 + i], br[i], 1e-4f)
            for (i in 50 until 300) assertEquals(0f, br[i], 0f)
        } finally {
            file.delete()
        }
    }

    @Test
    fun doubleSpeedHalvesLengthAndKeepsPitch() {
        val out = process(sine(440.0, 2.0), RenderParams(speed = 2f))
        assertEquals(SAMPLE_RATE.toDouble(), out.size.toDouble(), 2.0)
        assertEquals(440.0, frequency(out), 6.0)
        assertEquals(0.5 / sqrt(2.0), rms(out), 0.05)
    }

    @Test
    fun halfSpeedDoublesLengthAndKeepsPitch() {
        val out = process(sine(440.0, 1.0), RenderParams(speed = 0.5f))
        assertEquals(2.0 * SAMPLE_RATE, out.size.toDouble(), 2.0)
        assertEquals(440.0, frequency(out), 6.0)
        assertEquals(0.5 / sqrt(2.0), rms(out), 0.05)
    }

    @Test
    fun speedWithoutKeepingPitchShiftsIt() {
        val out = process(sine(440.0, 2.0), RenderParams(speed = 2f, keepPitch = false))
        assertEquals(SAMPLE_RATE.toDouble(), out.size.toDouble(), 2.0)
        assertEquals(880.0, frequency(out), 6.0)
    }

    @Test
    fun pitchShiftKeepsLength() {
        val up = process(sine(440.0, 1.5), RenderParams(pitch = 12f))
        assertEquals(1.5 * SAMPLE_RATE, up.size.toDouble(), 2.0)
        assertEquals(880.0, frequency(up), 10.0)
        assertEquals(0.5 / sqrt(2.0), rms(up), 0.06)

        val down = process(sine(440.0, 1.5), RenderParams(pitch = -12f))
        assertEquals(1.5 * SAMPLE_RATE, down.size.toDouble(), 2.0)
        assertEquals(220.0, frequency(down), 5.0)
    }

    @Test
    fun speedAndPitchCombine() {
        val out = process(sine(440.0, 2.0), RenderParams(speed = 1.5f, pitch = 7f))
        assertEquals(2.0 * SAMPLE_RATE / 1.5, out.size.toDouble(), 2.0)
        assertEquals(440.0 * 1.4983, frequency(out), 10.0)
    }

    @Test
    fun effectsStayFiniteAndAudible() {
        for (fx in listOf(FX_ROBOT, FX_ECHO, FX_PHONE, FX_REVERB)) {
            val out = process(sine(700.0, 1.0), RenderParams(fx = fx))
            assertEquals(fx, SAMPLE_RATE, out.size)
            assertTrue(fx, out.all { it.isFinite() && abs(it) < 4f })
            assertTrue(fx, rms(out) > 0.05)
        }
    }

    @Test
    fun identityParamsAreDetected() {
        assertTrue(RenderParams().isIdentity)
        assertTrue(!RenderParams(speed = 2f).isIdentity)
        assertTrue(!RenderParams(pitch = 3f).isIdentity)
        assertTrue(!RenderParams(fx = FX_ECHO).isIdentity)
    }

    @Test
    fun mixerSumsClipsWithGainOffsetAndFades() {
        val ramp = FloatArray(1000) { it / 1000f }
        val pcm = ArrayPcm(ramp, ramp.copyOf())
        val ones = ArrayPcm(FloatArray(1000) { 0.25f }, FloatArray(1000) { 0.25f })
        val graph = RenderGraph(
            listOf(
                // Plays frames 100..499 of the ramp starting at timeline 200, half gain, left only.
                RenderTrack(listOf(RenderClip(pcm, 200, 400, 100, false, 0.5f, 0, 0)), 1f, 0f),
                // Constant signal over 0..999 with 100-frame fades.
                RenderTrack(listOf(RenderClip(ones, 0, 1000, 0, false, 1f, 100, 100)), 1f, 1f),
            )
        )
        assertEquals(1000L, graph.length)
        val l = FloatArray(1200)
        val r = FloatArray(1200)
        // Render in uneven blocks to exercise the block boundaries.
        val mixer = Mixer()
        var pos = 0
        for (n in listOf(137, 300, 63, 700)) {
            val bl = FloatArray(n)
            val br = FloatArray(n)
            mixer.render(graph, pos.toLong(), bl, br, n)
            System.arraycopy(bl, 0, l, pos, n)
            System.arraycopy(br, 0, r, pos, n)
            pos += n
        }
        assertEquals(0f, l[0], 1e-6f) // fade in starts from silence
        assertEquals(0.125f, r[50], 1e-4f) // halfway through the fade in
        assertEquals(0.25f, r[150], 1e-6f)
        assertEquals(0.25f, l[150], 1e-6f) // first clip not started yet
        assertEquals(0.25f + 0.5f * ramp[100], l[200], 1e-5f)
        assertEquals(0.25f + 0.5f * ramp[350], l[450], 1e-5f)
        assertEquals(0.25f, r[450], 1e-6f) // first track is panned hard left
        assertEquals(0.25f, l[600], 1e-6f) // first clip ended at 600
        assertEquals(0.125f, r[950], 1e-4f) // halfway through the fade out
        assertEquals(0f, l[1100], 0f) // past the end
    }

    @Test
    fun mixerPlaysReversedClipsBackwards() {
        val ramp = FloatArray(1000) { it / 1000f }
        val pcm = ArrayPcm(ramp, ramp.copyOf())
        val graph = RenderGraph(listOf(RenderTrack(listOf(RenderClip(pcm, 50, 300, 200, true, 1f, 0, 0)), 1f, 1f)))
        val mixer = Mixer()
        val l = FloatArray(400)
        val r = FloatArray(400)
        mixer.render(graph, 0, l, r, 170)
        val l2 = FloatArray(230)
        val r2 = FloatArray(230)
        mixer.render(graph, 170, l2, r2, 230)
        System.arraycopy(l2, 0, l, 170, 230)
        assertEquals(0f, l[49], 0f)
        assertEquals(ramp[499], l[50], 1e-6f) // region is 200..499, played from its end
        assertEquals(ramp[499 - 150], l[200], 1e-6f)
        assertEquals(ramp[200], l[349], 1e-6f)
        assertEquals(0f, l[350], 0f)
    }

    @Test
    fun softClipIsTransparentWhenQuietAndBoundedWhenLoud() {
        assertEquals(0.5f, softClip(0.5f), 0f)
        assertEquals(-0.8f, softClip(-0.8f), 0f)
        assertTrue(softClip(3f) < 1f)
        assertTrue(softClip(-50f) > -1f)
        assertTrue(softClip(1.2f) > softClip(1.0f))
    }

    @Test
    fun peaksFollowTheLoudestSample() {
        val data = FloatArray(1000)
        data[10] = 0.5f
        data[300] = -1f
        val peaks = computePeaks(ArrayPcm(data, FloatArray(1000)), 256)
        assertEquals(4, peaks.size)
        assertEquals(127, peaks[0].toInt() and 0xFF)
        assertEquals(255, peaks[1].toInt() and 0xFF)
        assertEquals(0, peaks[2].toInt() and 0xFF)
    }

    @Test
    fun splitKeepsTotalLengthAndSourceContinuity() {
        val clip = Clip(name = "a", source = "a.wav", srcFrames = 100_000, start = 5000, srcStart = 10_000, srcEnd = 90_000, speed = 2f, fadeIn = 500, fadeOut = 700)
        assertEquals(40_000L, clip.length)
        val (a, b) = splitClip(clip, 15_000)!!
        assertEquals(clip.length, a.length + b.length)
        assertEquals(5000L, a.start)
        assertEquals(15_000L, b.start)
        assertEquals(10_000L, a.srcStart)
        assertEquals(30_000L, a.srcEnd)
        assertEquals(30_000L, b.srcStart)
        assertEquals(90_000L, b.srcEnd)
        assertEquals(500L, a.fadeIn)
        assertEquals(0L, a.fadeOut)
        assertEquals(0L, b.fadeIn)
        assertEquals(700L, b.fadeOut)
        assertTrue(a.id != b.id)

        val (ra, rb) = splitClip(clip.copy(reversed = true), 15_000)!!
        assertEquals(70_000L, ra.srcStart) // the reversed clip plays the end of the source first
        assertEquals(90_000L, ra.srcEnd)
        assertEquals(10_000L, rb.srcStart)
        assertEquals(70_000L, rb.srcEnd)

        assertNull(splitClip(clip, 5000))
        assertNull(splitClip(clip, clip.end))
    }

    @Test
    fun projectSurvivesJsonRoundTrip() {
        val clip = Clip(name = "보컬", source = "x.wav", srcFrames = 1234, start = 99, srcStart = 3, srcEnd = 1000, speed = 0.5f, keepPitch = false, pitch = -3.5f, fx = FX_ECHO, gain = 1.4f, fadeIn = 10, fadeOut = 20, reversed = true)
        val project = Project(name = "데모", tracks = listOf(Track(name = "레이어 1", color = 3, volume = 0.7f, pan = -0.25f, muted = true, solo = true, clips = listOf(clip)), Track(name = "빈 레이어")))
        val restored = Project.fromJson(JSONObject(project.toJson().toString()))
        assertEquals(project, restored)
        assertEquals(1, restored.clipCount)
        assertEquals(clip.end, restored.length)
        assertEquals(setOf("x.wav"), restored.referencedSources())
        assertNotNull(clip.renderName)
        assertNull(clip.copy(speed = 1f, pitch = 0f, fx = "none").renderName)
        assertEquals(clip, restored.findClip(clip.id))
    }

    @Test
    fun timeFormatting() {
        assertEquals("00:00.0", formatTime(0))
        assertEquals("01:05.5", formatTime((65.5 * SAMPLE_RATE).toLong()))
        assertEquals("10:00", formatTime(600L * SAMPLE_RATE, tenths = false))
    }

    @Test
    fun drumPatternRendersToExactBarLength() {
        val pattern = Array(DRUM_COUNT) { BooleanArray(DRUM_STEPS) }
        pattern[0][0] = true
        pattern[1][4] = true
        pattern[2][15] = true
        val (events, total) = drumPatternEvents(pattern, 120f, 2)
        assertEquals(6, events.size)
        assertEquals(4L * SAMPLE_RATE, total) // two bars at 120 bpm
        val sink = ArraySink()
        renderEvents(events, total, sink, fadeOutFrames = 200)
        assertEquals(total.toInt(), sink.size)
        val (l, _) = all(sink.toPcm())
        assertTrue(l.all { it.isFinite() && abs(it) <= 1f })
        assertTrue("kick is audible at the start", l.copyOfRange(0, 4000).maxOf { abs(it) } > 0.3f)
        val snareAt = SAMPLE_RATE / 2
        assertTrue("snare is audible on step 4", l.copyOfRange(snareAt, snareAt + 4000).maxOf { abs(it) } > 0.2f)
        assertEquals(0f, l[l.size - 1], 0.01f)
    }

    @Test
    fun pianoPlaysTheRightPitchAndStopsAfterRelease() {
        val events = listOf(
            TimedEvent(0, TimedEvent.NOTE_ON, 69, 0.9f),
            TimedEvent(SAMPLE_RATE.toLong(), TimedEvent.NOTE_OFF, 69),
        )
        val sink = ArraySink()
        renderEvents(events, 2L * SAMPLE_RATE, sink)
        val (l, _) = all(sink.toPcm())
        val held = l.copyOfRange(2000, SAMPLE_RATE / 2)
        assertTrue(held.maxOf { abs(it) } > 0.1f)
        // Harmonics add zero crossings, so find the period by autocorrelation instead.
        var bestLag = 0
        var bestCorr = 0.0
        for (lag in 40..400) {
            var corr = 0.0
            for (i in 0 until held.size - 400) corr += held[i] * held[i + lag]
            if (corr > bestCorr) {
                bestCorr = corr
                bestLag = lag
            }
        }
        assertEquals(440.0, SAMPLE_RATE.toDouble() / bestLag, 6.0)
        val after = l.copyOfRange((1.8 * SAMPLE_RATE).toInt(), l.size)
        assertTrue("note has died away after release", after.maxOf { abs(it) } < 0.002f)
    }

    @Test
    fun sequencerTriggersStepsInTime() {
        val synth = SynthCore(SAMPLE_RATE)
        val pattern = Array(DRUM_COUNT) { BooleanArray(DRUM_STEPS) }
        pattern[0][0] = true
        pattern[0][8] = true
        synth.setSequence(pattern, 120f, restart = true)
        val l = FloatArray(512)
        val r = FloatArray(512)
        val steps = ArrayList<Int>()
        var rendered = 0
        while (rendered < 2 * SAMPLE_RATE) {
            synth.render(l, r, 512)
            rendered += 512
            if (steps.lastOrNull() != synth.currentStep) steps.add(synth.currentStep)
        }
        // One bar at 120 bpm is two seconds: all 16 steps in order.
        assertEquals((0 until 16).toList(), steps.take(16))
        synth.setSequence(null, 120f, restart = false)
        assertEquals(-1, synth.currentStep)
    }
}
