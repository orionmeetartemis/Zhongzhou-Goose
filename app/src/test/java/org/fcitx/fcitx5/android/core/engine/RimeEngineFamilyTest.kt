/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.core.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RimeEngineFamilyTest {
    private val digest = "a".repeat(64)

    private fun staticInfo(soname: String? = "librime.so") = RimeEngineStaticInfo(
        sha256 = digest, size = 1, abi = "x86_64", bits = 64, soname = soname, buildId = null,
        entrySymbol = "rime_get_api", neededLibraries = emptyList(), loadAlignment = 4096,
        sourceName = "librime.so"
    )

    private fun runtime(vararg capabilities: String) =
        RimeEngineRuntimeInfo("1.18.0", 100, capabilities.toList())

    private fun candidate(
        packageName: String = "org.rime.plugin.evo",
        providerId: String = "librime-evo",
        soname: String = "librime.so",
        staticSoname: String? = soname
    ) = RimePluginEngineCandidate(
        packageName = packageName, displayName = "EVO", providerId = providerId, apiVersion = 1,
        rimeApiAbi = 1, soname = soname, declaredLibrimeVersion = "1.18.0", channel = "release",
        certificateSha256 = digest, libraryPath = "/engines/librime.so", staticInfo = staticInfo(staticSoname)
    )

    private fun authorization(
        candidate: RimePluginEngineCandidate,
        runtimeInfo: RimeEngineRuntimeInfo,
        soname: String = candidate.soname,
        staticSoname: String? = candidate.soname
    ) = PluginRimeEngineAuthorization(
        packageName = candidate.packageName, displayName = candidate.displayName,
        providerId = candidate.providerId, certificateSha256 = digest,
        payloadSha256 = candidate.staticInfo.sha256, soname = soname,
        staticInfo = staticInfo(staticSoname), runtimeInfo = runtimeInfo,
        profile = "default", authorizedAt = 1L
    )

    @Test fun importedEngineIsEvoWhenProbeAdvertisesExtensions() {
        assertTrue(RimeEngineFamily.imported(staticInfo(), runtime("raw-input", "evo-extensions")))
        assertFalse(RimeEngineFamily.imported(staticInfo(), runtime("raw-input")))
    }

    @Test fun legacyImportedSonameRemainsEvo() {
        assertTrue(RimeEngineFamily.imported(staticInfo("librime-evo.so"), runtime()))
        assertFalse(RimeEngineFamily.imported(staticInfo("librime.so"), runtime()))
    }

    @Test fun advertisedExtensionsIdentifyExternalPluginRegardlessOfPackageName() {
        val plugin = candidate(packageName = "example.evo", providerId = "custom", soname = "custom.so")
        val auth = authorization(plugin, runtime("evo-extensions"))
        assertTrue(RimeEngineFamily.plugin(plugin, auth))
    }

    @Test fun officialPluginIdentityIsEvoEvenWithoutProbeCapability() {
        val plugin = candidate()
        assertTrue(RimeEngineFamily.plugin(plugin, authorization(plugin, runtime())))
    }

    @Test fun legacyPluginIdentityRemainsEvo() {
        val plugin = candidate(
            packageName = "org.rime.plugin.sandyyur.librime_evo",
            providerId = "sandyyur-librime-evo",
            soname = "librime-evo.so"
        )
        assertTrue(RimeEngineFamily.plugin(plugin, authorization(plugin, runtime())))
    }

    @Test fun lookalikePluginWithoutExtensionsOrExactIdentityIsNotEvo() {
        val plugin = candidate()
        assertFalse(RimeEngineFamily.plugin(plugin.copy(providerId = "librime-zhongzhou"), authorization(plugin, runtime())))
        assertFalse(RimeEngineFamily.plugin(plugin.copy(packageName = "example.evo"), authorization(plugin, runtime())))
        assertFalse(RimeEngineFamily.plugin(plugin.copy(soname = "librime-test.so"), authorization(plugin, runtime())))
        assertFalse(RimeEngineFamily.plugin(plugin.copy(staticInfo = staticInfo("librime-test.so")), authorization(plugin, runtime())))
        assertFalse(RimeEngineFamily.plugin(plugin, authorization(plugin, runtime(), soname = "librime-test.so")))
        assertFalse(RimeEngineFamily.plugin(plugin, authorization(plugin, runtime(), staticSoname = "librime-test.so")))
        assertFalse(RimeEngineFamily.plugin(plugin, authorization(plugin, runtime()).copy(packageName = "example.evo")))
        assertFalse(RimeEngineFamily.plugin(plugin, authorization(plugin, runtime()).copy(providerId = "librime-zhongzhou")))
    }
}
