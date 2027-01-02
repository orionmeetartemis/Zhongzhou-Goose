package org.fcitx.fcitx5.android.ui.main.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVersionTest {
    @Test fun shortCommitBuildsUsePublicationTimeInsteadOfHashDigits() {
        for (current in listOf("8955280-debug", "895528003-release", "e1a24bc-debug")) {
            assertTrue(UpdateRepository.isNewerVersion("v0.1.3", current, 101L, 100L))
            assertFalse(UpdateRepository.isNewerVersion("v0.1.3", current, 100L, 100L))
            assertFalse(UpdateRepository.isNewerVersion("v0.1.3", current, 99L, 100L))
            assertFalse(UpdateRepository.isNewerVersion("v0.1.3", current))
        }
    }

    @Test fun comparesVersionAndCommitCountWithoutOrderingHashesOrDates() {
        val current = "0.1.3-1054-g2997f4790-release"
        assertTrue(UpdateRepository.isNewerVersion("nightly-0.1.3-1055-gabc1234-20261230", current, 1L, 2L))
        assertFalse(UpdateRepository.isNewerVersion("nightly-0.1.3-1054-g895528003-20270101", current, 2L, 1L))
        assertFalse(UpdateRepository.isNewerVersion("v0.1.3-1053", current, 2L, 1L))
        assertFalse(UpdateRepository.isNewerVersion(
            "nightly-20270101", current, 2L, 1L, "zhongzhoue-0.1.3-1053-gabc1234-arm64-v8a.apk"
        ))
    }
}
