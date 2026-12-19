package io.github.geonhee15.audedit.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class CancelledRender : RuntimeException("cancelled")

/** How a clip's source audio is transformed before it reaches the timeline. */
data class RenderParams(
    val speed: Float = 1f,
    val keepPitch: Boolean = true,
    val pitch: Float = 0f,
    val fx: String = FX_NONE,
) {
    val isIdentity: Boolean
        get() = abs(speed - 1f) < 0.001f && abs(pitch) < 0.001f && fx == FX_NONE

    /** Factor the audio is resampled by; above 1 raises the pitch. */
    val resampleRate: Double
        get() = 2.0.pow(pitch / 12.0) * (if (keepPitch) 1.0 else speed.toDouble())

    /** Tempo change left for the time-stretcher once resampling has done its share. */
    val stretchTempo: Double
        get() = speed / resampleRate
}

const val FX_NONE = "none"
const val FX_ROBOT = "robot"
const val FX_ECHO = "echo"
const val FX_PHONE = "phone"
const val FX_REVERB = "reverb"

/**
 * Renders [src] through time-stretch -> resample -> effect into [out].
 * The result lasts `src.frames / speed` frames.
 */
fun processAudio(
    src: PcmSource,
    params: RenderParams,
    out: FrameSink,
    progress: (Float) -> Unit = {},
    cancelled: () -> Boolean = { false },
) {
    val total = (src.frames / params.speed.toDouble()).toLong()
    var chain: FrameSink = LengthLimiter(total, out)
    when (params.fx) {
        FX_ROBOT -> chain = RobotFx(chain)
        FX_ECHO -> chain = EchoFx(chain)
        FX_PHONE -> chain = PhoneFx(chain)
        FX_REVERB -> chain = ReverbFx(chain)
    }
    val rate = params.resampleRate
    if (abs(rate - 1.0) > 1e-4) chain = Resampler(rate, chain)
    val tempo = params.stretchTempo
    if (abs(tempo - 1.0) > 1e-4) {
        timeStretch(src, tempo, chain, progress, cancelled)
    } else {
        val block = 8192
        val l = FloatArray(block)
        val r = FloatArray(block)
        var pos = 0L
        while (pos < src.frames) {
            if (cancelled()) throw CancelledRender()
            val n = minOf(block.toLong(), src.frames - pos).toInt()
            src.read(pos, l, r, n)
            chain.write(l, r, n)
            pos += n
            progress(pos.toFloat() / src.frames)
        }
    }
    chain.finish()
}

/**
 * WSOLA time-stretch: changes duration without changing pitch by overlap-adding windows
 * taken at the spot (near the ideal one) that lines up best with what was just written.
 */
