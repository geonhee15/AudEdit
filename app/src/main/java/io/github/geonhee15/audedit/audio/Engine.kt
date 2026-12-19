package io.github.geonhee15.audedit.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs

/** Plays a [RenderGraph] through an [AudioTrack]. The graph may be swapped while playing. */
class PlaybackEngine {
    @Volatile
    var graph: RenderGraph = RenderGraph.EMPTY

    @Volatile
    var isPlaying = false
        private set

    /** Called on the main thread when playback runs off the end of the project. */
    var onFinished: (() -> Unit)? = null

    private val main = Handler(Looper.getMainLooper())
    private var track: AudioTrack? = null
    private var thread: Thread? = null
    private var startFrame = 0L

    @Volatile
    private var stoppedAt = 0L

    /** Timeline frame currently being heard. */
    val position: Long
        get() {
            val t = track
            if (!isPlaying || t == null) return stoppedAt
            val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(0L)
            return startFrame + head
        }

    @Synchronized
    fun play(from: Long) {
        stopInternal()
        val minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, BLOCK * 4 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        startFrame = from.coerceAtLeast(0)
        stoppedAt = startFrame
        isPlaying = true
        t.play()
        thread = Thread({ run(t, startFrame) }, "AudEdit-playback").also { it.start() }
    }

    private fun run(t: AudioTrack, from: Long) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val mixer = Mixer()
        val l = FloatArray(BLOCK)
        val r = FloatArray(BLOCK)
        val out = ShortArray(BLOCK * 2)
        var pos = from
        var reachedEnd = false
        while (isPlaying && track === t) {
            val g = graph
            if (pos >= g.length) {
                reachedEnd = true
                break
            }
            val n = minOf(BLOCK.toLong(), g.length - pos).toInt()
            mixer.renderInterleaved(g, pos, l, r, out, n)
            val written = t.write(out, 0, n * 2)
            if (written < 0) break
            pos += written / 2
        }
        if (reachedEnd) {
            // Let the buffered tail play out before reporting the end.
            val target = pos - from
            var waited = 0
            while (isPlaying && track === t && waited < 3000) {
                val head = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(target)
                if (head >= target) break
                Thread.sleep(10)
                waited += 10
            }
            if (isPlaying && track === t) {
                main.post {
                    if (track === t) {
                        stop()
                        stoppedAt = graph.length
                        onFinished?.invoke()
                    }
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        stopInternal()
    }

    private fun stopInternal() {
        val t = track ?: return
        stoppedAt = position
        isPlaying = false
        track = null
        runCatching {
            t.pause()
            t.flush()
        }
        val th = thread
        thread = null
        if (th != null && th !== Thread.currentThread()) runCatching { th.join(400) }
        runCatching { t.release() }
    }

    /** Moves the playhead; keeps playing from the new spot if it was playing. */
    fun seek(frame: Long) {
        val target = frame.coerceAtLeast(0)
        if (isPlaying) play(target) else stoppedAt = target
    }

    companion object {
        private const val BLOCK = 2048
    }
}

/** Records the microphone into a canonical WAV file. */
class Recorder(private val outFile: File) {
    @Volatile
    var isRecording = false
        private set

    /** Peak level (0..1) of the most recent block, for the meter. */
    @Volatile
    var level = 0f
        private set

    @Volatile
    var frames = 0L
        private set

    private val peakLock = Any()
    private var peaks = FloatArray(1024)
    private var peakCount = 0
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    /** Copy of the peak history (about 20 values per second) for the live waveform. */
    fun peakHistory(max: Int): FloatArray = synchronized(peakLock) {
        val n = minOf(max, peakCount)
        peaks.copyOfRange(peakCount - n, peakCount)
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuf <= 0) return false
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf, CHUNK * 8))
        } catch (e: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        val writer = try {
            WavWriter(outFile)
        } catch (e: Exception) {
            rec.release()
            return false
        }
        record = rec
        isRecording = true
        rec.startRecording()
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val mono = ShortArray(CHUNK)
            val stereo = ShortArray(CHUNK * 2)
            try {
                while (isRecording) {
                    val n = rec.read(mono, 0, CHUNK)
                    if (n <= 0) {
                        if (n < 0) break
                        continue
                    }
                    var peak = 0
                    for (i in 0 until n) {
                        val s = mono[i]
                        stereo[i * 2] = s
                        stereo[i * 2 + 1] = s
                        val a = abs(s.toInt())
                        if (a > peak) peak = a
                    }
                    writer.writeInterleaved(stereo, n)
                    frames += n
                    level = peak / 32768f
                    synchronized(peakLock) {
                        if (peakCount == peaks.size) peaks = peaks.copyOf(peaks.size * 2)
                        peaks[peakCount++] = level
                    }
                }
            } finally {
                runCatching { writer.close() }
            }
        }, "AudEdit-record").also { it.start() }
        return true
    }

    /** Stops and finalises the file. Returns the number of frames recorded. */
    fun stop(): Long {
        if (!isRecording) return frames
        isRecording = false
        val rec = record
        record = null
        runCatching { rec?.stop() }
        runCatching { thread?.join(1500) }
        thread = null
        runCatching { rec?.release() }
        level = 0f
        return frames
    }

    companion object {
        private const val CHUNK = 2205 // 50 ms
    }
}

/** Real-time instrument output: a [SynthCore] driven from the UI through a lock-free queue. */
class LiveSynth(context: Context) {
    private val commands = ConcurrentLinkedQueue<(SynthCore) -> Unit>()
    private val sampleRate: Int
    private val framesPerBuffer: Int

    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** Step the sequencer most recently played, or -1 when stopped. */
    @Volatile
    var currentStep = -1
        private set

    init {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        sampleRate = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()?.takeIf { it in 22050..96000 } ?: 48000
        framesPerBuffer = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it in 64..2048 } ?: 256
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread({ run() }, "AudEdit-synth").also { it.start() }
    }

    fun stop() {
        running = false
        runCatching { thread?.join(500) }
        thread = null
        commands.clear()
        currentStep = -1
    }

    fun noteOn(note: Int, velocity: Float = 0.8f) = commands.add { it.noteOn(note, velocity) }

    fun noteOff(note: Int) = commands.add { it.noteOff(note) }

    fun drum(index: Int) = commands.add { it.drum(index) }

    fun allOff() = commands.add { it.allOff() }

    fun setSequence(pattern: Array<BooleanArray>?, bpm: Float, restart: Boolean = false) {
        val copy = pattern?.let { p -> Array(p.size) { p[it].copyOf() } }
        commands.add { it.setSequence(copy, bpm, restart) }
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val track = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, framesPerBuffer * 4 * 2))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            running = false
            return
        }
        val synth = SynthCore(sampleRate)
        val n = framesPerBuffer
        val l = FloatArray(n)
        val r = FloatArray(n)
        val out = ShortArray(n * 2)
        try {
            track.play()
            while (running) {
                while (true) {
                    val cmd = commands.poll() ?: break
                    cmd(synth)
                }
                synth.render(l, r, n)
                currentStep = synth.currentStep
                var j = 0
                for (i in 0 until n) {
                    out[j] = (softClip(l[i]) * 32767f).toInt().toShort()
                    out[j + 1] = (softClip(r[i]) * 32767f).toInt().toShort()
                    j += 2
                }
                if (track.write(out, 0, n * 2) < 0) break
            }
        } finally {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.release() }
        }
    }
}
