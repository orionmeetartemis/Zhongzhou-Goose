/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.utils

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Atomic same-filesystem replacement on the minimum supported Android API. */
internal object AtomicFileMove {
    fun replace(source: File, destination: File) {
        try {
            Files.move(source.toPath(), destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (error: IOException) {
            throw IOException("Cannot replace '${destination.path}'; original file preserved")
                .also { it.initCause(error) }
        }
        // An unsupported atomic move is an error. Never delete the original and retry.
    }
}