fun timeStretch(
    src: PcmSource,
    tempo: Double,
    out: FrameSink,
    progress: (Float) -> Unit = {},
    cancelled: () -> Boolean = { false },
) {
    val n = 2048
    val hop = n / 2
    val radius = 512
    val win = FloatArray(n) { (0.5 - 0.5 * cos(2.0 * PI * it / n)).toFloat() }
    val outFrames = (src.frames / tempo).toLong()

    val regionLen = 2 * radius + n
    val regL = FloatArray(regionLen)
    val regR = FloatArray(regionLen)
    val regM = FloatArray(regionLen)
    val tplL = FloatArray(hop)
    val tplR = FloatArray(hop)
    val tplM = FloatArray(hop)
    val tailL = FloatArray(hop)
    val tailR = FloatArray(hop)
    val blkL = FloatArray(hop)
    val blkR = FloatArray(hop)

    // Virtual frame -1 sits at input position -hop, so the output starts at full level.
    var prevPos = -hop.toLong()
    src.read(0, tplL, tplR, hop)
    for (i in 0 until hop) {
        tailL[i] = tplL[i] * win[hop + i]
        tailR[i] = tplR[i] * win[hop + i]
    }

    var written = 0L
    var block = 0L
    while (written < outFrames) {
        if (cancelled()) throw CancelledRender()
        val ideal = Math.round(block * hop * tempo)
        val natural = prevPos + hop
        var delta = (natural - ideal).coerceIn(-radius.toLong(), radius.toLong()).toInt()

        src.read(ideal - radius, regL, regR, regionLen)
        if (natural - ideal != delta.toLong()) {
            // The ideal spot has drifted away from the natural continuation: search for the
            // offset whose audio best matches what would have come next.
            src.read(natural, tplL, tplR, hop)
            for (i in 0 until hop) tplM[i] = tplL[i] + tplR[i]
            for (i in 0 until regionLen) regM[i] = regL[i] + regR[i]
            var best = bestOffset(regM, tplM, hop, 0, 2 * radius, 4, 4)
            best = bestOffset(regM, tplM, hop, maxOf(0, best - 3), minOf(2 * radius, best + 3), 1, 2)
            delta = best - radius
        }
        val pos = ideal + delta
        val base = delta + radius
        for (i in 0 until hop) {
            blkL[i] = tailL[i] + regL[base + i] * win[i]
            blkR[i] = tailR[i] + regR[base + i] * win[i]
            tailL[i] = regL[base + hop + i] * win[hop + i]
            tailR[i] = regR[base + hop + i] * win[hop + i]
        }
        prevPos = pos
        val count = minOf(hop.toLong(), outFrames - written).toInt()
        out.write(blkL, blkR, count)
        written += count
        block++
        if (block % 16 == 0L) progress(written.toFloat() / outFrames)
    }
    progress(1f)
}

/** Normalised cross-correlation search of [tpl] inside [region]; returns the best start index. */
private fun bestOffset(
    region: FloatArray,
    tpl: FloatArray,
    len: Int,
    from: Int,
    to: Int,
    lagStep: Int,
    stride: Int,
): Int {
    var best = from
    var bestScore = Float.NEGATIVE_INFINITY
    var lag = from
    while (lag <= to) {
        var corr = 0f
        var energy = 1e-6f
        var i = 0
        while (i < len) {
            val v = region[lag + i]
            corr += v * tpl[i]
            energy += v * v
            i += stride
        }
        val score = corr / sqrt(energy)
        if (score > bestScore) {
            bestScore = score
            best = lag
        }
        lag += lagStep
    }
    return best
}

/** Passes at most [limit] frames downstream and pads with silence if fewer arrive. */
class LengthLimiter(private val limit: Long, private val next: FrameSink) : FrameSink {
    private var passed = 0L

    override fun write(l: FloatArray, r: FloatArray, n: Int) {
        val count = minOf(n.toLong(), limit - passed).toInt()
        if (count > 0) {
            next.write(l, r, count)
            passed += count
        }
    }

    override fun finish() {
        val zeros = FloatArray(4096)
        while (passed < limit) {
            val n = minOf(zeros.size.toLong(), limit - passed).toInt()
            next.write(zeros, zeros, n)
            passed += n
        }
        next.finish()
    }
}

/** Streaming cubic resampler. A [rate] of 2 plays twice as fast (an octave up). */
class Resampler(private val rate: Double, private val next: FrameSink) : FrameSink {
    private var inL = FloatArray(8192)
    private var inR = FloatArray(8192)

    // Index 0 holds one frame of history, so the sample at input time t lives at index t + 1.
    private var fill = 1
    private var pos = 0.0
    private val outL = FloatArray(4096)
    private val outR = FloatArray(4096)
    private val lowpass: Array<Biquad>? =
        if (rate > 1.02) {
            val cutoff = 0.45 * SAMPLE_RATE / rate
            // Two cascaded sections per channel form a 4th-order Butterworth.
            Array(4) { Biquad.lowpass(cutoff, if (it % 2 == 0) 0.541 else 1.307) }
        } else null

