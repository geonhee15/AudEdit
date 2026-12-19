package io.github.geonhee15.audedit.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.random.Random

const val DRUM_COUNT = 8
const val DRUM_STEPS = 16
val DRUM_NAMES = listOf("킥", "스네어", "하이햇", "오픈햇", "클랩", "로우탐", "하이탐", "크래시")

private const val TABLE = 4096
private val SINE = FloatArray(TABLE) { sin(2.0 * PI * it / TABLE).toFloat() }

/** Eight one-shot drum sounds, synthesised from scratch so the app ships no samples. */
class DrumKit(private val sr: Int) {
    val samples: Array<FloatArray> = arrayOf(
        kick(), snare(), hat(0.09, 60.0), hat(0.55, 8.5), clap(),
        tom(82.0, 62.0, 0.5, 7.5), tom(138.0, 92.0, 0.42, 9.5), crash(),
    )

    private fun frames(seconds: Double) = (seconds * sr).toInt()

    private fun kick(): FloatArray {
        val rnd = Random(1)
        var phase = 0.0
        return FloatArray(frames(0.5)) {
            val t = it.toDouble() / sr
            phase += 2 * PI * (47.0 + 115.0 * exp(-t * 30.0)) / sr
            val body = sin(phase) * exp(-t * 7.0)
            val click = (rnd.nextDouble() * 2 - 1) * exp(-t * 450.0) * 0.35
            tanh((body + click) * 1.7).toFloat() * 0.95f
        }
    }

    private fun snare(): FloatArray {
        val rnd = Random(2)
        val hp = Biquad.highpass(1100.0, 0.7, sr)
        var phase = 0.0
        return FloatArray(frames(0.32)) {
            val t = it.toDouble() / sr
            phase += 2 * PI * (180.0 + 70.0 * exp(-t * 45.0)) / sr
            val noise = hp.process((rnd.nextFloat() * 2 - 1)) * exp(-t * 21.0) * 0.8
            val tone = sin(phase) * exp(-t * 30.0) * 0.55
            tanh((noise + tone) * 1.3).toFloat() * 0.85f
        }
    }

    private fun hat(seconds: Double, decay: Double): FloatArray {
        val rnd = Random(3)
        val hp1 = Biquad.highpass(7200.0, 0.9, sr)
        val hp2 = Biquad.highpass(7200.0, 0.9, sr)
        return FloatArray(frames(seconds)) {
            val t = it.toDouble() / sr
            (hp2.process(hp1.process(rnd.nextFloat() * 2 - 1)) * exp(-t * decay) * 0.6).toFloat()
        }
    }

    private fun clap(): FloatArray {
        val rnd = Random(4)
        val bp = Biquad.bandpass(1350.0, 1.1, sr)
        return FloatArray(frames(0.38)) {
            val t = it.toDouble() / sr
            var env = 0.0
            for (b in 0..2) {
                val tb = t - b * 0.011
                if (tb >= 0) env = maxOf(env, exp(-tb * 240.0))
            }
            val tail = t - 0.03
            if (tail >= 0) env = maxOf(env, exp(-tail * 20.0) * 0.9)
            (bp.process(rnd.nextFloat() * 2 - 1) * env * 1.9).toFloat().coerceIn(-1f, 1f)
        }
    }

    private fun tom(base: Double, sweep: Double, seconds: Double, decay: Double): FloatArray {
        var phase = 0.0
        return FloatArray(frames(seconds)) {
            val t = it.toDouble() / sr
            phase += 2 * PI * (base + sweep * exp(-t * 18.0)) / sr
            (tanh(sin(phase) * exp(-t * decay) * 1.4) * 0.85).toFloat()
        }
    }

    private fun crash(): FloatArray {
        val rnd = Random(5)
        val hp1 = Biquad.highpass(4200.0, 0.8, sr)
        val hp2 = Biquad.highpass(4200.0, 0.8, sr)
        val freqs = doubleArrayOf(205.3, 304.4, 369.6, 522.7, 540.0, 800.0)
        val phases = DoubleArray(freqs.size)
        return FloatArray(frames(1.7)) {
            val t = it.toDouble() / sr
            var metal = 0.0
            for (k in freqs.indices) {
                phases[k] += freqs[k] * 6.3 / sr
                if (phases[k] >= 1.0) phases[k] -= 1.0
                metal += if (phases[k] < 0.5) 1.0 else -1.0
            }
            val raw = (rnd.nextFloat() * 2 - 1) * 0.8f + (metal / freqs.size).toFloat() * 0.6f
            (hp2.process(hp1.process(raw)) * (exp(-t * 3.0) * 0.8 + exp(-t * 25.0) * 0.4) * 0.55).toFloat()
        }
    }
}

