package io.github.geonhee15.audedit

import android.Manifest
import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.pinch
import androidx.compose.ui.geometry.Offset
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.geonhee15.audedit.audio.DRUM_COUNT
import io.github.geonhee15.audedit.audio.DRUM_STEPS
import io.github.geonhee15.audedit.audio.TimedEvent
import io.github.geonhee15.audedit.audio.WavWriter
import io.github.geonhee15.audedit.audio.drumPatternEvents
import io.github.geonhee15.audedit.audio.renderEvents
import io.github.geonhee15.audedit.data.ProjectRepository
import io.github.geonhee15.audedit.model.Clip
import io.github.geonhee15.audedit.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Drives the real activity on the JVM: opens a seeded project, edits it and walks through
 * every panel. Screenshots of each step land in build/screenshots.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], qualifiers = "w393dp-h851dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UiWalkthroughTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private var projectId = ""

    @get:Rule(order = 0)
    val seed = object : ExternalResource() {
        override fun before() {
            // Robolectric makes a new Application for every test, but AndroidX keeps the first one in a
            // static view-model factory. Clear it so each test's view model sees its own storage.
            androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java.declaredFields
                .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory::class.java }
                .forEach { it.isAccessible = true; it.set(null, null) }
            shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
            val repo = ProjectRepository(app)
            val project = repo.create("여름 데모")
            projectId = project.id

            val drums = repo.newAudioFile(project.id)
            val pattern = Array(DRUM_COUNT) { BooleanArray(DRUM_STEPS) }
            for (s in 0 until DRUM_STEPS) {
                pattern[0][s] = s % 8 == 0
                pattern[1][s] = s % 8 == 4
                pattern[2][s] = s % 2 == 0
            }
            val (events, total) = drumPatternEvents(pattern, 100f, 3)
            val drumWriter = WavWriter(drums)
            renderEvents(events, total, drumWriter)

            val piano = repo.newAudioFile(project.id)
            val notes = ArrayList<TimedEvent>()
            for ((i, note) in listOf(60, 64, 67, 72, 67, 64, 60, 55).withIndex()) {
                notes.add(TimedEvent(i * 22050L, TimedEvent.NOTE_ON, note, 0.9f))
                notes.add(TimedEvent(i * 22050L + 18000L, TimedEvent.NOTE_OFF, note))
            }
            val pianoWriter = WavWriter(piano)
            renderEvents(notes, 5L * 44100, pianoWriter)

            repo.save(
                project.copy(
                    tracks = listOf(
                        Track(name = "드럼", color = 0, clips = listOf(Clip(name = "드럼 100BPM", source = drums.name, srcFrames = drumWriter.frames, start = 0))),
                        Track(name = "피아노", color = 1, clips = listOf(Clip(name = "피아노 1", source = piano.name, srcFrames = pianoWriter.frames, start = 44100, fadeOut = 30000))),
                    )
                )
            )
        }
    }

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    /** Draws every window (activity, sheets, dialogs) into one image, bottom to top. */
    private fun shot(name: String) {
        val dir = File(System.getProperty("audedit.screenshots") ?: "build/screenshots").apply { mkdirs() }
        rule.waitForIdle()
        rule.runOnUiThread {
            val decor = rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            for (view in android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                canvas.save()
                canvas.translate(location[0].toFloat(), location[1].toFloat())
                view.draw(canvas)
                canvas.restore()
            }
            FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /**
     * Robolectric's main looper is paused, so work finishing on background threads only
     * reaches the UI when the looper is drained; plain waitUntil would never see it.
     */
    private fun until(timeoutMs: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            rule.waitForIdle()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (condition()) return
            if (System.currentTimeMillis() > deadline) throw AssertionError("condition not met within $timeoutMs ms")
            Thread.sleep(20)
        }
    }

    /** Steps the paused test clock; used while something on screen animates forever. */
    private fun frames(count: Int) {
        repeat(count) {
            rule.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    /** Taps the scrim above a bottom sheet, which closes it like a real user would. */
    private fun dismissSheet() {
        rule.onAllNodes(isRoot()).onLast().performTouchInput { click(Offset(width / 2f, 40f)) }
        until(3000) { rule.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1 }
    }

    private fun editor() = rule.activity.let { androidx.lifecycle.ViewModelProvider(it)[AppViewModel::class.java].editor!! }

    @Test
    fun walkthrough() {
        shot("01_home")
        rule.onNodeWithText("여름 데모").performClick()
        until(5000) { rule.onAllNodesWithText("오디오 추가").fetchSemanticsNodes().isNotEmpty() }
        val c = editor()
        until(5000) { c.peaks.size == 2 }
        shot("02_editor")
        assertEquals(2, c.project.clipCount)

        // Tap the first clip (first lane, a little right of the layer headers).
        rule.onAllNodes(isRoot()).onLast().performTouchInput { click(Offset(width * 0.45f, height * 0.19f)) }
        until(3000) { c.selectedClipId != null }
        val clipId = c.selectedClipId!!
        shot("03_clip_selected")

        // Speed sheet: 2x halves the clip.
        val before = c.project.findClip(clipId)!!.length
        rule.onNodeWithText("속도").performClick()
        shot("04_speed_sheet")
        rule.onNodeWithText("2x").performClick()
        rule.onNodeWithText("적용").performClick()
        until(20000) { c.busy == null && c.project.findClip(clipId)!!.speed == 2f }
        assertEquals(before / 2, c.project.findClip(clipId)!!.length)
        assertTrue(c.pcmFile(c.project.findClip(clipId)!!).exists())
        until(5000) { c.peaks.size == 3 }
        shot("05_after_speed")

        // Undo and redo.
        rule.onNodeWithContentDescription("실행 취소").performClick()
        rule.waitForIdle()
        assertEquals(1f, c.project.findClip(clipId)!!.speed)
        rule.onNodeWithContentDescription("다시 실행").performClick()
        rule.waitForIdle()
        assertEquals(2f, c.project.findClip(clipId)!!.speed)

        // Voice changer sheet.
        rule.onNodeWithText("변조").performClick()
        shot("06_pitch_sheet")
        rule.onNodeWithText("다람쥐").performClick()
        rule.onNodeWithText("적용").performClick()
        until(20000) { c.busy == null && c.project.findClip(clipId)!!.pitch == 9f }

        // Volume & fades.
        rule.onNodeWithText("볼륨·페이드").performClick()
        shot("07_volume_sheet")
        dismissSheet()

        // Split at the playhead.
        rule.runOnUiThread { c.seek(c.project.findClip(clipId)!!.start + 20000) }
        rule.onNodeWithText("자르기").performClick()
        rule.waitForIdle()
        assertEquals(3, c.project.clipCount)

        // Drag-pan the timeline and move the playhead on the ruler.
        rule.onAllNodes(isRoot()).onLast().performTouchInput {
            swipe(Offset(width * 0.9f, height * 0.6f), Offset(width * 0.5f, height * 0.6f), 200)
        }
        rule.waitForIdle()
        shot("08_after_split")

        // Add-audio sheet and the instruments.
        rule.onNodeWithText("오디오 추가").performClick()
        shot("09_add_sheet")
        rule.onNodeWithText("16스텝 시퀀서로 비트 만들기").performClick()
        rule.waitForIdle()
        shot("10_drums")
        rule.onNodeWithText("힙합").performClick()
        rule.onNodeWithText("프로젝트에 추가").performClick()
        until(20000) { c.busy == null && c.project.clipCount == 4 }
        shot("11_after_drums")

        rule.onNodeWithText("오디오 추가").performClick()
        rule.onNodeWithText("건반을 연주해서 녹음").performClick()
        rule.waitForIdle()
        shot("12_piano")
        rule.onNodeWithContentDescription("닫기").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("오디오 추가").performClick()
        rule.onNodeWithText("지금 바로 녹음해서 추가").performClick()
        rule.waitForIdle()
        shot("13_record")
        rule.onNodeWithContentDescription("닫기").performClick()
        rule.waitForIdle()

        // Layer settings.
        rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("레이어 설정"))[0].performClick()
        shot("14_track_sheet")
        dismissSheet()

        // Export to WAV.
        rule.onNodeWithContentDescription("내보내기").performClick()
        shot("15_export_sheet")
        rule.onNodeWithText("WAV").performClick()
        rule.onAllNodesWithText("내보내기").onLast().performClick()
        until(30000) { c.exportResult != null }
        val exported = c.exportResult!!.file
        assertTrue(exported.length() > 44)
        assertEquals(44L + c.engine.graph.length * 4, exported.length())
        shot("16_export_done")
        rule.onNodeWithText("닫기").performClick()

        // Back to the home screen: the project was saved.
        rule.activity.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        until(5000) { rule.onAllNodesWithText("새 프로젝트").fetchSemanticsNodes().isNotEmpty() }
        shot("17_home_after")
        val saved = ProjectRepository(app).load(projectId)!!
        assertEquals(4, saved.clipCount)
        assertEquals(3, saved.tracks.size)
    }

    /** Screen position of a timeline frame on a given lane, derived from the editor's own layout. */
    private fun at(c: io.github.geonhee15.audedit.ui.editor.EditorController, frame: Long, lane: Int): Offset {
        val d = rule.density.density
        val x = 92 * d + c.frameToScreen(frame)
        val y = (54 + 30) * d + (lane + 0.5f) * 76 * d
        return Offset(x, y)
    }

    @Test
    fun gestures() {
        rule.onNodeWithText("여름 데모").performClick()
        until(5000) { rule.onAllNodesWithText("오디오 추가").fetchSemanticsNodes().isNotEmpty() }
        val c = editor()
        until(5000) { c.peaks.size == 2 }
        val root = rule.onAllNodes(isRoot()).onLast()
        val drum = c.project.tracks[0].clips[0]
        val piano = c.project.tracks[1].clips[0]

        // Long-press a clip, then drag it right and down onto the second layer.
        val grab = at(c, 44100, 0)
        root.performTouchInput {
            down(grab)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 150)
            moveBy(Offset(70f, 100f))
            moveBy(Offset(70f, 100f))
            up()
        }
        rule.waitForIdle()
        assertEquals(drum.id, c.selectedClipId)
        assertEquals(c.project.tracks[1].id, c.project.trackOf(drum.id)!!.id)
        assertEquals(c.pxToFrame(140f).toDouble(), c.project.findClip(drum.id)!!.start.toDouble(), 400.0)
        assertTrue(c.canUndo)
        rule.onNodeWithContentDescription("실행 취소").performClick()
        rule.waitForIdle()
        assertEquals(c.project.tracks[0].id, c.project.trackOf(drum.id)!!.id)
        assertEquals(0L, c.project.findClip(drum.id)!!.start)

        // Select the piano clip with a tap, then pull its right edge one second to the left.
        root.performTouchInput { click(at(c, piano.start + 60000, 1)) }
        rule.waitForIdle()
        assertEquals(piano.id, c.selectedClipId)
        val edge = at(c, piano.end, 1) - Offset(6f, 0f)
        root.performTouchInput {
            down(edge)
            moveBy(Offset(-c.frameToPx(22050), 0f))
            moveBy(Offset(-c.frameToPx(22050), 0f))
            up()
        }
        rule.waitForIdle()
        val trimmed = c.project.findClip(piano.id)!!
        assertEquals(piano.start, trimmed.start)
        assertEquals((piano.srcEnd - 44100).toDouble(), trimmed.srcEnd.toDouble(), 400.0)
        assertEquals(0L, trimmed.srcStart)

        // ...and its left edge half a second to the right: the start moves with it.
        val leftEdge = at(c, trimmed.start, 1) + Offset(6f, 0f)
        root.performTouchInput {
            down(leftEdge)
            moveBy(Offset(c.frameToPx(11025), 0f))
            moveBy(Offset(c.frameToPx(11025), 0f))
            up()
        }
        rule.waitForIdle()
        val trimmed2 = c.project.findClip(piano.id)!!
        assertEquals(22050.0, trimmed2.srcStart.toDouble(), 400.0)
        assertEquals((piano.start + 22050).toDouble(), trimmed2.start.toDouble(), 400.0)
        assertEquals(trimmed.end, trimmed2.end)
        shot("20_trimmed")

        // Dragging a selected clip moves it straight away; its end snaps to the other clip's end
        // even though the finger stops 8 px past it.
        root.performTouchInput {
            down(at(c, trimmed2.start + trimmed2.length / 2, 1))
            moveBy(Offset(60f, 0f))
            moveBy(Offset(c.frameToPx(drum.end - trimmed2.end) - 60f + 8f, 0f))
            up()
        }
        rule.waitForIdle()
        assertEquals(drum.end, c.project.findClip(piano.id)!!.end)
        assertEquals(c.project.tracks[1].id, c.project.trackOf(piano.id)!!.id)

        // Tapping empty space deselects and moves the playhead; the ruler scrubs it.
        root.performTouchInput { click(at(c, 2 * 44100L, 3)) }
        rule.waitForIdle()
        assertEquals(null, c.selectedClipId)
        assertEquals(88200.0, c.playhead.toDouble(), 400.0)
        root.performTouchInput { click(Offset(at(c, 3 * 44100L, 0).x, (54 + 15) * rule.density.density)) }
        rule.waitForIdle()
        assertEquals(132300.0, c.playhead.toDouble(), 400.0)

        // Pinch out to zoom in, then pan.
        val zoomBefore = c.pxPerSec
        root.performTouchInput {
            val y = height * 0.7f
            pinch(Offset(500f, y), Offset(350f, y), Offset(600f, y), Offset(900f, y))
        }
        rule.waitForIdle()
        assertTrue("zoomed in: ${c.pxPerSec} > $zoomBefore", c.pxPerSec > zoomBefore * 1.5f)
        val scrollBefore = c.scrollX
        root.performTouchInput { swipe(Offset(900f, height * 0.7f), Offset(500f, height * 0.7f), 300) }
        rule.waitForIdle()
        assertTrue(c.scrollX > scrollBefore)
        rule.onNodeWithContentDescription("화면에 맞추기").performClick()
        rule.waitForIdle()
        assertEquals(0f, c.scrollX)

        // Transport.
        // While playing, the playhead redraws every frame, so step the clock by hand.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("재생").performClick()
        until(2000) { c.isPlaying }
        frames(4)
        rule.onNodeWithContentDescription("일시정지").performClick()
        until(2000) { !c.isPlaying }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()

        // Mute / solo / new layer.
        rule.onAllNodesWithText("M")[0].performClick()
        rule.onAllNodesWithText("S")[1].performClick()
        rule.waitForIdle()
        assertTrue(c.project.tracks[0].muted)
        assertTrue(c.project.tracks[1].solo)
        assertEquals(1, c.engine.graph.tracks.size)
        rule.onNodeWithText("레이어").performClick()
        rule.waitForIdle()
        assertEquals(3, c.project.tracks.size)

        // Piano: record two notes and add the take.
        val clipsBefore = c.project.clipCount
        rule.onNodeWithText("오디오 추가").performClick()
        rule.onNodeWithText("건반을 연주해서 녹음").performClick()
        rule.waitForIdle()
        // Recording redraws every frame too.
        rule.mainClock.autoAdvance = false
        rule.onNodeWithContentDescription("녹음").performClick()
        frames(4)
        root.performTouchInput {
            down(Offset(60f, height - 40f))
            advanceEventTime(120)
            // Slide two keys to the right: a glissando.
            moveTo(Offset(60f + width / 4f, height - 40f))
            advanceEventTime(120)
            up()
        }
        Thread.sleep(150)
        frames(4)
        rule.onNodeWithContentDescription("정지").performClick()
        frames(4)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        shot("21_piano_done")
        rule.onNodeWithText("프로젝트에 추가").performClick()
        until(20000) { c.busy == null && c.project.clipCount == clipsBefore + 1 }
        val take = c.selectedClip!!
        assertTrue(take.name.startsWith("피아노"))
        assertTrue(take.srcFrames > 44100)
        until(5000) { c.peaks[c.pcmFile(take).path] != null }
        assertTrue("the take is audible", c.peaks[c.pcmFile(take).path]!!.any { (it.toInt() and 0xFF) > 20 })
        shot("22_after_piano")
    }
}
