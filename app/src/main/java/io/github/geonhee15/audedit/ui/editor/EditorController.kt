package io.github.geonhee15.audedit.ui.editor

import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.geonhee15.audedit.audio.CancelledRender
import io.github.geonhee15.audedit.audio.FrameSink
import io.github.geonhee15.audedit.audio.Mixer
import io.github.geonhee15.audedit.audio.PlaybackEngine
import io.github.geonhee15.audedit.audio.RenderClip
import io.github.geonhee15.audedit.audio.RenderGraph
import io.github.geonhee15.audedit.audio.RenderParams
import io.github.geonhee15.audedit.audio.RenderTrack
import io.github.geonhee15.audedit.audio.SAMPLE_RATE
import io.github.geonhee15.audedit.audio.WavFile
import io.github.geonhee15.audedit.audio.WavWriter
import io.github.geonhee15.audedit.audio.computePeaks
import io.github.geonhee15.audedit.audio.decodeToWav
import io.github.geonhee15.audedit.audio.encodeM4a
import io.github.geonhee15.audedit.audio.processAudio
import io.github.geonhee15.audedit.data.ProjectRepository
import io.github.geonhee15.audedit.model.Clip
import io.github.geonhee15.audedit.model.Project
import io.github.geonhee15.audedit.model.Track
import io.github.geonhee15.audedit.model.newId
import io.github.geonhee15.audedit.model.splitClip
import io.github.geonhee15.audedit.ui.theme.TrackColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong

class Busy(val message: String, val progress: Float? = null)

class ExportResult(val file: File, val mime: String, val displayName: String)

