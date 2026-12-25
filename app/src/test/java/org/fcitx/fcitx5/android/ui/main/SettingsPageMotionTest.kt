/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.animation.AnimatorSet
import android.animation.ValueAnimator
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.fragment.app.Fragment
import androidx.navigationevent.NavigationEvent
import androidx.preference.PreferenceManager
import androidx.transition.TransitionSet
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.data.prefs.SettingsUiMotionPreferences
import org.fcitx.fcitx5.android.data.prefs.SettingsUiMotionPreferences.Style
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class SettingsPageMotionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private fun viewport() = FrameLayout(context).apply { layout(0, 0, 1000, 1600) }

    @Test
    fun backPreviewTracksTheSameGestureThenMovesAtTheSelectedSpeed() {
        val root = viewport()
        val destination = Fragment()
        for (speed in listOf(200L, 300L, 450L)) {
            destination.applySettingsPageMotion(SettingsUiMotionPreferences.Selection(
                enter = Style.HORIZONTAL, durationMillis = speed, predictiveBack = true
            ))
            val outgoing = View(context).apply { layout(0, 0, root.width, root.height) }
            val incoming = View(context)
            val exit = destination.returnTransition as SettingsPageTransition
            val reenter = destination.reenterTransition as SettingsPageTransition
            val gesture = AnimatorSet().apply {
                playTogether(
                    exit.gestureAnimator(root, outgoing, false, NavigationEvent.EDGE_LEFT),
                    reenter.gestureAnimator(root, incoming, true, NavigationEvent.EDGE_LEFT)
                )
            }
            assertEquals(speed, gesture.totalDuration)
            val release = speed * 2 / 5
            gesture.currentPlayTime = release
            assertEquals(400f, outgoing.translationX, 1f)
            assertEquals(-150f, incoming.translationX, 1f)
            gesture.start()
            gesture.currentPlayTime = release + 60L
            val progress = 0.4f + 60f / speed
            assertEquals(root.width * progress, outgoing.translationX, 1f)
            assertEquals(-250f * (1f - progress), incoming.translationX, 1f)
            gesture.end()
            assertEquals(0f, outgoing.translationX, 0f)
            assertEquals(0f, incoming.translationX, 0f)
        }
    }

    @Test
    fun buttonBackStillUsesSharedAxisWithGesturePreviewEnabled() {
        val root = viewport()
        val page = View(context)
        for (predictive in listOf(false, true)) {
            val returning = SettingsPageTransition(Style.MD3_HORIZONTAL, forward = false, predictive = predictive)
            assertTrue(returning.isSeekingSupported)
            val animator = returning.onDisappear(root, page, null, null) as AnimatorSet
            animator.duration = 300L
            animator.start()
            animator.currentPlayTime = 100L
            assertTrue(page.translationX > 0f && page.translationX < root.width * 0.5f)
            assertTrue(page.alpha < 1f)
            assertEquals(1f, page.scaleX, 0f)
            animator.end()
        }
    }

    @Test
    fun forwardParallaxClipsTheOverlayAtTheIncomingEdgeAndCleansUpOnCancel() {
        for (style in listOf(Style.HORIZONTAL, Style.VERTICAL)) {
            for (direction in listOf(View.LAYOUT_DIRECTION_LTR, View.LAYOUT_DIRECTION_RTL)) {
                val root = viewport().apply { layoutDirection = direction }
                val oldPage = View(context).apply { layout(0, 0, root.width, root.height) }
                val newPage = View(context)
                val slide = SettingsPageTransition(style, forward = true, predictive = false)
                val exit = slide.onDisappear(root, oldPage, null, null) as ValueAnimator
                val enter = slide.onAppear(root, newPage, null, null) as ValueAnimator
                exit.start()
                enter.start()
                exit.setCurrentFraction(0.4f)
                enter.setCurrentFraction(0.4f)
                val clip = checkNotNull(oldPage.clipBounds)
                val progress = exit.animatedFraction
                if (style == Style.VERTICAL) {
                    assertEquals(-400f * progress, oldPage.translationY, 0.5f)
                    assertEquals(newPage.translationY, clip.bottom + oldPage.translationY, 1f)
                } else if (root.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                    assertEquals(250f * progress, oldPage.translationX, 0.5f)
                    assertEquals(1000f + newPage.translationX, clip.left + oldPage.translationX, 1f)
                } else {
                    assertEquals(-250f * progress, oldPage.translationX, 0.5f)
                    assertEquals(newPage.translationX, clip.right + oldPage.translationX, 1f)
                }
                assertTrue(newPage.elevation > 0f)
                exit.cancel()
                enter.cancel()
                assertNull(oldPage.clipBounds)
                assertEquals(0f, newPage.elevation, 0f)
            }
        }
    }

    @Test
    fun rapidBackStartsAtTheInterruptedReentryOffset() {
        val root = viewport()
        val page = View(context)
        val slide = SettingsPageTransition(Style.HORIZONTAL, forward = false, predictive = false)
        val reentry = slide.onAppear(root, page, null, null) as ValueAnimator
        reentry.start()
        reentry.setCurrentFraction(0.25f)
        val offset = page.translationX
        assertTrue(offset < 0f && offset > -250f)
        reentry.cancel()
        val returning = slide.onDisappear(root, page, null, null) as ValueAnimator
        returning.start()
        returning.setCurrentFraction(0f)
        assertEquals(offset, page.translationX, 0.5f)
        returning.setCurrentFraction(0.5f)
        val midOffset = page.translationX
        assertTrue(midOffset > 100f)
        returning.cancel()
        assertEquals(midOffset, page.translationX, 0.5f)
        assertEquals(0f, page.elevation, 0.01f)
    }

    @Test
    fun rapidReentrySkipsAnimationOnlyWhenThereIsNoOutgoingPage() {
        val root = viewport()
        val page = View(context)
        val reentry = SettingsPageTransition(Style.MD3_HORIZONTAL, forward = false, predictive = false)
        val alone = TransitionSet().addTransition(reentry)
        assertEquals(1, alone.transitionCount)
        assertNull(reentry.onAppear(root, page, null, null))

        val pairedReentry = SettingsPageTransition(Style.MD3_HORIZONTAL, forward = false, predictive = false)
        val transitions = TransitionSet()
            .addTransition(pairedReentry)
            .addTransition(SettingsPageTransition(Style.MD3_HORIZONTAL, forward = false, predictive = false))
        assertEquals(2, transitions.transitionCount)
        assertNotNull(pairedReentry.onAppear(root, page, null, null))
    }

    @Test
    fun freshProfilesUseSharedAxisAndExistingStylesAndSpeedTiersArePreserved() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val enter = SettingsUiMotionPreferences.KEY_ENTER
        val duration = SettingsUiMotionPreferences.KEY_DURATION
        prefs.edit().remove(enter).remove(duration).commit()
        assertEquals(Style.MD3_HORIZONTAL, SettingsUiMotionPreferences.read(context).enter)
        assertEquals(300L, SettingsUiMotionPreferences.read(context).durationMillis)
        for (invalid in listOf("follow", "invalid")) {
            prefs.edit().putString(enter, invalid).commit()
            assertEquals(Style.MD3_HORIZONTAL, SettingsUiMotionPreferences.read(context).enter)
        }
        val speeds = mapOf(180 to 200, 350 to 200, 200 to 200, 500 to 300, 300 to 300, 650 to 450, 450 to 450)
        for ((stored, expected) in speeds) {
            prefs.edit().putString(enter, "horizontal").putString(duration, stored.toString()).commit()
            val selection = SettingsUiMotionPreferences.read(context)
            assertEquals(Style.HORIZONTAL, selection.enter)
            assertEquals(expected.toLong(), selection.durationMillis)
        }
    }
}