    override fun write(l: FloatArray, r: FloatArray, n: Int) {
        if (fill + n > inL.size) {
            val cap = maxOf(inL.size * 2, fill + n)
            inL = inL.copyOf(cap)
            inR = inR.copyOf(cap)
        }
        if (lowpass != null) {
            for (i in 0 until n) {
                inL[fill + i] = lowpass[1].process(lowpass[0].process(l[i]))
                inR[fill + i] = lowpass[3].process(lowpass[2].process(r[i]))
            }
        } else {
            System.arraycopy(l, 0, inL, fill, n)
            System.arraycopy(r, 0, inR, fill, n)
        }
        fill += n
        drain()
    }

    private fun drain() {
        var o = 0
        // Interpolating at index i needs samples i-1 .. i+2.
        while (true) {
            val x = pos + 1.0
            val i = x.toInt()
            if (i + 2 >= fill) break
            val t = (x - i).toFloat()
            outL[o] = hermite(inL[i - 1], inL[i], inL[i + 1], inL[i + 2], t)
            outR[o] = hermite(inR[i - 1], inR[i], inR[i + 1], inR[i + 2], t)
            o++
            pos += rate
            if (o == outL.size) {
                next.write(outL, outR, o)
                o = 0
            }
        }
        if (o > 0) next.write(outL, outR, o)
        // Drop consumed input, keeping one frame of history before the read position.
        val drop = pos.toInt().coerceAtMost(fill - 1)
        if (drop > 0) {
            System.arraycopy(inL, drop, inL, 0, fill - drop)
            System.arraycopy(inR, drop, inR, 0, fill - drop)
            fill -= drop
            pos -= drop
        }
    }

    override fun finish() {
        val zeros = FloatArray(4)
        write(zeros, zeros, 4)
        next.finish()
    }

    private fun hermite(a: Float, b: Float, c: Float, d: Float, t: Float): Float {
        val c1 = 0.5f * (c - a)
        val c2 = a - 2.5f * b + 2f * c - 0.5f * d
        val c3 = 0.5f * (d - a) + 1.5f * (b - c)
        return ((c3 * t + c2) * t + c1) * t + b
    }
}

