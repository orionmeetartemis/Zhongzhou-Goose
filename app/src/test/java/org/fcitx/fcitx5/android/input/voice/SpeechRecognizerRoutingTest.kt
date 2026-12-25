/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.voice

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class SpeechRecognizerRoutingTest {

    @Test
    fun `speech ids are distinguished from provider and voice IME ids`() {
        assertTrue(SpeechRecognizerVoiceController.isSpeechId(SpeechRecognizerVoiceController.SYSTEM_DEFAULT_ID))
        assertTrue(
            SpeechRecognizerVoiceController.isSpeechId(
                SpeechRecognizerVoiceController.ID_PREFIX + "com.example/.Recognizer"
            )
        )
        // existing ids must keep their original routing
        assertFalse(SpeechRecognizerVoiceController.isSpeechId(""))
        assertFalse(SpeechRecognizerVoiceController.isSpeechId("voice_input:com.example/.Provider"))
        assertFalse(SpeechRecognizerVoiceController.isSpeechId("com.example/.VoiceIme"))
        assertFalse(SpeechRecognizerVoiceController.isSpeechId("js:builtin/qwen-asr"))
    }

    @Test
    fun `system default speech id resolves to the default recognition service`() {
        assertNull(SpeechRecognizerVoiceController.componentFor(SpeechRecognizerVoiceController.SYSTEM_DEFAULT_ID))
        assertNull(SpeechRecognizerVoiceController.componentFor(""))
        assertNull(SpeechRecognizerVoiceController.componentFor("not-a-speech-id"))
    }

    @Test
    fun `flattened component speech id round-trips`() {
        val flattened = "com.example.recognizer/com.example.recognizer.Service"
        val component = SpeechRecognizerVoiceController.componentFor(
            SpeechRecognizerVoiceController.ID_PREFIX + flattened
        )
        assertEquals("com.example.recognizer", component?.packageName)
        assertEquals("com.example.recognizer.Service", component?.className)
        assertEquals(flattened, component?.flattenToString())
    }
}
