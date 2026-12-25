/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.net.Uri
import android.os.Looper
import android.view.View
import androidx.lifecycle.lifecycleScope
import com.canhub.cropper.CropImageView
import kotlinx.coroutines.Job
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.fcitx.fcitx5.android.utils.parcelable
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import org.robolectric.util.ReflectionHelpers
import java.io.File
import java.io.FilterInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
@Config(sdk = [30, 35], qualifiers = "zh-rCN-w360dp-h800dp-mdpi",
    application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class CropImageActivityTest {
    private lateinit var controller: ActivityController<CropImageActivity>
    private lateinit var activity: CropImageActivity
    private var originalCacheFiles = emptySet<File>()
    private var originalMaxTextureSize: Int? = null
    private val bitmapUtilsClass get() = Class.forName("com.canhub.cropper.BitmapUtils")

    @Before fun prepareTextureLimit() {
        // Robolectric Native Graphics has no legacy EGLContext for the cropper GPU probe.
        // Use the real native Canvas capability for this 80x80 software bitmap fixture;
        // file loading, bitmap decoding, cropping and PNG encoding still run unchanged.
        val canvas = Canvas()
        val limit = minOf(canvas.maximumBitmapWidth, canvas.maximumBitmapHeight)
        assertTrue("Native Canvas must support the source fixture", limit >= 80)
        originalMaxTextureSize = ReflectionHelpers.getStaticField(bitmapUtilsClass, "mMaxTextureSize")
        ReflectionHelpers.setStaticField(bitmapUtilsClass, "mMaxTextureSize", limit)
    }

    @After fun close() {
        try {
            if (::controller.isInitialized) {
                controller.pause().stop().destroy()
                shadowOf(Looper.getMainLooper()).idle()
                // Delete only files owned by this Activity test, after checking the result.
                activity.cacheDir.listFiles().orEmpty().filter { it !in originalCacheFiles }.forEach { it.delete() }
            }
        } finally {
            originalMaxTextureSize?.let { ReflectionHelpers.setStaticField(bitmapUtilsClass, "mMaxTextureSize", it) }
        }
    }

    private fun start(): CropImageView {
        val intent = CropImageActivity.CropContract().createIntent(
            org.robolectric.RuntimeEnvironment.getApplication(), CropImageActivity.CropOption.New(32, 32))
        controller = Robolectric.buildActivity(CropImageActivity::class.java, intent).setup().visible()
        activity = controller.get()
        originalCacheFiles = activity.cacheDir.listFiles().orEmpty().toSet()
        layout()
        return ReflectionHelpers.getField(activity, "cropView")
    }

    private fun layout() {
        val root = activity.findViewById<View>(android.R.id.content)
        shadowOf(Looper.getMainLooper()).idle()
        root.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 360, 800)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Pump UI continuations while awaiting a real callback/job, never a fixed sleep. */
    private fun awaitCompletion(done: CountDownLatch) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (done.count != 0L) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done.await(1, TimeUnit.MILLISECONDS)) break
            assertTrue("Crop operation did not complete", System.nanoTime() < deadline)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun crop() {
        val scopeJob = requireNotNull(activity.lifecycleScope.coroutineContext[Job])
        val previousJobs = scopeJob.children.toSet()
        ReflectionHelpers.callInstanceMethod<Unit>(activity, "onCropImage")
        val done = CountDownLatch(1)
        val cropJob = scopeJob.children.singleOrNull { it !in previousJobs }
        if (cropJob == null) {
            // A synchronous failure is permitted, but it must still finish the Activity.
            assertTrue("Crop must launch work or finish", activity.isFinishing)
        } else {
            cropJob.invokeOnCompletion { done.countDown() }
            awaitCompletion(done)
            assertFalse("Crop job was cancelled instead of delivering its result", cropJob.isCancelled)
        }
        assertTrue("Crop must finish the Activity", activity.isFinishing)
    }

    private fun outputFiles(): Set<File> = activity.cacheDir.listFiles().orEmpty().filter {
        it.name.startsWith("cropped") || it.name.startsWith("source")
    }.toSet()

    private fun createSource(): File {
        val bitmap = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until 80) for (x in 0 until 80) {
                bitmap.setPixel(x, y, when {
                    y < 40 && x < 40 -> Color.RED
                    y < 40 -> Color.GREEN
                    x < 40 -> Color.BLUE
                    else -> Color.YELLOW
                })
            }
            return File.createTempFile("input", ".png", activity.cacheDir).also { file ->
                file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            }
        } finally { bitmap.recycle() }
    }

    @Test fun cropReturnsPngSourceAndGeometry() {
        val view = start()
        val source = createSource()
        val sourceUri = Uri.fromFile(source)
        val loaded = CountDownLatch(1)
        var loadError: Exception? = null
        view.setOnSetImageUriCompleteListener { _, _, error ->
            loadError = error
            loaded.countDown()
        }
        val picker = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_PICK, picker.action)
        shadowOf(activity).receiveResult(picker, Activity.RESULT_OK, Intent().setData(sourceUri))
        awaitCompletion(loaded)
        assertNull("Real PNG must load in the crop view", loadError)
        layout()
        view.rotatedDegrees = 90
        view.cropRect = Rect(8, 8, 72, 72)
        layout()
        val expectedRect = Rect(requireNotNull(view.cropRect))
        assertTrue("Fixture must have a nonempty crop", expectedRect.width() > 0 && expectedRect.height() > 0)
        assertNotEquals("Fixture must crop the source", Rect(0, 0, 80, 80), expectedRect)
        assertEquals(90, view.rotatedDegrees)
        val previousOutputs = outputFiles()

        crop()

        assertEquals(Activity.RESULT_OK, shadowOf(activity).resultCode)
        val result = requireNotNull(shadowOf(activity).resultIntent
            .parcelable<CropImageActivity.CropResult.Success>(CropImageActivity.CROP_RESULT))
        assertEquals(expectedRect, result.rect)
        assertEquals(90, result.rotation)
        assertEquals(sourceUri, result.srcUri)
        assertTrue(result.file.isFile)
        assertEquals(activity.cacheDir.canonicalFile, result.file.parentFile!!.canonicalFile)
        val encoded = result.file.readBytes()
        assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a),
            encoded.take(8).toByteArray())
        val decoded = requireNotNull(BitmapFactory.decodeFile(result.file.path))
        try {
            assertEquals(32, decoded.width)
            assertEquals(32, decoded.height)
            assertEquals(setOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW), setOf(
                decoded.getPixel(0, 0), decoded.getPixel(31, 0),
                decoded.getPixel(0, 31), decoded.getPixel(31, 31)))
        } finally { decoded.recycle() }
        val cachedSource = requireNotNull(result.srcFile)
        assertTrue(cachedSource.isFile)
        assertNotEquals(source.canonicalFile, cachedSource.canonicalFile)
        assertEquals(activity.cacheDir.canonicalFile, cachedSource.parentFile!!.canonicalFile)
        assertArrayEquals(source.readBytes(), cachedSource.readBytes())
        assertEquals(setOf(result.file, cachedSource), outputFiles() - previousOutputs)
    }

    @Test fun finishDuringCopyCancelsAndCleans() {
        val view = start()
        val source = createSource()
        val sourceUri = Uri.fromFile(source)
        val loaded = CountDownLatch(1)
        var loadError: Exception? = null
        view.setOnSetImageUriCompleteListener { _, _, error ->
            loadError = error
            loaded.countDown()
        }
        val picker = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_PICK, picker.action)
        shadowOf(activity).receiveResult(picker, Activity.RESULT_OK, Intent().setData(sourceUri))
        awaitCompletion(loaded)
        assertNull("Real PNG must load before blocking its source copy", loadError)
        layout()
        val previousOutputs = outputFiles()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val bytesRead = AtomicLong()
        val readThread = AtomicReference<Thread>()
        // Gate only source-copy scheduling, after the real picker/image loader has completed.
        // Every byte still comes from the actual PNG FileInputStream.
        val input = object : FilterInputStream(source.inputStream()) {
            private fun awaitRelease() {
                readThread.set(Thread.currentThread())
                entered.countDown()
                check(Thread.currentThread() != Looper.getMainLooper().thread) {
                    "Source copy must not read on the main thread"
                }
                check(release.await(10, TimeUnit.SECONDS)) { "Source copy was not released" }
            }

            override fun read(): Int {
                awaitRelease()
                return super.read().also { if (it >= 0) bytesRead.incrementAndGet() }
            }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                awaitRelease()
                return super.read(buffer, offset, length).also {
                    if (it > 0) bytesRead.addAndGet(it.toLong())
                }
            }
        }
        input.use {
            shadowOf(activity.contentResolver).registerInputStream(sourceUri, input)
            val scopeJob = requireNotNull(activity.lifecycleScope.coroutineContext[Job])
            val previousJobs = scopeJob.children.toSet()
            val done = CountDownLatch(1)
            var cropJob: Job? = null
            try {
                ReflectionHelpers.callInstanceMethod<Unit>(activity, "onCropImage")
                cropJob = requireNotNull(scopeJob.children.singleOrNull { it !in previousJobs })
                cropJob.invokeOnCompletion { done.countDown() }
                awaitCompletion(entered)
                assertNotSame(Looper.getMainLooper().thread, readThread.get())
                assertEquals(0L, bytesRead.get())
                val pendingOutputs = outputFiles() - previousOutputs
                assertEquals("Both outputs must exist while the source read is blocked", 2, pendingOutputs.size)
                assertTrue(pendingOutputs.any { it.name.startsWith("cropped") && it.length() > 0L })
                assertTrue(pendingOutputs.any { it.name.startsWith("source") })
                assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
                assertNull(shadowOf(activity).resultIntent)

                activity.finish()
                assertTrue(activity.isFinishing)
                assertFalse("Exercise finish before lifecycle destruction", activity.isDestroyed)
                release.countDown()
                awaitCompletion(done)

                assertEquals("The real source copy must finish", source.length(), bytesRead.get())
                assertFalse("The finishing Activity has not been destroyed", activity.isDestroyed)
                assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
                assertNull(shadowOf(activity).resultIntent)
                assertEquals(previousOutputs, outputFiles())
            } finally {
                release.countDown()
                if (cropJob != null) awaitCompletion(done)
            }
        }
    }

    @Test fun emptyCropCancelsWithoutTemporaryFiles() {
        val view = start()
        assertNull(view.getCroppedImage(32, 32, CropImageView.RequestSizeOptions.RESIZE_INSIDE))
        val previousOutputs = outputFiles()

        crop()

        assertEquals(Activity.RESULT_CANCELED, shadowOf(activity).resultCode)
        assertNull(shadowOf(activity).resultIntent)
        assertEquals(previousOutputs, outputFiles())
    }
}
