package io.github.geonhee15.audedit.audio

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel

/** Every audio file inside a project is stored in this single canonical format. */
const val SAMPLE_RATE = 44100
const val WAV_HEADER_BYTES = 44

/** Random-access stereo audio. Out-of-range frames read as silence. */
interface PcmSource {
    val frames: Long

    fun read(start: Long, l: FloatArray, r: FloatArray, n: Int)
}

/** A stream of stereo float blocks pushed through a processing chain. */
interface FrameSink {
    fun write(l: FloatArray, r: FloatArray, n: Int)

    fun finish() {}
}

class ArrayPcm(val l: FloatArray, val r: FloatArray) : PcmSource {
    override val frames: Long get() = l.size.toLong()

    override fun read(start: Long, l: FloatArray, r: FloatArray, n: Int) {
        for (i in 0 until n) {
            val p = start + i
            if (p >= 0 && p < this.l.size) {
                l[i] = this.l[p.toInt()]
                r[i] = this.r[p.toInt()]
            } else {
                l[i] = 0f
                r[i] = 0f
            }
        }
    }
}

/** Collects everything written to it in memory. Meant for short material and tests. */
class ArraySink : FrameSink {
    private var l = FloatArray(4096)
    private var r = FloatArray(4096)
    var size = 0
        private set

    override fun write(l: FloatArray, r: FloatArray, n: Int) {
        if (size + n > this.l.size) {
            val cap = maxOf(this.l.size * 2, size + n)
            this.l = this.l.copyOf(cap)
            this.r = this.r.copyOf(cap)
        }
        System.arraycopy(l, 0, this.l, size, n)
        System.arraycopy(r, 0, this.r, size, n)
        size += n
    }

    fun toPcm() = ArrayPcm(l.copyOf(size), r.copyOf(size))
}

/** Memory-mapped 44.1 kHz / stereo / 16-bit WAV file written by [WavWriter]. */
class WavFile private constructor(
    val file: File,
    private val buf: ShortBuffer,
    override val frames: Long,
) : PcmSource {
    private var tmp = ShortArray(0)

    @Synchronized
    override fun read(start: Long, l: FloatArray, r: FloatArray, n: Int) {
        val from = start.coerceIn(0, frames)
        val to = (start + n).coerceIn(0, frames)
        val count = (to - from).toInt()
        val lead = (from - start).toInt().coerceIn(0, n)
        for (i in 0 until lead) {
            l[i] = 0f
            r[i] = 0f
        }
        if (count > 0) {
            if (tmp.size < count * 2) tmp = ShortArray(count * 2)
            buf.position((from * 2).toInt())
            buf.get(tmp, 0, count * 2)
            var j = 0
            for (i in lead until lead + count) {
                l[i] = tmp[j] * INV_SHORT
                r[i] = tmp[j + 1] * INV_SHORT
                j += 2
            }
        }
        for (i in lead + count until n) {
            l[i] = 0f
            r[i] = 0f
        }
    }

    companion object {
        private const val INV_SHORT = 1f / 32768f

        fun open(file: File): WavFile {
            RandomAccessFile(file, "r").use { raf ->
                val size = raf.length()
                require(size >= WAV_HEADER_BYTES) { "Not a WAV file: ${file.name}" }
                val dataBytes = (size - WAV_HEADER_BYTES) and 3L.inv()
                val map = raf.channel.map(FileChannel.MapMode.READ_ONLY, WAV_HEADER_BYTES.toLong(), dataBytes)
                map.order(ByteOrder.LITTLE_ENDIAN)
                return WavFile(file, map.asShortBuffer(), dataBytes / 4)
            }
        }
    }
}

/** Streams stereo 16-bit PCM into a WAV file; the header is patched on [finish]. */
class WavWriter(private val file: File) : FrameSink, Closeable {
    private val out = BufferedOutputStream(FileOutputStream(file), 1 shl 16)
    private var bytes = ByteArray(0)
    private var closed = false
    var frames = 0L
        private set

