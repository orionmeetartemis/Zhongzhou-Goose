/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import android.app.Application
import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.fcitx.fcitx5.android.R
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 35], application = Application::class, qualifiers = "en")
class BundledRimeSdkMetadataTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val unknown: String get() = context.getString(R.string.rime_engine_metadata_unknown)
    private val commit = "0123456789abcdef0123456789abcdef01234567"
    private val tree = "fedcba9876543210fedcba9876543210fedcba98"

    @Test fun releaseSdkShowsItsSourceCommit() {
        val metadata = BundledRimeSdkMetadata.parse("""{"schema_version":1,"librime_commit":"$commit"}""")
        assertEquals("内置中州韵", metadata.displayName(context))
        assertEquals("源码提交：0123456789ab", metadata.description(context))
    }

    @Test fun runtimeVersionIsShownBeforeSourceProvenance() {
        val metadata = BundledRimeSdkMetadata.parse("""{"schema_version":1,"librime_commit":"$commit"}""")
            .copy(librimeVersion = " 1.19.0 ")
        assertEquals(
            listOf(
                context.getString(R.string.rime_engine_version_value, "1.19.0"),
                "源码提交：0123456789ab",
            ),
            metadata.description(context).lines()
        )
    }

    @Test fun developmentSdkShowsItsBaseAndSourceTreeSeparately() {
        val metadata = BundledRimeSdkMetadata.parse("""{
            "schema_version":1,"librime_commit":"$commit",
            "development":true,"source_tree":"$tree"
        }""")
        assertEquals(context.getString(R.string.rime_engine_packaged_name), metadata.displayName(context))
        assertEquals(
            listOf(
                context.getString(R.string.rime_engine_sdk_base_commit, "0123456789ab"),
                context.getString(R.string.rime_engine_sdk_development_tree, "fedcba987654")
            ),
            metadata.description(context).lines()
        )
    }

    @Test fun missingOrMalformedMetadataClearlyReportsUnknown() {
        for (json in listOf("", "not JSON", "[]", "{}", """{"schema_version":2,"librime_commit":"$commit"}""")) {
            val metadata = BundledRimeSdkMetadata.parse(json)
            assertEquals(context.getString(R.string.rime_engine_packaged_name), metadata.displayName(context))
            assertEquals(context.getString(R.string.rime_engine_sdk_commit, unknown), metadata.description(context))
        }
    }

    @Test fun invalidRevisionsAndNonStringFieldsAreNotPresentedAsProvenance() {
        val metadata = BundledRimeSdkMetadata.parse("""{
            "schema_version":1,"librime_commit":"$commit-dirty",
            "development":true,"source_tree":12345
        }""")
        assertNull(metadata.commit)
        assertNull(metadata.sourceTree)
        assertEquals(
            listOf(
                context.getString(R.string.rime_engine_sdk_base_commit, unknown),
                context.getString(R.string.rime_engine_sdk_development_tree, unknown)
            ),
            metadata.description(context).lines()
        )
    }

    @Test fun uppercaseRevisionIsNormalizedAndUnknownFieldsAreIgnored() {
        val metadata = BundledRimeSdkMetadata.parse("""{"schema_version":1,"engine_family":"custom-rime","librime_commit":"${commit.uppercase()}"}""")
        assertEquals(context.getString(R.string.rime_engine_packaged_name), metadata.displayName(context))
        assertEquals(
            context.getString(R.string.rime_engine_sdk_commit, "0123456789ab"),
            metadata.description(context)
        )
    }

    @Test fun apkContainsTheSdkManifestWithItsActualCommit() {
        val text = context.assets.open("bundled/rime-sdk-manifest.json").bufferedReader().use { it.readText() }
        val json = Json.parseToJsonElement(text).jsonObject
        val sdkCommit = json.getValue("librime_commit").jsonPrimitive.content
        assertTrue(sdkCommit.matches(Regex("[0-9a-f]{40}")))
        assertEquals(sdkCommit, BundledRimeSdkMetadata.parse(text).commit)
    }
}