class Biquad(
    private val b0: Float,
    private val b1: Float,
    private val b2: Float,
    private val a1: Float,
    private val a2: Float,
) {
    private var z1 = 0f
    private var z2 = 0f

    fun process(x: Float): Float {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    companion object {
        fun lowpass(freq: Double, q: Double, sr: Int = SAMPLE_RATE): Biquad {
            val k = tan(PI * (freq / sr).coerceIn(0.0001, 0.49))
            val norm = 1.0 / (1.0 + k / q + k * k)
            val b0 = k * k * norm
            return Biquad(
                b0.toFloat(), (2 * b0).toFloat(), b0.toFloat(),
                (2 * (k * k - 1) * norm).toFloat(), ((1 - k / q + k * k) * norm).toFloat(),
            )
        }

        fun highpass(freq: Double, q: Double, sr: Int = SAMPLE_RATE): Biquad {
            val k = tan(PI * (freq / sr).coerceIn(0.0001, 0.49))
            val norm = 1.0 / (1.0 + k / q + k * k)
            return Biquad(
                norm.toFloat(), (-2 * norm).toFloat(), norm.toFloat(),
                (2 * (k * k - 1) * norm).toFloat(), ((1 - k / q + k * k) * norm).toFloat(),
            )
        }

        fun bandpass(freq: Double, q: Double, sr: Int = SAMPLE_RATE): Biquad {
            val k = tan(PI * (freq / sr).coerceIn(0.0001, 0.49))
            val norm = 1.0 / (1.0 + k / q + k * k)
            val b0 = k / q * norm
            return Biquad(
                b0.toFloat(), 0f, (-b0).toFloat(),
                (2 * (k * k - 1) * norm).toFloat(), ((1 - k / q + k * k) * norm).toFloat(),
            )
        }
    }
}

private abstract class BlockFx(private val next: FrameSink) : FrameSink {
    private var bufL = FloatArray(0)
    private var bufR = FloatArray(0)

    abstract fun process(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int)

    override fun write(l: FloatArray, r: FloatArray, n: Int) {
        if (bufL.size < n) {
            bufL = FloatArray(n)
            bufR = FloatArray(n)
        }
        process(l, r, bufL, bufR, n)
        next.write(bufL, bufR, n)
    }

    override fun finish() = next.finish()
}

/** Ring modulation against a low sine: the classic metallic "robot" voice. */
private class RobotFx(next: FrameSink) : BlockFx(next) {
    private var phase = 0.0
    private val step = 2.0 * PI * 55.0 / SAMPLE_RATE

    override fun process(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int) {
        for (i in 0 until n) {
            val m = sin(phase).toFloat()
            phase += step
            if (phase > 2 * PI) phase -= 2 * PI
            outL[i] = inL[i] * (0.25f + 0.95f * m)
            outR[i] = inR[i] * (0.25f + 0.95f * m)
        }
    }
}

private class EchoFx(next: FrameSink) : BlockFx(next) {
    private val delay = (0.28 * SAMPLE_RATE).toInt()
    private val dl = FloatArray(delay)
    private val dr = FloatArray(delay)
    private var idx = 0

    override fun process(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int) {
        for (i in 0 until n) {
            val el = dl[idx]
            val er = dr[idx]
            dl[idx] = inL[i] + el * 0.42f
            dr[idx] = inR[i] + er * 0.42f
            idx++
            if (idx == delay) idx = 0
            outL[i] = inL[i] + el * 0.55f
            outR[i] = inR[i] + er * 0.55f
        }
    }
}

/** Narrow band plus a little grit, like a voice over a phone line. */
private class PhoneFx(next: FrameSink) : BlockFx(next) {
    private val hp = arrayOf(Biquad.highpass(420.0, 0.707), Biquad.highpass(420.0, 0.707))
    private val lp = arrayOf(Biquad.lowpass(3000.0, 0.707), Biquad.lowpass(3000.0, 0.707))

    override fun process(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int) {
        for (i in 0 until n) {
            // Telephones are mono.
            val m = 0.5f * (inL[i] + inR[i])
            val a = lp[0].process(hp[0].process(m)) * 2.2f
            val b = lp[1].process(hp[1].process(a / (1f + abs(a))))
            outL[i] = b
            outR[i] = b
        }
    }
}

/** Small Schroeder reverb: parallel feedback combs into series all-passes. */
private class ReverbFx(next: FrameSink) : BlockFx(next) {
    private class Comb(size: Int, private val feedback: Float) {
        private val buf = FloatArray(size)
        private var idx = 0
        private var damp = 0f

        fun process(x: Float): Float {
            val y = buf[idx]
            damp = y * 0.75f + damp * 0.25f
            buf[idx] = x + damp * feedback
            idx++
            if (idx == buf.size) idx = 0
            return y
        }
    }

    private class AllPass(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0

        fun process(x: Float): Float {
            val b = buf[idx]
            val y = b - x
            buf[idx] = x + b * 0.5f
            idx++
            if (idx == buf.size) idx = 0
            return y
        }
    }

    private val combsL = intArrayOf(1557, 1617, 1491, 1422).map { Comb(it, 0.8f) }
    private val combsR = intArrayOf(1580, 1640, 1514, 1445).map { Comb(it, 0.8f) }
    private val apL = intArrayOf(225, 556).map { AllPass(it) }
    private val apR = intArrayOf(248, 579).map { AllPass(it) }

    override fun process(inL: FloatArray, inR: FloatArray, outL: FloatArray, outR: FloatArray, n: Int) {
        for (i in 0 until n) {
            val input = (inL[i] + inR[i]) * 0.1f
            var wl = 0f
            var wr = 0f
            for (c in combsL) wl += c.process(input)
            for (c in combsR) wr += c.process(input)
            for (a in apL) wl = a.process(wl)
            for (a in apR) wr = a.process(wr)
            outL[i] = inL[i] * 0.8f + wl * 0.6f
            outR[i] = inR[i] * 0.8f + wr * 0.6f
        }
    }
}
