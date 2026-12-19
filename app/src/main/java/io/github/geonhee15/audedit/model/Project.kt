package io.github.geonhee15.audedit.model

import io.github.geonhee15.audedit.audio.FX_NONE
import io.github.geonhee15.audedit.audio.RenderParams
import io.github.geonhee15.audedit.audio.SAMPLE_RATE
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.roundToLong

fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(12)

/**
 * A piece of a source file placed on the timeline.
 * [srcStart]/[srcEnd] are frames of the untouched source, so trimming survives speed changes.
 */
data class Clip(
    val id: String = newId(),
    val name: String,
    /** File name inside the project's audio directory. */
    val source: String,
    /** Total frames in the source file. */
    val srcFrames: Long,
    /** Timeline position, in frames. */
    val start: Long,
    val srcStart: Long = 0,
    val srcEnd: Long = srcFrames,
    val speed: Float = 1f,
    val keepPitch: Boolean = true,
    val pitch: Float = 0f,
    val fx: String = FX_NONE,
    val gain: Float = 1f,
    /** Fade lengths in timeline frames. */
    val fadeIn: Long = 0,
    val fadeOut: Long = 0,
    val reversed: Boolean = false,
) {
    /** Length on the timeline, in frames. */
    val length: Long get() = ((srcEnd - srcStart) / speed.toDouble()).roundToLong().coerceAtLeast(1)
    val end: Long get() = start + length
    val params: RenderParams get() = RenderParams(speed, keepPitch, pitch, fx)

    /** Name of the processed file this clip plays from, or null when it plays the source directly. */
    val renderName: String?
        get() = if (params.isIdentity) null else {
            val base = source.substringBeforeLast('.')
            "${base}_s${(speed * 1000).toInt()}_${if (keepPitch) "k" else "n"}_p${(pitch * 100).toInt()}_$fx.wav"
        }

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("source", source).put("srcFrames", srcFrames)
        .put("start", start).put("srcStart", srcStart).put("srcEnd", srcEnd)
        .put("speed", speed.toDouble()).put("keepPitch", keepPitch).put("pitch", pitch.toDouble())
        .put("fx", fx).put("gain", gain.toDouble()).put("fadeIn", fadeIn).put("fadeOut", fadeOut)
        .put("reversed", reversed)

    companion object {
        fun fromJson(o: JSONObject): Clip {
            val srcFrames = o.getLong("srcFrames")
            return Clip(
                id = o.getString("id"),
                name = o.optString("name", "클립"),
                source = o.getString("source"),
                srcFrames = srcFrames,
                start = o.optLong("start", 0),
                srcStart = o.optLong("srcStart", 0),
                srcEnd = o.optLong("srcEnd", srcFrames),
                speed = o.optDouble("speed", 1.0).toFloat(),
                keepPitch = o.optBoolean("keepPitch", true),
                pitch = o.optDouble("pitch", 0.0).toFloat(),
                fx = o.optString("fx", FX_NONE),
                gain = o.optDouble("gain", 1.0).toFloat(),
                fadeIn = o.optLong("fadeIn", 0),
                fadeOut = o.optLong("fadeOut", 0),
                reversed = o.optBoolean("reversed", false),
            )
        }
    }
}

