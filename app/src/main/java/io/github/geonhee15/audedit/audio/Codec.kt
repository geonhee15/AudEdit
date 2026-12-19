package io.github.geonhee15.audedit.audio

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes the first audio track of [uri] (any format the device can play, including the
 * soundtrack of a video) into a canonical 44.1 kHz stereo WAV. Returns the frame count.
 */
fun decodeToWav(
    context: Context,
    uri: Uri,
    outFile: File,
    progress: (Float) -> Unit = {},
    cancelled: () -> Boolean = { false },
): Long {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    val writer = WavWriter(outFile)
    try {
        extractor.setDataSource(context, uri, null)
        var trackIndex = -1
        var format: MediaFormat? = null
        for (i in 0 until extractor.trackCount) {
            val f = extractor.getTrackFormat(i)
            if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) {
                trackIndex = i
                format = f
                break
            }
        }
        if (trackIndex < 0 || format == null) throw IllegalArgumentException("오디오 트랙을 찾을 수 없어요")
        extractor.selectTrack(trackIndex)
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L

        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        codec.configure(format, null, null, 0)
        codec.start()

        var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false
        var sink: FrameSink? = null
        var l = FloatArray(0)
        var r = FloatArray(0)

        val info = MediaCodec.BufferInfo()
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            if (cancelled()) throw CancelledRender()
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val buf = codec.getInputBuffer(inIndex)!!
                    val size = extractor.readSampleData(buf, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, 10_000)
            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                val of = codec.outputFormat
                sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                pcmFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                    of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
            } else if (outIndex >= 0) {
                if (info.size > 0) {
                    if (sink == null) {
                        sink = if (sampleRate == SAMPLE_RATE) writer else Resampler(sampleRate.toDouble() / SAMPLE_RATE, writer)
                    }
                    val buf = codec.getOutputBuffer(outIndex)!!
                    buf.position(info.offset)
                    buf.limit(info.offset + info.size)
                    buf.order(ByteOrder.nativeOrder())
                    val bytesPerSample = if (pcmFloat) 4 else 2
                    val frames = info.size / (bytesPerSample * channels)
                    if (l.size < frames) {
                        l = FloatArray(frames)
                        r = FloatArray(frames)
                    }
                    if (pcmFloat) {
                        val fb = buf.asFloatBuffer()
                        for (i in 0 until frames) {
                            val a = fb.get(i * channels)
                            l[i] = a
                            r[i] = if (channels > 1) fb.get(i * channels + 1) else a
                        }
                    } else {
                        val sb = buf.asShortBuffer()
                        for (i in 0 until frames) {
                            val a = sb.get(i * channels) / 32768f
                            l[i] = a
                            r[i] = if (channels > 1) sb.get(i * channels + 1) / 32768f else a
                        }
                    }
                    sink.write(l, r, frames)
                    if (durationUs > 0) progress((info.presentationTimeUs.toFloat() / durationUs).coerceIn(0f, 1f))
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        if (sink != null && sink !== writer) sink.finish()
        writer.close()
        if (writer.frames == 0L) throw IllegalArgumentException("오디오를 읽지 못했어요")
        return writer.frames
    } catch (e: Throwable) {
        writer.close()
        outFile.delete()
        throw e
    } finally {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        runCatching { extractor.release() }
    }
}

/**
 * Encodes [totalFrames] of interleaved stereo 16-bit audio, pulled block by block from
 * [pull], into an AAC `.m4a` file.
 */
fun encodeM4a(
    outFile: File,
    totalFrames: Long,
    pull: (out: ShortArray, frames: Int) -> Unit,
    progress: (Float) -> Unit = {},
    cancelled: () -> Boolean = { false },
) {
    val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 2)
    format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
    format.setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
    format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    var muxer: MediaMuxer? = null
    var muxerStarted = false
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        val info = MediaCodec.BufferInfo()
        val block = ShortArray(2048 * 2)
        var fed = 0L
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            if (cancelled()) throw CancelledRender()
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(10_000)
                if (inIndex >= 0) {
                    val buf: ByteBuffer = codec.getInputBuffer(inIndex)!!
                    buf.clear()
                    val pts = fed * 1_000_000L / SAMPLE_RATE
                    if (fed >= totalFrames) {
                        codec.queueInputBuffer(inIndex, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        val frames = minOf(minOf(2048L, totalFrames - fed).toInt(), buf.capacity() / 4)
                        pull(block, frames)
                        buf.order(ByteOrder.nativeOrder()).asShortBuffer().put(block, 0, frames * 2)
                        codec.queueInputBuffer(inIndex, 0, frames * 4, pts, 0)
                        fed += frames
                        progress(fed.toFloat() / totalFrames)
                    }
                }
            }
            var draining = true
            while (draining) {
                val outIndex = codec.dequeueOutputBuffer(info, if (inputDone) 10_000 else 0)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    outIndex >= 0 -> {
                        val buf = codec.getOutputBuffer(outIndex)!!
                        val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (info.size > 0 && !isConfig && muxerStarted) {
                            buf.position(info.offset)
                            buf.limit(info.offset + info.size)
                            muxer.writeSampleData(track, buf, info)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                            draining = false
                        }
                    }
                    else -> draining = false
                }
            }
        }
    } catch (e: Throwable) {
        outFile.delete()
        throw e
    } finally {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { if (muxerStarted) muxer?.stop() }
        runCatching { muxer?.release() }
    }
}
