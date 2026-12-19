package io.github.geonhee15.audedit.audio

/** A clip resolved to concrete audio, ready to be mixed. All positions are in frames. */
class RenderClip(
    val pcm: PcmSource,
    /** Timeline position of the clip's first frame. */
    val start: Long,
    val length: Long,
    /** Frame inside [pcm] heard at the start of the clip (or at its end when [reversed]). */
    val offset: Long,
    val reversed: Boolean,
    val gain: Float,
    val fadeIn: Long,
    val fadeOut: Long,
)

class RenderTrack(val clips: List<RenderClip>, val gainL: Float, val gainR: Float)

/** Immutable snapshot of everything audible; swapped atomically while playing. */
class RenderGraph(val tracks: List<RenderTrack>) {
    val length: Long = tracks.maxOfOrNull { t -> t.clips.maxOfOrNull { it.start + it.length } ?: 0L } ?: 0L

    companion object {
        val EMPTY = RenderGraph(emptyList())
    }
}

class Mixer {
    private var tmpL = FloatArray(0)
    private var tmpR = FloatArray(0)

    /** Mixes [n] frames starting at timeline frame [pos]. Output is not yet limited. */
    fun render(graph: RenderGraph, pos: Long, outL: FloatArray, outR: FloatArray, n: Int) {
        java.util.Arrays.fill(outL, 0, n, 0f)
        java.util.Arrays.fill(outR, 0, n, 0f)
        if (tmpL.size < n) {
            tmpL = FloatArray(n)
            tmpR = FloatArray(n)
        }
        for (track in graph.tracks) {
            if (track.gainL == 0f && track.gainR == 0f) continue
            for (clip in track.clips) {
                val a = maxOf(pos, clip.start)
                val b = minOf(pos + n, clip.start + clip.length)
                if (b <= a) continue
                val count = (b - a).toInt()
                val t0 = a - clip.start
                val outOff = (a - pos).toInt()
                if (clip.reversed) {
                    // Timeline frame t plays pcm frame (offset + length - 1 - t).
                    clip.pcm.read(clip.offset + clip.length - t0 - count, tmpL, tmpR, count)
                } else {
                    clip.pcm.read(clip.offset + t0, tmpL, tmpR, count)
                }
                for (i in 0 until count) {
                    val t = t0 + i
                    var g = clip.gain
                    if (t < clip.fadeIn) g *= t.toFloat() / clip.fadeIn
                    val left = clip.length - t
                    if (left < clip.fadeOut) g *= left.toFloat() / clip.fadeOut
                    val s = if (clip.reversed) count - 1 - i else i
                    outL[outOff + i] += tmpL[s] * g * track.gainL
                    outR[outOff + i] += tmpR[s] * g * track.gainR
                }
            }
        }
    }

    /** Renders, limits and interleaves into 16-bit samples. */
    fun renderInterleaved(
        graph: RenderGraph,
        pos: Long,
        outL: FloatArray,
        outR: FloatArray,
        out: ShortArray,
        n: Int,
    ) {
        render(graph, pos, outL, outR, n)
        var j = 0
        for (i in 0 until n) {
            out[j] = (softClip(outL[i]) * 32767f).toInt().toShort()
            out[j + 1] = (softClip(outR[i]) * 32767f).toInt().toShort()
            j += 2
        }
    }
}