    init {
        out.write(ByteArray(WAV_HEADER_BYTES))
    }

    override fun write(l: FloatArray, r: FloatArray, n: Int) {
        if (bytes.size < n * 4) bytes = ByteArray(n * 4)
        var j = 0
        for (i in 0 until n) {
            val a = toShort(l[i])
            val b = toShort(r[i])
            bytes[j] = a.toByte()
            bytes[j + 1] = (a shr 8).toByte()
            bytes[j + 2] = b.toByte()
            bytes[j + 3] = (b shr 8).toByte()
            j += 4
        }
        out.write(bytes, 0, n * 4)
        frames += n
    }

    /** Writes interleaved stereo samples. */
    fun writeInterleaved(samples: ShortArray, frameCount: Int) {
        if (bytes.size < frameCount * 4) bytes = ByteArray(frameCount * 4)
        var j = 0
        for (i in 0 until frameCount * 2) {
            val s = samples[i].toInt()
            bytes[j] = s.toByte()
            bytes[j + 1] = (s shr 8).toByte()
            j += 2
        }
        out.write(bytes, 0, frameCount * 4)
        frames += frameCount
    }

    override fun finish() = close()

    override fun close() {
        if (closed) return
        closed = true
        out.close()
        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(wavHeader(frames))
        }
    }

    companion object {
        fun toShort(v: Float): Int {
            val s = v.coerceIn(-1f, 1f) * 32767f
            return if (s >= 0) (s + 0.5f).toInt() else (s - 0.5f).toInt()
        }
    }
}

fun wavHeader(frames: Long): ByteArray {
    val dataBytes = frames * 4
    val b = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    b.put("RIFF".toByteArray(Charsets.US_ASCII))
    b.putInt((36 + dataBytes).toInt())
    b.put("WAVE".toByteArray(Charsets.US_ASCII))
    b.put("fmt ".toByteArray(Charsets.US_ASCII))
    b.putInt(16)
    b.putShort(1) // PCM
    b.putShort(2) // channels
    b.putInt(SAMPLE_RATE)
    b.putInt(SAMPLE_RATE * 4)
    b.putShort(4)
    b.putShort(16)
    b.put("data".toByteArray(Charsets.US_ASCII))
    b.putInt(dataBytes.toInt())
    return b.array()
}

/** Transparent below 0.85, then eases into the ceiling instead of wrapping or hard clipping. */
fun softClip(v: Float): Float {
    val a = if (v < 0) -v else v
    if (a <= KNEE) return v
    val over = (a - KNEE) / (1f - KNEE)
    val shaped = KNEE + (1f - KNEE) * (over / (1f + over))
    return if (v < 0) -shaped else shaped
}

private const val KNEE = 0.85f

/** Loudest sample per [bucket] frames, scaled to 0..255. Drives the waveform drawings. */
fun computePeaks(src: PcmSource, bucket: Int = PEAK_BUCKET): ByteArray {
    val count = ((src.frames + bucket - 1) / bucket).toInt()
    val out = ByteArray(count)
    val chunk = bucket * 64
    val l = FloatArray(chunk)
    val r = FloatArray(chunk)
    var pos = 0L
    var o = 0
    while (pos < src.frames) {
        val n = minOf(chunk.toLong(), src.frames - pos).toInt()
        src.read(pos, l, r, n)
        var i = 0
        while (i < n) {
            val end = minOf(i + bucket, n)
            var peak = 0f
            for (k in i until end) {
                val a = if (l[k] < 0) -l[k] else l[k]
                val b = if (r[k] < 0) -r[k] else r[k]
                if (a > peak) peak = a
                if (b > peak) peak = b
            }
            out[o++] = (peak.coerceAtMost(1f) * 255f).toInt().toByte()
            i = end
        }
        pos += n
    }
    return out
}

const val PEAK_BUCKET = 256
