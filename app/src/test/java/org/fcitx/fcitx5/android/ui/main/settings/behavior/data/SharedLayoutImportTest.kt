/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.behavior.data

import android.content.ContextWrapper
import org.fcitx.fcitx5.android.input.keyboard.*
import org.fcitx.fcitx5.android.ui.main.settings.behavior.share.LayoutQrTransferCodec
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, application = android.app.Application::class, sdk = [30])
class SharedLayoutImportTest {
    @get:org.junit.Rule val temporaryFolder = org.junit.rules.TemporaryFolder()

    private fun manager() = LayoutDataManager(ContextWrapper(null))

    @Test fun qrRoundTripKeepsAuxiliarySettingsWhenResaved() {
        val owner = "rime:schema"
        val source = manager()
        source.entries[owner] = mutableListOf(mutableListOf(
            mutableMapOf<String, Any?>("type" to "AlphabetKey", "main" to "Q", "alt" to "1")
        ))
        val config = AuxBarConfig(
            AuxBarPosition.Right, 18f, 4.5f, true, CandidateFilterMode.STROKE,
            AuxBarT9Config(
                symbols = listOf("+", "-", "()", "……", "+"), backgroundColor = 0,
                textColor = -1, shadowColor = 0x44000000,
                keys = listOf(mapOf("type" to "ReturnKey"))
            )
        )
        val keys = listOf(mapOf("type" to "BackSpaceKey"))
        source.setLayoutAuxBarConfig(owner, config)
        source.setLayoutAuxBarKeys(owner, keys)
        source.setLayoutHeightPercentOverride(owner, 35)
        source.setLayoutHeightPercentOverrideLandscape(owner, 50)
        val bundle = LayoutQrTransferCodec.encodeJsonToChunks(
            source.exportCurrentJsonCompact(), LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT
        )
        val decoded = LayoutQrTransferCodec.decodeChunksToJson(bundle.chunks.map { it.encode() })
        val received = manager()
        assertTrue(received.loadSharedLayout(decoded))
        val file = temporaryFolder.root.resolve("layout.json")
        assertTrue(received.saveToFile(file))
        val saved = manager()
        assertTrue(saved.loadSharedLayout(file.readText()))
        assertEquals("Q", saved.entries.getValue(owner).single().single()["main"])
        assertEquals(config, saved.getLayoutAuxBarConfig(owner))
        assertEquals(keys, saved.getLayoutAuxBarKeys(owner))
        assertEquals(35, saved.layoutHeightPercentOverrides[owner])
        assertEquals(50, saved.layoutHeightPercentOverridesLandscape[owner])
    }

    @Test fun qrKeepsDisabledAndInheritingChildrenDistinct() {
        val rows = """[[{"type":"AlphabetKey","main":"Q","alt":"1"}]]"""
        val json = """{"rime":{
            "__meta__":{"aux_bar":{"position":"left","size_percent":15,"pin_last_key":true,
                "keys":[{"type":"BackSpaceKey"}]}},
            "default":$rows,"inherit":$rows,
            "off":{"__meta__":{"aux_bar":null},"default":$rows},
            "offWithoutRows":{"__meta__":{"aux_bar":null}}
        }}"""
        val bundle = LayoutQrTransferCodec.encodeJsonToChunks(json, LayoutQrTransferCodec.TRANSFER_TYPE_LAYOUT)
        val received = manager()
        assertTrue(received.loadSharedLayout(LayoutQrTransferCodec.decodeChunksToJson(bundle.chunks.map { it.encode() })))
        val file = temporaryFolder.root.resolve("disabled.json")
        assertTrue(received.saveToFile(file))
        val saved = manager()
        assertTrue(saved.loadSharedLayout(file.readText()))
        for (layout in listOf(received, saved)) {
            assertTrue(layout.getLayoutAuxBarConfig("rime")!!.pinLastKey)
            assertEquals(1, layout.getLayoutAuxBarKeys("rime").size)
            assertFalse("rime:inherit" in layout.layoutAuxBarConfigs)
            for (owner in listOf("rime:off", "rime:offWithoutRows")) {
                assertTrue(owner in layout.layoutAuxBarConfigs)
                assertNull(layout.layoutAuxBarConfigs[owner])
            }
        }
    }

    @Test fun metadataOnlyOwnerSurvivesButEmptyPayloadIsRejected() {
        val source = manager()
        source.setLayoutCandidateFilterMode("default", CandidateFilterMode.STROKE)
        val received = manager()
        assertTrue(received.loadSharedLayout(source.exportCurrentJsonCompact()))
        assertTrue(received.entries.isEmpty())
        assertEquals(CandidateFilterMode.STROKE, received.getLayoutCandidateFilterMode("default"))
        assertFalse(received.loadSharedLayout("{}"))
        assertFalse(received.loadSharedLayout("{"))
    }
}
