/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.voice.js

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class JsVoiceBudgetTest {
    @Test fun audioQueueBoundsDurationAndStopsAcceptingAudioAfterEndStream() = runBlocking {
        val queue = JsVoiceCommandQueue(16000)
        repeat(30) { assertTrue(queue.offer(JsVoiceCommand.Audio(ByteArray(3200)))) }
        assertFalse(queue.offer(JsVoiceCommand.Audio(ByteArray(3200))))
        queue.receive()
        assertTrue(queue.offer(JsVoiceCommand.Audio(ByteArray(3200))))
        assertTrue(queue.offer(JsVoiceCommand.Stop))
        assertTrue(queue.offer(JsVoiceCommand.Audio(ByteArray(3200))))
        repeat(30) { assertTrue(queue.receive() is JsVoiceCommand.Audio) }
        assertSame(JsVoiceCommand.Stop, queue.receive())
        queue.close()
        assertFalse(queue.offer(JsVoiceCommand.Stop))
    }

    @Test fun messagesAreBoundedByRetainedBytes() {
        val queue = JsVoiceCommandQueue(16000)
        assertFalse(queue.offer(JsVoiceCommand.Message("1", "x".repeat(3 * 1024 * 1024))))
        queue.close()
    }

    @Test fun quickJsResourceAndInitializationBudgetsMatchFoxyAppLimits() {
        assertEquals(16L * 1024 * 1024, JsVoiceRuntime.MEMORY_BYTES)
        assertEquals(1_500L, JsVoiceRuntime.INITIALIZATION_MS)
        assertEquals(1_500L, JsVoiceRuntime.APP_CONTINUOUS_JS_MS)
        assertEquals(180_000L, JsVoiceRuntime.APP_CALLBACK_MS)

        val js = JsVoiceRuntime.create()
        try {
            assertEquals(JsVoiceRuntime.MEMORY_BYTES, js.memoryLimit)
            assertEquals(JsVoiceRuntime.INITIALIZATION_MS, js.evaluationTimeoutMillis)
            JsVoiceRuntime.prepareAppCallbacks(js)
            assertEquals(JsVoiceRuntime.APP_CALLBACK_MS, js.evaluationTimeoutMillis)
        } finally {
            js.close()
        }
    }

    @Test fun compressedResponseCannotExpandBeyondResponseBudget() {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(ByteArray(JsVoiceRuntime.RESPONSE_BYTES + 1)) }
        assertTrue(runCatching { JsVoiceHelpers.gunzip(output.toByteArray()) }.isFailure)
    }
}