/** Owns one open project: its state, undo history, playback and every edit operation. */
class EditorController(
    private val app: Application,
    private val repo: ProjectRepository,
    initial: Project,
    private val scope: CoroutineScope,
) {
    var project by mutableStateOf(initial)
        private set
    var selectedClipId by mutableStateOf<String?>(null)
        private set
    var selectedTrackId by mutableStateOf<String?>(null)
        private set
    var playhead by mutableLongStateOf(0L)
    var isPlaying by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var busy by mutableStateOf<Busy?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var exportResult by mutableStateOf<ExportResult?>(null)

    // Timeline viewport, owned here so every tool can scroll or zoom it.
    var pxPerSec by mutableFloatStateOf(70f)
    var scrollX by mutableFloatStateOf(0f)
    var viewportWidth by mutableFloatStateOf(1f)

    /** Gap, in px, left of time zero so the playhead is never clipped at the very start. */
    var leftPad by mutableFloatStateOf(0f)

    /** Waveform peaks by PCM file path; filled in as background scans finish. */
    val peaks = mutableStateMapOf<String, ByteArray>()

    val engine = PlaybackEngine()

    private val undoStack = ArrayDeque<Project>()
    private val redoStack = ArrayDeque<Project>()
    private val pcmCache = HashMap<String, WavFile>()
    private val peaksPending = HashSet<String>()
    private var gestureBase: Project? = null
    private var saveJob: Job? = null
    private var wasPlayingBeforeScrub = false

    @Volatile
    private var cancelRequested = false

    val selectedClip: Clip? get() = project.findClip(selectedClipId)
    val audioDir: File get() = repo.audioDir(project.id)
    private val renderDir: File get() = repo.renderDir(project.id)

    init {
        engine.onFinished = {
            isPlaying = false
            playhead = engine.position
        }
        scope.launch {
            withContext(Dispatchers.IO) { repo.cleanup(initial) }
            // Renders are disposable; rebuild any that went missing.
            for (clip in initial.tracks.flatMap { it.clips }) ensureRender(clip)
            rebuildGraph()
        }
    }

    // ---------------------------------------------------------------- files & graph

    fun pcmFile(clip: Clip): File = clip.renderName?.let { File(renderDir, it) } ?: File(audioDir, clip.source)

    private fun openPcm(file: File): WavFile? {
        pcmCache[file.path]?.let { return it }
        if (!file.exists()) return null
        val wav = runCatching { WavFile.open(file) }.getOrNull() ?: return null
        pcmCache[file.path] = wav
        if (peaksPending.add(file.path)) {
            scope.launch {
                val data = withContext(Dispatchers.Default) { computePeaks(wav) }
                peaks[file.path] = data
            }
        }
        return wav
    }

    /** Frame inside a clip's PCM file that corresponds to the start of its source region. */
    fun pcmOffset(clip: Clip): Long = (clip.srcStart / clip.speed.toDouble()).roundToLong()

    private fun buildGraph(p: Project): RenderGraph {
        val anySolo = p.tracks.any { it.solo }
        val tracks = p.tracks.mapNotNull { t ->
            // Open every clip, audible or not: this is also what gets its waveform scanned.
            val clips = t.clips.mapNotNull { c ->
                val pcm = openPcm(pcmFile(c)) ?: return@mapNotNull null
                RenderClip(pcm, c.start, c.length, pcmOffset(c), c.reversed, c.gain, c.fadeIn, c.fadeOut)
            }
            val audible = !t.muted && (!anySolo || t.solo)
            if (!audible) return@mapNotNull null
            val gl = t.volume * (if (t.pan > 0) 1f - t.pan else 1f)
            val gr = t.volume * (if (t.pan < 0) 1f + t.pan else 1f)
            RenderTrack(clips, gl, gr)
        }
        return RenderGraph(tracks)
    }

    private fun rebuildGraph() {
        engine.graph = buildGraph(project)
    }

    // ---------------------------------------------------------------- history

    private fun apply(p: Project, save: Boolean = true) {
        project = p
        if (project.findClip(selectedClipId) == null) selectedClipId = null
        if (project.tracks.none { it.id == selectedTrackId }) selectedTrackId = null
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
        rebuildGraph()
        if (save) scheduleSave()
    }

    /** Applies an edit as one undoable step. */
    fun commit(p: Project) {
        if (p == project) return
        undoStack.addLast(project)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        apply(p.copy(modifiedAt = System.currentTimeMillis()))
    }

    fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(project)
        apply(prev)
    }

    fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(project)
        apply(next)
    }

    /** Start of a continuous edit (drag, slider); everything until [endGesture] is one undo step. */
    fun beginGesture() {
        if (gestureBase == null) gestureBase = project
    }

    fun transient(p: Project) {
        if (gestureBase == null) {
            commit(p)
        } else {
            apply(p, save = false)
        }
    }

    fun endGesture() {
        val base = gestureBase ?: return
        gestureBase = null
        if (base != project) {
            undoStack.addLast(base)
            if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
            redoStack.clear()
            apply(project.copy(modifiedAt = System.currentTimeMillis()))
        }
    }

    private fun scheduleSave() {
        saveJob?.cancel()
        val snapshot = project
        saveJob = scope.launch {
            delay(350)
            withContext(Dispatchers.IO) { repo.save(snapshot) }
        }
    }

    /** Stops audio and writes the project out. Call when leaving the editor. */
    fun close() {
        gestureBase = null
        engine.onFinished = null
        engine.stop()
        isPlaying = false
        saveJob?.cancel()
        runCatching { repo.save(project) }
    }

    fun cancelBusy() {
        cancelRequested = true
    }

    private fun setProgress(text: String, p: Float?) {
        busy = Busy(text, p)
    }

    // ---------------------------------------------------------------- transport

    fun play() {
        if (engine.graph.length == 0L) {
            message = "재생할 오디오가 없어요"
            return
        }
        val from = if (playhead >= engine.graph.length) 0L else playhead
        playhead = from
        engine.play(from)
        isPlaying = true
    }

    fun pause() {
        if (!isPlaying) return
        engine.stop()
        isPlaying = false
        playhead = engine.position
    }

    fun togglePlay() = if (isPlaying) pause() else play()

    fun seek(frame: Long) {
        val target = frame.coerceAtLeast(0)
        playhead = target
        engine.seek(target)
    }

    fun scrubStart() {
        wasPlayingBeforeScrub = isPlaying
        if (isPlaying) pause()
    }

    fun scrubEnd() {
        if (wasPlayingBeforeScrub) play()
        wasPlayingBeforeScrub = false
    }

    // ---------------------------------------------------------------- viewport

    fun frameToPx(frame: Long): Float = frame.toFloat() / SAMPLE_RATE * pxPerSec

    fun pxToFrame(px: Float): Long = (px / pxPerSec * SAMPLE_RATE).roundToLong()

    /** Horizontal screen position of a timeline frame inside the timeline viewport. */
    fun frameToScreen(frame: Long): Float = frameToPx(frame) - scrollX + leftPad

    fun screenToFrame(x: Float): Long = pxToFrame(x + scrollX - leftPad)

    private fun maxScroll(): Float = (frameToPx(project.length) - viewportWidth * 0.3f).coerceAtLeast(0f)

    fun scrollBy(dx: Float) {
        scrollX = (scrollX + dx).coerceIn(0f, maxOf(maxScroll(), scrollX))
    }

    fun zoomAround(factor: Float, focusPx: Float = viewportWidth / 2) {
        val time = (scrollX + focusPx - leftPad) / pxPerSec
        pxPerSec = (pxPerSec * factor).coerceIn(MIN_PX_PER_SEC, MAX_PX_PER_SEC)
        scrollX = (time * pxPerSec - focusPx + leftPad).coerceAtLeast(0f)
    }

    fun setZoom(px: Float, focusTime: Float, focusPx: Float) {
        pxPerSec = px.coerceIn(MIN_PX_PER_SEC, MAX_PX_PER_SEC)
        scrollX = (focusTime * pxPerSec - focusPx + leftPad).coerceAtLeast(0f)
    }

    /** Fits the whole project into the viewport. */
    fun zoomToFit() {
        val seconds = project.length.toFloat() / SAMPLE_RATE
        if (seconds <= 0f) return
        pxPerSec = ((viewportWidth - leftPad) * 0.94f / seconds).coerceIn(MIN_PX_PER_SEC, MAX_PX_PER_SEC)
        scrollX = 0f
    }

    fun revealFrame(frame: Long) {
        val x = frameToScreen(frame)
        if (x < 0f || x > viewportWidth * 0.9f) {
            scrollX = (frameToPx(frame) - viewportWidth * 0.2f).coerceAtLeast(0f)
        }
    }

    // ---------------------------------------------------------------- selection

    fun selectClip(clipId: String?) {
        selectedClipId = clipId
        if (clipId != null) selectedTrackId = project.trackOf(clipId)?.id
    }

    fun selectTrack(trackId: String?) {
        selectedTrackId = trackId
        if (selectedClip != null && project.trackOf(selectedClipId)?.id != trackId) selectedClipId = null
    }

    // ---------------------------------------------------------------- tracks

    fun addTrack(): Track {
        val t = Track(name = "레이어 ${project.tracks.size + 1}", color = nextColor(project))
        commit(project.copy(tracks = project.tracks + t))
        selectedTrackId = t.id
        return t
    }

    private fun nextColor(p: Project): Int {
        val used = p.tracks.map { it.color }
        return (0 until TrackColors.size).firstOrNull { it !in used } ?: (p.tracks.size % TrackColors.size)
    }

    fun removeTrack(trackId: String) = commit(project.copy(tracks = project.tracks.filterNot { it.id == trackId }))

    fun updateTrack(trackId: String, f: (Track) -> Track) = transient(project.mapTrack(trackId, f))

    fun toggleMute(trackId: String) = commit(project.mapTrack(trackId) { it.copy(muted = !it.muted) })

    fun toggleSolo(trackId: String) = commit(project.mapTrack(trackId) { it.copy(solo = !it.solo) })

    fun moveTrack(trackId: String, delta: Int) {
        val list = project.tracks.toMutableList()
        val i = list.indexOfFirst { it.id == trackId }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val t = list.removeAt(i)
        list.add(j, t)
        commit(project.copy(tracks = list))
    }

    fun renameProject(name: String) = commit(project.copy(name = name))

    // ---------------------------------------------------------------- adding audio

    /** Puts [clip] on the selected layer when it is free there, otherwise on a fresh layer. */
    private fun placeClip(p: Project, clip: Clip, layerName: String?): Project {
        fun free(t: Track) = t.clips.none { it.start < clip.end && clip.start < it.end }
        val target = p.tracks.firstOrNull { it.id == selectedTrackId && free(it) }
            ?: p.tracks.firstOrNull { it.clips.isEmpty() }
        if (target != null) return p.mapTrack(target.id) { it.copy(clips = it.clips + clip) }
        val t = Track(name = layerName ?: "레이어 ${p.tracks.size + 1}", color = nextColor(p), clips = listOf(clip))
        return p.copy(tracks = p.tracks + t)
    }

    private fun addClip(file: File, frames: Long, name: String, at: Long, layerName: String? = null) {
        val clip = Clip(name = name, source = file.name, srcFrames = frames, start = at.coerceAtLeast(0))
        commit(placeClip(project, clip, layerName))
        selectClip(clip.id)
        revealFrame(clip.start)
    }

    private fun displayName(uri: Uri): String {
        var name: String? = null
        runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0)
            }
        }
        return (name ?: uri.lastPathSegment ?: "오디오").substringBeforeLast('.')
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val at = playhead
        cancelRequested = false
        scope.launch {
            var failed = 0
            for ((i, uri) in uris.withIndex()) {
                val label = if (uris.size > 1) "가져오는 중 (${i + 1}/${uris.size})" else "가져오는 중"
                setProgress(label, 0f)
                val file = repo.newAudioFile(project.id)
                try {
                    val frames = withContext(Dispatchers.IO) {
                        decodeToWav(app, uri, file, { setProgress(label, it) }, { cancelRequested })
                    }
                    addClip(file, frames, displayName(uri), at)
                } catch (e: CancelledRender) {
                    break
                } catch (e: Throwable) {
                    failed++
                }
            }
            busy = null
            if (failed > 0) message = "지원하지 않는 파일이 ${failed}개 있어요"
        }
    }

    /** Adds a finished recording (already a canonical WAV inside the project's audio dir). */
    fun addRecording(file: File, frames: Long, name: String, at: Long) {
        if (frames <= 0) {
            file.delete()
            return
        }
        addClip(file, frames, name, at)
    }

    /** Renders generated audio (instruments) in the background and adds it at the playhead. */
    fun addRendered(name: String, layerName: String, at: Long = playhead, render: (FrameSink) -> Unit) {
        scope.launch {
            setProgress("오디오 만드는 중", null)
            val file = repo.newAudioFile(project.id)
            try {
                val frames = withContext(Dispatchers.Default) {
                    val writer = WavWriter(file)
                    try {
                        render(writer)
                    } finally {
                        writer.close()
                    }
                    writer.frames
                }
                if (frames > 0) addClip(file, frames, name, at, layerName) else file.delete()
            } catch (e: Throwable) {
                file.delete()
                message = "오디오를 만들지 못했어요"
            } finally {
                busy = null
            }
        }
    }

    // ---------------------------------------------------------------- clip edits

    fun deleteSelectedClip() {
        val id = selectedClipId ?: return
        commit(project.removeClip(id))
    }

    fun duplicateSelectedClip() {
        val clip = selectedClip ?: return
        val track = project.trackOf(clip.id) ?: return
        val copy = clip.copy(id = newId(), start = clip.end)
        commit(project.mapTrack(track.id) { it.copy(clips = it.clips + copy) })
        selectClip(copy.id)
        revealFrame(copy.start)
    }

    /** Cuts the selected clip at the playhead, or every clip under it when nothing is selected. */
    fun splitAtPlayhead() {
        val at = playhead
        val selected = selectedClip
        val targets = if (selected != null) listOf(selected) else project.tracks.flatMap { it.clips }
        var p = project
        var count = 0
        for (clip in targets) {
            val (a, b) = splitClip(clip, at) ?: continue
            val track = p.trackOf(clip.id) ?: continue
            p = p.mapTrack(track.id) { t -> t.copy(clips = t.clips.flatMap { if (it.id == clip.id) listOf(a, b) else listOf(it) }) }
            count++
        }
        if (count == 0) {
            message = "재생 헤드를 자를 클립 위에 놓아주세요"
        } else {
            commit(p)
        }
    }

    fun toggleReverse() {
        val clip = selectedClip ?: return
        commit(project.mapClip(clip.id) { it.copy(reversed = !it.reversed) })
    }

    fun renameClip(clipId: String, name: String) = commit(project.mapClip(clipId) { it.copy(name = name) })

    fun updateClip(clipId: String, f: (Clip) -> Clip) = transient(project.mapClip(clipId, f))

    /** Moves a clip in time and, optionally, onto another layer. Part of a drag gesture. */
    fun moveClip(clipId: String, start: Long, trackIndex: Int) {
        val clip = project.findClip(clipId) ?: return
        val from = project.trackOf(clipId) ?: return
        val to = project.tracks.getOrNull(trackIndex) ?: from
        val moved = clip.copy(start = start.coerceAtLeast(0))
        val p = if (to.id == from.id) {
            project.mapClip(clipId) { moved }
        } else {
            project.copy(tracks = project.tracks.map { t ->
                when (t.id) {
                    from.id -> t.copy(clips = t.clips.filterNot { it.id == clipId })
                    to.id -> t.copy(clips = t.clips + moved)
                    else -> t
                }
            })
        }
        transient(p)
        if (to.id != from.id) selectedTrackId = to.id
    }

    /**
     * Drags one edge of a clip. [original] is the clip as it was when the drag began and
     * [deltaFrames] how far the edge has moved on the timeline since then.
     */
    fun trimClip(original: Clip, leftEdge: Boolean, deltaFrames: Long) {
        val speed = original.speed.toDouble()
        val minSrc = (0.05 * SAMPLE_RATE * speed).roundToLong().coerceAtLeast(16)
        val trimmed = if (leftEdge) {
            val d = deltaFrames.coerceAtLeast(-original.start)
            if (!original.reversed) {
                val s = (original.srcStart + (d * speed).roundToLong()).coerceIn(0, original.srcEnd - minSrc)
                original.copy(srcStart = s, start = original.start + ((s - original.srcStart) / speed).roundToLong())
            } else {
                val e = (original.srcEnd - (d * speed).roundToLong()).coerceIn(original.srcStart + minSrc, original.srcFrames)
                original.copy(srcEnd = e, start = original.start + ((original.srcEnd - e) / speed).roundToLong())
            }
        } else {
            if (!original.reversed) {
                val e = (original.srcEnd + (deltaFrames * speed).roundToLong()).coerceIn(original.srcStart + minSrc, original.srcFrames)
                original.copy(srcEnd = e)
            } else {
                val s = (original.srcStart - (deltaFrames * speed).roundToLong()).coerceIn(0, original.srcEnd - minSrc)
                original.copy(srcStart = s)
            }
        }
        val len = trimmed.length
        val fitted = trimmed.copy(fadeIn = minOf(trimmed.fadeIn, len / 2), fadeOut = minOf(trimmed.fadeOut, len / 2))
        transient(project.mapClip(original.id) { fitted })
    }

    /** Changes speed / pitch / effect; renders the processed audio first when needed. */
    fun applyParams(clipId: String, params: RenderParams) {
        val clip = project.findClip(clipId) ?: return
        var updated = clip.copy(speed = params.speed, keepPitch = params.keepPitch, pitch = params.pitch, fx = params.fx)
        val len = updated.length
        updated = updated.copy(fadeIn = minOf(updated.fadeIn, len / 2), fadeOut = minOf(updated.fadeOut, len / 2))
        if (updated == clip) return
        scope.launch {
            if (ensureRender(updated)) commit(project.mapClip(clipId) { updated })
        }
    }

    private suspend fun ensureRender(clip: Clip): Boolean {
        val name = clip.renderName ?: return true
        val out = File(renderDir, name)
        if (out.exists()) return true
        val src = openPcm(File(audioDir, clip.source)) ?: return false
        cancelRequested = false
        setProgress("효과 적용 중", 0f)
        val tmp = File(renderDir, "$name.tmp")
        return try {
            withContext(Dispatchers.Default) {
                val writer = WavWriter(tmp)
                try {
                    processAudio(src, clip.params, writer, { setProgress("효과 적용 중", it) }, { cancelRequested })
                } finally {
                    writer.close()
                }
                if (!tmp.renameTo(out)) throw IllegalStateException("rename failed")
            }
            true
        } catch (e: CancelledRender) {
            tmp.delete()
            false
        } catch (e: Throwable) {
            tmp.delete()
            message = "효과를 적용하지 못했어요"
            false
        } finally {
            busy = null
        }
    }

    // ---------------------------------------------------------------- export

    /** Mixes the project down to a file in the cache; the UI then saves or shares it. */
    fun export(format: String) {
        val graph = buildGraph(project)
        if (graph.length == 0L) {
            message = "내보낼 오디오가 없어요"
            return
        }
        pause()
        cancelRequested = false
        scope.launch {
            setProgress("내보내는 중", 0f)
            val dir = File(app.cacheDir, "exports").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val safeName = project.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "AudEdit" }
            val file = File(dir, "$safeName.$format")
            try {
                withContext(Dispatchers.Default) {
                    val mixer = Mixer()
                    val block = 2048
                    val l = FloatArray(block)
                    val r = FloatArray(block)
                    var pos = 0L
                    val total = graph.length
                    if (format == "wav") {
                        val out = ShortArray(block * 2)
                        val writer = WavWriter(file)
                        try {
                            while (pos < total) {
                                if (cancelRequested) throw CancelledRender()
                                val n = minOf(block.toLong(), total - pos).toInt()
                                mixer.renderInterleaved(graph, pos, l, r, out, n)
                                writer.writeInterleaved(out, n)
                                pos += n
                                setProgress("내보내는 중", pos.toFloat() / total)
                            }
                        } finally {
                            writer.close()
                        }
                    } else {
                        encodeM4a(
                            file, total,
                            pull = { out, frames ->
                                mixer.renderInterleaved(graph, pos, l, r, out, frames)
                                pos += frames
                            },
                            progress = { setProgress("내보내는 중", it) },
                            cancelled = { cancelRequested },
                        )
                    }
                }
                exportResult = ExportResult(file, if (format == "wav") "audio/x-wav" else "audio/mp4", file.name)
            } catch (e: CancelledRender) {
                file.delete()
            } catch (e: Throwable) {
                file.delete()
                message = "내보내지 못했어요"
            } finally {
                busy = null
            }
        }
    }

    /** Copies an export into the shared Music/AudEdit folder (Android 10+). */
    fun saveToMusic(result: ExportResult) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val values = ContentValues().apply {
                        put(MediaStore.Audio.Media.DISPLAY_NAME, result.displayName)
                        put(MediaStore.Audio.Media.MIME_TYPE, result.mime)
                        put(MediaStore.Audio.Media.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/AudEdit")
                        put(MediaStore.Audio.Media.IS_PENDING, 1)
                    }
                    val resolver = app.contentResolver
                    val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)!!
                    resolver.openOutputStream(uri)!!.use { out -> result.file.inputStream().use { it.copyTo(out) } }
                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                }.isSuccess
            }
            message = if (ok) "Music/AudEdit 폴더에 저장했어요" else "저장하지 못했어요"
        }
    }

    /** Copies an export to a location the user picked with the system file dialog. */
    fun saveToUri(result: ExportResult, uri: Uri) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    app.contentResolver.openOutputStream(uri)!!.use { out -> result.file.inputStream().use { it.copyTo(out) } }
                }.isSuccess
            }
            message = if (ok) "저장했어요" else "저장하지 못했어요"
        }
    }

    /** Frame the dragged edge/clip should snap to, or [frame] itself when nothing is close. */
    fun snap(frame: Long, ignoreClipId: String?, thresholdFrames: Long): Long {
        var best = frame
        var bestDist = thresholdFrames + 1
        fun consider(candidate: Long) {
            val d = abs(candidate - frame)
            if (d < bestDist) {
                bestDist = d
                best = candidate
            }
        }
        consider(0)
        consider(playhead)
        for (t in project.tracks) for (c in t.clips) {
            if (c.id == ignoreClipId) continue
            consider(c.start)
            consider(c.end)
        }
        return best
    }

    companion object {
        const val MIN_PX_PER_SEC = 2f
        const val MAX_PX_PER_SEC = 1500f
        private const val MAX_UNDO = 60
    }
}
