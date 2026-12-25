/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.keyboard.AuxBarConfig
import org.fcitx.fcitx5.android.input.keyboard.AuxBarPosition
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// 经 loadFromFile 读回需要真实的 Context，所以与 LayoutAuxBarSharingTest 分开。
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class LayoutAuxBarOptionsRoundTripTest {
    private fun manager() = LayoutDataManager(appContext)

    private fun rows() = mutableListOf(mutableListOf(mutableMapOf<String, Any?>(
        "type" to "AlphabetKey", "main" to "Q"
    )))

    @Test
    fun tabCountAndPinOptionsRoundTripAndStayOutOfLegacyJson() {
        val manager = manager()
        manager.entries["rime"] = rows()
        manager.entries["rime:a"] = rows()
        manager.entries["rime:b"] = rows()
        manager.setLayoutAuxBarConfig("rime:a", AuxBarConfig(AuxBarPosition.Left, 15f))
        manager.setLayoutAuxBarConfig("rime:b", AuxBarConfig(AuxBarPosition.Left, 15f, 5f, true))

        val text = manager.exportCurrentJsonCompact()
        val json = Json.parseToJsonElement(text) as JsonObject
        fun aux(name: String) = (((json["rime"] as JsonObject)[name] as JsonObject)["__meta__"] as JsonObject)["aux_bar"] as JsonObject
        // 默认值不写入，旧布局导出结果保持不变。
        assertFalse(aux("a").containsKey("tab_visible_count"))
        assertFalse(aux("a").containsKey("pin_last_key"))
        assertEquals(5f, (aux("b")["tab_visible_count"] as JsonPrimitive).content.toFloat())
        assertEquals("true", (aux("b")["pin_last_key"] as JsonPrimitive).content)

        val file = java.io.File.createTempFile("aux-bar", ".json").apply {
            deleteOnExit()
            writeText(text)
        }
        val reader = manager()
        reader.loadFromFile(file)
        val parsed = reader.layoutAuxBarConfigs
        assertEquals(AuxBarConfig(AuxBarPosition.Left, 15f), parsed["rime:a"])
        assertEquals(AuxBarConfig(AuxBarPosition.Left, 15f, 5f, true), parsed["rime:b"])
    }
}