/** One struck piano string: a stack of slightly inharmonic partials that ring out on their own. */
private class PianoVoice(val note: Int, sr: Int, velocity: Float) {
    private val phase = FloatArray(PARTIALS)
    private val inc = FloatArray(PARTIALS)
    private val amp = FloatArray(PARTIALS)
    private val decay = FloatArray(PARTIALS)
    private var attack = 0f
    private val attackInc = 1f / (0.004f * sr)
    private var release = 1f
    private val releaseMul = exp(-1.0 / (0.11 * sr)).toFloat()
    private val gainL: Float
    private val gainR: Float
    var released = false

    init {
        val f = 440.0 * 2.0.pow((note - 69) / 12.0)
        val baseDecay = 0.85 * 2.0.pow((note - 60) / 18.0)
        for (k in 0 until PARTIALS) {
            val h = k + 1
            val fk = f * h * sqrt(1.0 + 0.0005 * h * h)
            inc[k] = (fk * TABLE / sr).toFloat()
            val audible = fk < sr * 0.45
            val rolloff = 1.15 + (1.0 - velocity) * 0.9
            amp[k] = if (audible) (velocity * 0.3 / h.toDouble().pow(rolloff)).toFloat() else 0f
            decay[k] = exp(-(baseDecay * (1.0 + 0.55 * k)) / sr).toFloat()
        }
        val pan = ((note - 60) / 60f).coerceIn(-0.5f, 0.5f)
        gainL = 1f - maxOf(0f, pan)
        gainR = 1f + minOf(0f, pan)
    }

    /** Adds this voice into the buffers; returns false once it has faded out. */
    fun render(l: FloatArray, r: FloatArray, off: Int, n: Int): Boolean {
        for (i in off until off + n) {
            var s = 0f
            for (k in 0 until PARTIALS) {
                s += SINE[phase[k].toInt() and (TABLE - 1)] * amp[k]
                phase[k] += inc[k]
                if (phase[k] >= TABLE) phase[k] -= TABLE
                amp[k] *= decay[k]
            }
            if (attack < 1f) {
                s *= attack
                attack += attackInc
            }
            if (released) {
                release *= releaseMul
                s *= release
            }
            l[i] += s * gainL
            r[i] += s * gainR
        }
        return amp[0] * release > 0.0004f
    }

    companion object {
        const val PARTIALS = 7
    }
}

/** Polyphonic piano + drum sampler + optional step sequencer. Not thread-safe by itself. */
class SynthCore(val sr: Int) {
    private val kit = DrumKit(sr)
    private val voices = ArrayList<PianoVoice>()
    private val hitSample = IntArray(MAX_HITS)
    private val hitPos = IntArray(MAX_HITS)
    private val hitGain = FloatArray(MAX_HITS)
    private var hitCount = 0

    private var pattern: Array<BooleanArray>? = null
    private var stepFrames = 0.0
    private var seqFrame = 0L
    private var nextAt = 0.0
    private var nextStep = 0

    /** Step most recently triggered by the sequencer, or -1 when it is stopped. */
    @Volatile
    var currentStep = -1
        private set

    fun noteOn(note: Int, velocity: Float = 0.8f) {
        voices.removeAll { it.note == note && it.released }
        if (voices.size >= MAX_VOICES) voices.removeAt(0)
        voices.add(PianoVoice(note, sr, velocity))
    }

    fun noteOff(note: Int) {
        for (v in voices) if (v.note == note) v.released = true
    }

    fun drum(index: Int, velocity: Float = 1f) {
        if (index !in 0 until DRUM_COUNT) return
        // A closed hat chokes a ringing open hat, like a real pedal.
        if (index == 2) {
            for (i in 0 until hitCount) if (hitSample[i] == 3) hitGain[i] = 0f
        }
        if (hitCount == MAX_HITS) {
            System.arraycopy(hitSample, 1, hitSample, 0, MAX_HITS - 1)
            System.arraycopy(hitPos, 1, hitPos, 0, MAX_HITS - 1)
            System.arraycopy(hitGain, 1, hitGain, 0, MAX_HITS - 1)
            hitCount--
        }
        hitSample[hitCount] = index
        hitPos[hitCount] = 0
        hitGain[hitCount] = velocity
        hitCount++
    }

    fun allOff() {
        for (v in voices) v.released = true
    }

    /** Starts (or retunes) the sequencer; a null [pattern] stops it. */
    fun setSequence(pattern: Array<BooleanArray>?, bpm: Float, restart: Boolean) {
        stepFrames = sr * 60.0 / bpm / 4.0
        if (pattern == null) {
            currentStep = -1
        } else if (restart || this.pattern == null) {
            seqFrame = 0
            nextAt = 0.0
            nextStep = 0
        }
        this.pattern = pattern
    }

