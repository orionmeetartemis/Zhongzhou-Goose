/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Looper
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * Robolectric tests for the restricted screenshot watcher.
 *
 * MediaStore is replaced by [JsClipboardSyncImageWatcher.RowSource] and the query dispatcher by
 * [Dispatchers.Unconfined], so no test needs a real provider; the accept policy itself is exercised
 * through the pure [JsClipboardSyncImageEvents] functions.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class JsClipboardSyncImageWatcherTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()
    private var clock = 1_700_000_000_000L
    private var queries = 0
    private val eventsSeen = mutableListOf<List<JsonObject>>()
    private val created = mutableListOf<JsClipboardSyncImageWatcher>()

    @After
    fun tearDown() {
        created.forEach { watcher -> runCatching { watcher.stop() } }
        created.clear()
    }

    @Test
    fun startWithoutImagePermissionFailsAndRegistersNothing() {
        val watcher = watcher(permitted = false) { listOf(screenshotRow()) }

        assertFalse(watcher.start { events -> eventsSeen += events })
        assertFalse(watcher.isActive())
        assertTrue(registeredObservers().isEmpty())

        // Nothing was armed, so a later MediaStore change cannot query or reach a callback.
        watcher.onMediaStoreChanged()
        idleMainThread()
        assertEquals(0, queries)
        assertTrue(eventsSeen.isEmpty())
    }

    @Test
    fun startRegistersObserverAndReportsTheNewestScreenshot() {
        val watcher = watcher { listOf(screenshotRow(id = 7, addedAtMs = clock)) }

        assertTrue(watcher.start { events -> eventsSeen += events })
        assertTrue(watcher.isActive())
        assertEquals(1, registeredObservers().size)

        idleMainThread()
        val event = eventsSeen.single().single()
        assertEquals("content://media/external/images/media/7", event["uri"]?.jsonPrimitive?.content)
        assertEquals("Screenshot_20260101-101010.png", event["displayName"]?.jsonPrimitive?.content)
        assertEquals("image/png", event["mimeType"]?.jsonPrimitive?.content)
        assertEquals(clock.toString(), event["timestamp"]?.jsonPrimitive?.content)
        assertEquals("image", event["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun stopIsIdempotentAndDropsTheQueuedBatch() {
        val watcher = watcher { listOf(screenshotRow(addedAtMs = clock)) }
        assertTrue(watcher.start { events -> eventsSeen += events })

        // start() only queues the debounced query, so this batch is still pending at stop().
        watcher.onMediaStoreChanged()
        watcher.stop()
        watcher.stop()

        assertFalse(watcher.isActive())
        assertTrue(registeredObservers().isEmpty())
        idleMainThread()
        assertTrue(eventsSeen.isEmpty())
    }

    @Test
    fun stopSilencesThePeriodicPoll() {
        val watcher = watcher { listOf(screenshotRow(addedAtMs = clock)) }
        assertTrue(watcher.start { events -> eventsSeen += events })
        idleMainThread()
        assertEquals(1, eventsSeen.size)
        val queriesAtStop = queries

        watcher.stop()
        // Idle past two poll intervals: the cancelled poll must not query again.
        shadowOf(Looper.getMainLooper())
            .idleFor(JsClipboardSyncImageWatcher.POLL_INTERVAL_MS * 3, TimeUnit.MILLISECONDS)
        assertEquals(queriesAtStop, queries)
        assertEquals(1, eventsSeen.size)
    }

    @Test
    fun restartAfterStopRearmsAndForgetsTheDedupeSet() {
        // The provider reads the moving clock, so a restart sees a freshly stamped screenshot.
        val watcher = watcher { listOf(screenshotRow(addedAtMs = clock)) }
        assertTrue(watcher.start { events -> eventsSeen += events })
        idleMainThread()
        assertEquals(1, eventsSeen.size)

        watcher.stop()
        clock += 1_000L
        assertTrue(watcher.start { events -> eventsSeen += events })
        idleMainThread()
        assertEquals(2, eventsSeen.size)
    }

    @Test
    fun timestampWindowFiltersRowsBeforeStartAndBeyondTheFutureTolerance() {
        val startedAt = clock
        val beforeStart = screenshotRow(id = 1, addedAtMs = startedAt - 1L)
        val atStart = screenshotRow(id = 2, addedAtMs = startedAt)
        val atFutureEdge = screenshotRow(
            id = 3,
            addedAtMs = clock + JsClipboardSyncImageEvents.FUTURE_TOLERANCE_MS,
        )
        val tooFarAhead = screenshotRow(
            id = 4,
            addedAtMs = clock + JsClipboardSyncImageEvents.FUTURE_TOLERANCE_MS + 1L,
        )

        assertFalse(shouldEmit(beforeStart, startedAt))
        assertTrue(shouldEmit(atStart, startedAt))
        assertTrue(shouldEmit(atFutureEdge, startedAt))
        assertFalse(shouldEmit(tooFarAhead, startedAt))

        val watcher = watcher { emptyList() }
        val events = watcher.eventsFor(listOf(beforeStart, atStart, atFutureEdge, tooFarAhead), startedAt, clock)
        assertEquals(
            listOf("2", "3"),
            events.map { event -> event["uri"]!!.jsonPrimitive.content.substringAfterLast("/") },
        )
    }

    @Test
    fun nonImageMimeAndNonScreenshotNamesAreFiltered() {
        val audio = screenshotRow(id = 1, mimeType = "audio/mpeg", addedAtMs = clock)
        val plainPhoto = screenshotRow(
            id = 2,
            addedAtMs = clock,
            displayName = "IMG_20260101_101010.jpg",
            relativePath = "Pictures/Camera/",
        )
        val byRelativePath = screenshotRow(
            id = 3,
            addedAtMs = clock,
            displayName = "IMG_20260101_101010.jpg",
            relativePath = "Pictures/Screenshots/",
        )

        assertFalse(shouldEmit(audio, clock))
        assertFalse(shouldEmit(plainPhoto, clock))
        assertTrue(shouldEmit(byRelativePath, clock))

        val watcher = watcher { emptyList() }
        val events = watcher.eventsFor(listOf(audio, plainPhoto, byRelativePath), clock, clock)
        assertEquals(1, events.size)
        assertEquals(
            "content://media/external/images/media/3",
            events.single()["uri"]?.jsonPrimitive?.content,
        )
    }

    @Test
    fun screenshotMarkersMatchCaseInsensitively() {
        listOf(
            "Screenshot_1.png",
            "SCREEN_SHOT_1.png",
            "screen-shot-1.png",
            "截屏_1.png",
            "截图_1.png",
        ).forEach { name ->
            assertTrue(name, JsClipboardSyncImageEvents.looksLikeScreenshot(name))
        }
        assertTrue(JsClipboardSyncImageEvents.looksLikeScreenshot("a.png", "DCIM/Screenshots/"))
        assertFalse(JsClipboardSyncImageEvents.looksLikeScreenshot("holiday.png", "DCIM/Camera/"))
        assertFalse(JsClipboardSyncImageEvents.looksLikeScreenshot("", ""))
    }

    @Test
    fun duplicateRowsAreReportedOnce() {
        val row = screenshotRow(addedAtMs = clock)
        val watcher = watcher { emptyList() }

        assertEquals(1, watcher.eventsFor(listOf(row), clock, clock).size)
        assertTrue(watcher.eventsFor(listOf(row), clock, clock).isEmpty())
        // A different capture time is a different event even for the same URI.
        assertEquals(1, watcher.eventsFor(listOf(row.copy(timestampMs = clock + 1L)), clock, clock).size)
    }

    @Test
    fun dedupeSetEvictsTheOldestKeyBeyondTheCap() {
        val handled = LinkedHashSet<String>()
        val total = JsClipboardSyncImageEvents.MAX_HANDLED + 44
        repeat(total) { index ->
            assertTrue(JsClipboardSyncImageEvents.remember(handled, keyOf(index)))
        }

        assertEquals(JsClipboardSyncImageEvents.MAX_HANDLED, handled.size)
        assertFalse(handled.contains(keyOf(0)))
        assertTrue(handled.contains(keyOf(total - 1)))
        // An evicted key becomes reportable again instead of being lost forever.
        assertTrue(JsClipboardSyncImageEvents.remember(handled, keyOf(0)))
    }

    @Test
    fun eventCarriesExactFieldsAndNoFilesystemPath() {
        val event = JsClipboardSyncImageEvents.toEvent(
            uri = "content://media/external/images/media/42",
            displayName = "Screenshot_42.png",
            mimeType = "image/png",
            timestampMs = clock,
            startedAtMs = clock,
            nowMs = clock,
        )
        assertNotNull(event)
        assertEquals(
            setOf("type", "uri", "displayName", "mimeType", "timestamp"),
            event!!.keys,
        )
        val encoded = event.toString()
        assertFalse(encoded.contains("/storage/"))
        assertFalse(encoded.contains("sdcard"))
        assertFalse(encoded.contains("file://"))
    }

    @Test
    fun displayNameIsReducedToItsLeaf() {
        val event = JsClipboardSyncImageEvents.toEvent(
            uri = "content://media/external/images/media/42",
            displayName = "Pictures/Screenshots/Screenshot_42.png",
            mimeType = "image/png",
            timestampMs = clock,
            startedAtMs = clock,
            nowMs = clock,
        )
        assertEquals("Screenshot_42.png", event?.get("displayName")?.jsonPrimitive?.content)
    }

    @Test
    fun imageReadPermissionFollowsTheApiLevel() {
        assertEquals(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            JsClipboardSyncImageWatcher.requiredImagePermission(32),
        )
        assertEquals(
            Manifest.permission.READ_MEDIA_IMAGES,
            JsClipboardSyncImageWatcher.requiredImagePermission(33),
        )
    }

    @Test
    fun nonContentUrisAreRejected() {
        assertNull(
            JsClipboardSyncImageEvents.toEvent(
                uri = "/storage/emulated/0/Pictures/Screenshots/a.png",
                displayName = "Screenshot_a.png",
                mimeType = "image/png",
                timestampMs = clock,
                startedAtMs = clock,
                nowMs = clock,
            ),
        )
    }

    @Test
    fun throwingCallbackDoesNotBreakTheWatcher() {
        var rows = listOf(screenshotRow(id = 1, addedAtMs = clock))
        val watcher = watcher { rows }
        var calls = 0
        assertTrue(
            watcher.start {
                calls += 1
                throw IllegalStateException("script blew up")
            },
        )

        idleMainThread()
        assertEquals(1, calls)
        assertTrue(watcher.isActive())

        // A later screenshot still reaches the callback: only the exception was contained.
        clock += 1_000L
        rows = listOf(screenshotRow(id = 2, addedAtMs = clock))
        watcher.onMediaStoreChanged()
        idleMainThread()
        assertEquals(2, calls)
        assertTrue(watcher.isActive())
    }

    private fun watcher(
        permitted: Boolean = true,
        rows: () -> List<JsClipboardSyncImageWatcher.ImageRow>,
    ): JsClipboardSyncImageWatcher {
        val watcher = JsClipboardSyncImageWatcher(context, now = { clock })
        watcher.permissionProbe = { permitted }
        watcher.rowSource = object : JsClipboardSyncImageWatcher.RowSource {
            override fun recent(startedAtMs: Long, nowMs: Long): List<JsClipboardSyncImageWatcher.ImageRow> {
                queries += 1
                return rows()
            }
        }
        // Query inline so the test never needs to await a background dispatcher.
        watcher.queryDispatcher = Dispatchers.Unconfined
        created += watcher
        return watcher
    }

    private fun shouldEmit(row: JsClipboardSyncImageWatcher.ImageRow, startedAt: Long) =
        JsClipboardSyncImageEvents.shouldEmit(
            displayName = row.displayName,
            mimeType = row.mimeType,
            addedAtMs = row.timestampMs,
            startedAtMs = startedAt,
            nowMs = clock,
            relativePath = row.relativePath,
        )

    private fun keyOf(index: Int) = "content://media/external/images/media/$index|1700000000000"

    /** Advances the debounce and drains the main-thread delivery. */
    private fun idleMainThread() {
        shadowOf(Looper.getMainLooper())
            .idleFor(JsClipboardSyncImageWatcher.DEBOUNCE_MS * 2, TimeUnit.MILLISECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun registeredObservers() = shadowOf(context.contentResolver)
        .getContentObservers(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        .orEmpty()

    private fun screenshotRow(
        id: Long = 1L,
        addedAtMs: Long = clock,
        displayName: String = "Screenshot_20260101-101010.png",
        mimeType: String = "image/png",
        relativePath: String = "Pictures/Screenshots/",
    ) = JsClipboardSyncImageWatcher.ImageRow(
        uri = "content://media/external/images/media/$id",
        displayName = displayName,
        mimeType = mimeType,
        timestampMs = addedAtMs,
        relativePath = relativePath,
    )
}
