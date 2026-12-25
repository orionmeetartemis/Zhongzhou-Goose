/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.settings.im

import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.appContext
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class RimeImportArchiveTest {
    private fun accepts(vararg paths: String): Boolean {
        val archive = File.createTempFile("profile-validation-", ".zip", appContext.cacheDir)
        try {
            ZipOutputStream(archive.outputStream()).use { zip ->
                for (path in paths) {
                    zip.putNextEntry(ZipEntry(path))
                    if (!path.endsWith('/')) zip.write("fixture".toByteArray())
                    zip.closeEntry()
                }
            }
            val activity = Robolectric.buildActivity(RimeImportActivity::class.java).get()
            val validate = RimeImportActivity::class.java.getDeclaredMethod("validateRimeArchive", File::class.java)
                .apply { isAccessible = true }
            return try { validate.invoke(activity, archive); true }
            catch (e: java.lang.reflect.InvocationTargetException) {
                if (e.cause is IllegalArgumentException) false else throw e
            }
        } finally { archive.delete() }
    }

    @Test fun acceptsFlatAndWrappedConfigurationsWithNormalizedDotPaths() {
        for (config in listOf("default.yaml", "default.custom.yaml")) {
            assertTrue(accepts(config, "lua/test.lua"))
            assertTrue(accepts("wrapper/", "wrapper/$config", "wrapper/lua/test.lua"))
            assertTrue(accepts("./$config"))
            assertTrue(accepts("./wrapper/./$config"))
        }
    }

    @Test fun rejectsMixedAndMultipleRootsIncludingEmptySiblings() {
        assertFalse(accepts("wrapper/default.yaml", "extra/"))
        assertFalse(accepts("wrapper/default.yaml", "readme.txt"))
        assertFalse(accepts("one/default.yaml", "two/default.custom.yaml"))
        assertFalse(accepts("one/two/default.yaml"))
        assertFalse(accepts("wrapper/metadata.json"))
    }

    @Test fun rejectsUnsafeFilesAndDirectoryEntries() {
        for (path in listOf("../escape", "/absolute/", "dir/../../escape/", "dir\\escape")) {
            assertFalse(path, accepts("default.yaml", path))
        }
    }
}