    /** Overwrites [l]/[r] with the next [n] frames. */
    fun render(l: FloatArray, r: FloatArray, n: Int) {
        java.util.Arrays.fill(l, 0, n, 0f)
        java.util.Arrays.fill(r, 0, n, 0f)
        var off = 0
        while (off < n) {
            val seq = pattern
            var seg = n - off
            if (seq != null) {
                if (seqFrame >= nextAt.toLong()) {
                    val step = nextStep % DRUM_STEPS
                    for (d in 0 until DRUM_COUNT) if (seq[d][step]) drum(d)
                    currentStep = step
                    nextStep++
                    nextAt += stepFrames
                    continue
                }
                seg = minOf(seg.toLong(), nextAt.toLong() - seqFrame).toInt()
            }
            renderSegment(l, r, off, seg)
            off += seg
            if (seq != null) seqFrame += seg
        }
    }

    private fun renderSegment(l: FloatArray, r: FloatArray, off: Int, n: Int) {
        var i = 0
        while (i < voices.size) {
            if (voices[i].render(l, r, off, n)) i++ else voices.removeAt(i)
        }
        var h = 0
        while (h < hitCount) {
            val data = kit.samples[hitSample[h]]
            val count = minOf(n, data.size - hitPos[h])
            val g = hitGain[h] * 0.8f
            for (k in 0 until count) {
                val s = data[hitPos[h] + k] * g
                l[off + k] += s
                r[off + k] += s
            }
            hitPos[h] += count
            if (hitPos[h] >= data.size || hitGain[h] == 0f) {
                hitCount--
                hitSample[h] = hitSample[hitCount]
                hitPos[h] = hitPos[hitCount]
                hitGain[h] = hitGain[hitCount]
            } else {
                h++
            }
        }
    }

    companion object {
        private const val MAX_VOICES = 16
        private const val MAX_HITS = 32
    }
}

class TimedEvent(val frame: Long, val type: Int, val value: Int, val velocity: Float = 0.8f) {
    companion object {
        const val NOTE_ON = 0
        const val NOTE_OFF = 1
        const val DRUM = 2
    }
}

/** Renders a recorded performance offline into [sink] (which is finished afterwards). */
fun renderEvents(events: List<TimedEvent>, totalFrames: Long, sink: FrameSink, fadeOutFrames: Int = 0) {
    val synth = SynthCore(SAMPLE_RATE)
    val sorted = events.sortedBy { it.frame }
    val block = 2048
    val l = FloatArray(block)
    val r = FloatArray(block)
    var pos = 0L
    var next = 0
    while (pos < totalFrames) {
        while (next < sorted.size && sorted[next].frame <= pos) {
            val e = sorted[next++]
            when (e.type) {
                TimedEvent.NOTE_ON -> synth.noteOn(e.value, e.velocity)
                TimedEvent.NOTE_OFF -> synth.noteOff(e.value)
                TimedEvent.DRUM -> synth.drum(e.value, e.velocity)
            }
        }
        var n = minOf(block.toLong(), totalFrames - pos).toInt()
        if (next < sorted.size) n = minOf(n.toLong(), sorted[next].frame - pos).toInt()
        synth.render(l, r, n)
        if (fadeOutFrames > 0) {
            for (i in 0 until n) {
                val left = totalFrames - (pos + i)
                if (left < fadeOutFrames) {
                    val g = left.toFloat() / fadeOutFrames
                    l[i] *= g
                    r[i] *= g
                }
            }
        }
        for (i in 0 until n) {
            l[i] = softClip(l[i])
            r[i] = softClip(r[i])
        }
        sink.write(l, r, n)
        pos += n
    }
    sink.finish()
}

fun drumStepFrames(bpm: Float): Double = SAMPLE_RATE * 60.0 / bpm / 4.0

/** Turns a step grid into events; the result is exactly `repeats` bars long so copies loop cleanly. */
fun drumPatternEvents(pattern: Array<BooleanArray>, bpm: Float, repeats: Int): Pair<List<TimedEvent>, Long> {
    val step = drumStepFrames(bpm)
    val events = ArrayList<TimedEvent>()
    for (rep in 0 until repeats) {
        for (s in 0 until DRUM_STEPS) {
            val frame = Math.round((rep * DRUM_STEPS + s) * step)
            for (d in 0 until DRUM_COUNT) {
                if (pattern[d][s]) events.add(TimedEvent(frame, TimedEvent.DRUM, d, 1f))
            }
        }
    }
    return events to Math.round(repeats * DRUM_STEPS * step)
}