data class Track(
    val id: String = newId(),
    val name: String,
    val color: Int = 0,
    val volume: Float = 1f,
    /** -1 (left) .. 1 (right). */
    val pan: Float = 0f,
    val muted: Boolean = false,
    val solo: Boolean = false,
    val clips: List<Clip> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("color", color).put("volume", volume.toDouble())
        .put("pan", pan.toDouble()).put("muted", muted).put("solo", solo)
        .put("clips", JSONArray().also { arr -> clips.forEach { arr.put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Track {
            val arr = o.optJSONArray("clips") ?: JSONArray()
            return Track(
                id = o.getString("id"),
                name = o.optString("name", "레이어"),
                color = o.optInt("color", 0),
                volume = o.optDouble("volume", 1.0).toFloat(),
                pan = o.optDouble("pan", 0.0).toFloat(),
                muted = o.optBoolean("muted", false),
                solo = o.optBoolean("solo", false),
                clips = List(arr.length()) { Clip.fromJson(arr.getJSONObject(it)) },
            )
        }
    }
}

data class Project(
    val id: String = newId(),
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val modifiedAt: Long = createdAt,
    val tracks: List<Track> = emptyList(),
) {
    /** Timeline length in frames. */
    val length: Long get() = tracks.maxOfOrNull { t -> t.clips.maxOfOrNull { it.end } ?: 0L } ?: 0L
    val clipCount: Int get() = tracks.sumOf { it.clips.size }

    fun findClip(clipId: String?): Clip? {
        if (clipId == null) return null
        for (t in tracks) for (c in t.clips) if (c.id == clipId) return c
        return null
    }

    fun trackOf(clipId: String?): Track? = tracks.firstOrNull { t -> t.clips.any { it.id == clipId } }

    fun mapClip(clipId: String, f: (Clip) -> Clip): Project =
        copy(tracks = tracks.map { t ->
            if (t.clips.none { it.id == clipId }) t else t.copy(clips = t.clips.map { if (it.id == clipId) f(it) else it })
        })

    fun mapTrack(trackId: String, f: (Track) -> Track): Project =
        copy(tracks = tracks.map { if (it.id == trackId) f(it) else it })

    fun removeClip(clipId: String): Project =
        copy(tracks = tracks.map { t -> t.copy(clips = t.clips.filterNot { it.id == clipId }) })

    /** Every file (sources and processed renders) the project still needs on disk. */
    fun referencedSources(): Set<String> = tracks.flatMap { t -> t.clips.map { it.source } }.toSet()

    fun referencedRenders(): Set<String> = tracks.flatMap { t -> t.clips.mapNotNull { it.renderName } }.toSet()

    fun toJson(): JSONObject = JSONObject()
        .put("version", 1).put("id", id).put("name", name)
        .put("createdAt", createdAt).put("modifiedAt", modifiedAt)
        .put("tracks", JSONArray().also { arr -> tracks.forEach { arr.put(it.toJson()) } })

    companion object {
        fun fromJson(o: JSONObject): Project {
            val arr = o.optJSONArray("tracks") ?: JSONArray()
            return Project(
                id = o.getString("id"),
                name = o.optString("name", "프로젝트"),
                createdAt = o.optLong("createdAt", 0),
                modifiedAt = o.optLong("modifiedAt", 0),
                tracks = List(arr.length()) { Track.fromJson(arr.getJSONObject(it)) },
            )
        }
    }
}

/** Splits [clip] at timeline frame [at]; returns null when [at] is not strictly inside it. */
fun splitClip(clip: Clip, at: Long): Pair<Clip, Clip>? {
    if (at <= clip.start || at >= clip.end) return null
    val cut = ((at - clip.start) * clip.speed.toDouble()).roundToLong().coerceIn(1, clip.srcEnd - clip.srcStart - 1)
    val leftLen = at - clip.start
    val rightLen = clip.end - at
    val (first, second) = if (!clip.reversed) {
        clip.copy(srcEnd = clip.srcStart + cut) to clip.copy(srcStart = clip.srcStart + cut)
    } else {
        // A reversed clip plays the end of its source first.
        clip.copy(srcStart = clip.srcEnd - cut) to clip.copy(srcEnd = clip.srcEnd - cut)
    }
    return first.copy(fadeOut = 0, fadeIn = minOf(clip.fadeIn, leftLen)) to
        second.copy(id = newId(), start = at, fadeIn = 0, fadeOut = minOf(clip.fadeOut, rightLen))
}

fun framesToSeconds(frames: Long): Double = frames.toDouble() / SAMPLE_RATE

fun secondsToFrames(seconds: Double): Long = (seconds * SAMPLE_RATE).roundToLong()

fun formatTime(frames: Long, tenths: Boolean = true): String {
    val totalTenths = (frames.coerceAtLeast(0) * 10) / SAMPLE_RATE
    val m = totalTenths / 600
    val s = (totalTenths / 10) % 60
    val t = totalTenths % 10
    val mm = m.toString().padStart(2, '0')
    val ss = s.toString().padStart(2, '0')
    return if (tenths) "$mm:$ss.$t" else "$mm:$ss"
}
