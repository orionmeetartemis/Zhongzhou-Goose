/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.LayoutQrTransferCodec as Qr
import org.fcitx.fcitx5.android.ui.main.settings.behavior.utils.LayoutJsonUtils as Layout
import org.junit.Assert.*
import org.junit.Test

class LayoutTransferValidationTest {
    private fun doc(key: String) = """{"rime":[[$key]]}"""
    private fun validate(json: String) = LayoutTransferValidation.validate(Json.parseToJsonElement(json))

    @Test fun legacyReturnRefWithoutTypePassesStrictTransferAndTheRealParser() {
        for (key in listOf("""{"ref":"rime.KP_Enter"}""",
            """{"ref":"rime.KP_Enter","override":{"displayText":"回车","iconSlot":"keys.return"}}""",
            """{"ref":"rime.KP_Enter","composeOverride":{"ref":"rime.KP_Enter","override":{"displayText":"确认"}}}""")) {
            val json = doc(key)
            validate(json)
            assertEquals(Json.parseToJsonElement(json), Json.parseToJsonElement(Qr.normalizeLayoutJson(json)))
            val m = LayoutDataManager(ContextWrapper(null))
            assertTrue(m.loadSharedLayout(json))
            assertEquals("ReturnKey", m.entries.getValue("rime").single().single()["type"])
            assertEquals("ReturnKey", Layout.parseKeyJson(Json.parseToJsonElement(key).jsonObject)!!.type)
        }
    }

    @Test fun arbitraryMissingTypesAndInvalidPresentTypesAreStillRejected() {
        for (key in listOf("{}", """{"ref":"rime.other"}""", """{"ref":null}""",
            """{"ref":" rime.KP_Enter "}""", """{"ref":"rime.KP_Enter","type":null}""",
            """{"ref":"rime.KP_Enter","type":""}""", """{"ref":"rime.KP_Enter","type":7}""")) {
            assertThrows(key, IllegalArgumentException::class.java) { validate(doc(key)) }
        }
    }

    @Test fun legacyOverrideIsValidatedAfterTheSameMergeAsTheParser() {
        for (override in listOf("""{"displayText":{"bad":[]}}""", """{"iconSlot":42}""",
            """{"composeOverride":{"tap":{"macro":"bad"}}}""")) {
            assertThrows(IllegalArgumentException::class.java) {
                validate(doc("""{"ref":"rime.KP_Enter","override":$override}"""))
            }
        }
        // A top-level value wins over the legacy override, exactly as normalizeGestureKey does.
        validate(doc("""{"ref":"rime.KP_Enter","displayText":"ok","override":{"displayText":[]}}"""))
    }

    @Test fun legacyRefExceptionAppliesToOrdinarySplitAuxT9AndComposeKeysOnly() {
        val ref = """{"ref":"rime.KP_Enter"}"""
        val json = """{"rime":{"default":[[$ref]],"__variant__:split":[[$ref]],
            "child":{"__meta__":{"aux_bar":{"position":"left","size_percent":15,
            "keys":[$ref],"t9":{"keys":[$ref]}}},
            "default":[[{"type":"ReturnKey","composeOverride":$ref}]]}}}"""
        validate(json)
        val m = LayoutDataManager(ContextWrapper(null))
        assertTrue(m.loadSharedLayout(json))
        assertEquals("ReturnKey", m.getLayoutAuxBarKeys("rime:child").single()["type"])
        assertEquals("ReturnKey", m.getLayoutAuxBarT9Config("rime:child").keys.single()["type"])
    }

    @Test fun heightProtocolStillRejectsZeroAndOutOfRangeAndAllowsBoundaries() {
        for (height in listOf(0, 9, 91, -1)) {
            assertThrows(IllegalArgumentException::class.java) {
                validate("""{"rime":{"__meta__":{"keyboard_height_percent":$height}}}""")
            }
        }
        for (height in listOf(10, 90)) validate(
            """{"rime":{"child":{"__meta__":{"keyboard_height_percent":$height,"keyboard_height_percent_landscape":$height}}}}""")
    }
}
