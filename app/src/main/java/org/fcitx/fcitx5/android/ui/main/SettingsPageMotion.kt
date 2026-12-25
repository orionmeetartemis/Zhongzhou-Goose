/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2026 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.ui.main

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventTransitionState.InProgress
import androidx.navigationevent.findViewTreeNavigationEventDispatcherOwner
import androidx.transition.Transition
import androidx.transition.TransitionSet
import androidx.transition.TransitionValues
import androidx.transition.Visibility
import com.google.android.material.transition.FadeProvider
import com.google.android.material.transition.MaterialFade
import com.google.android.material.transition.MaterialSharedAxis
import com.google.android.material.transition.ScaleProvider
import org.fcitx.fcitx5.android.data.prefs.SettingsUiMotionPreferences
import org.fcitx.fcitx5.android.data.prefs.SettingsUiMotionPreferences.Style
import kotlin.math.roundToInt

/** The page is a transition group, so the toolbar and content share one timeline. */
internal fun Fragment.applySettingsPageMotion(
    selection: SettingsUiMotionPreferences.Selection = SettingsUiMotionPreferences.read(requireContext())
) {
    fun transition(style: Style, forward: Boolean): SettingsPageTransition? {
        if (style == Style.NONE) return null
        val predictive = !forward && Build.VERSION.SDK_INT >= 34 && selection.predictiveBack
        return SettingsPageTransition(style, forward, predictive).apply {
            duration = selection.durationMillis
        }
    }
    enterTransition = transition(selection.enter, forward = true)
    exitTransition = transition(selection.enter, forward = true)
    reenterTransition = transition(selection.returnStyle, forward = false)
    returnTransition = transition(selection.returnStyle, forward = false)
}

// FragmentManager settles a seekable Transition with its own fixed spring. For a real
// back gesture let it seek, start and reverse the page Animator on the selected timeline.
// Returning a Transition as well would make FragmentManager ignore the Animator.
internal fun Fragment.settingsBackTransition(transition: Any?): Any? =
    if (backGestureEdge(transition) == null) transition else null

private fun Fragment.backGestureEdge(transition: Any?): Int? {
    if (transition !is SettingsPageTransition || !transition.predictive) return null
    val owner = parentFragment?.view?.findViewTreeNavigationEventDispatcherOwner() ?: return null
    val gesture = owner.navigationEventDispatcher.transitionState.value as? InProgress ?: return null
    return gesture.latestEvent.swipeEdge.takeUnless { it == NavigationEvent.EDGE_NONE }
}

internal fun Fragment.settingsBackAnimator(transition: Any?, enter: Boolean): Animator? {
    val motion = transition as? SettingsPageTransition ?: return null
    val edge = backGestureEdge(motion) ?: return null
    val root = parentFragment?.view as? ViewGroup ?: return null
    return motion.gestureAnimator(root, requireView(), enter, edge)
}

/** FragmentManager clamps a seek to at least 1 ms. A cancelled preview can resume its
 * page at that last seek position without delivering the child animator's end callback. */
internal fun Fragment.restoreSettingsPageOnResume(page: View) {
    val outline = page.outlineProvider
    val elevation = page.elevation
    val clipped = page.clipToOutline
    viewLifecycleOwner.lifecycle.addObserver(LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_RESUME) {
            page.translationX = 0f
            page.translationY = 0f
            page.scaleX = 1f
            page.scaleY = 1f
            page.alpha = 1f
            page.elevation = elevation
            page.clipBounds = null
            page.clipToOutline = clipped
            page.outlineProvider = outline
        }
    })
}

private val standardEasing = PathInterpolator(0.2f, 0f, 0f, 1f)
private val gestureEasing = LinearInterpolator()

internal class SettingsPageTransition(
    private val style: Style,
    private val forward: Boolean,
    val predictive: Boolean
) : Visibility() {
    override fun isSeekingSupported() = true

    override fun onAppear(
        sceneRoot: ViewGroup, view: View, startValues: TransitionValues?, endValues: TransitionValues?
    ): Animator? {
        // Rapid consecutive pops can remove the previous page before the next transition.
        // A lone reentry would fade in from the window background or expose a blank edge.
        if (!forward && rootTransition is TransitionSet && !rootTransition.hasSiblingSettingsPageMotion(this)) {
            return null
        }
        return animator(sceneRoot, view, appearing = true)
    }

    override fun onDisappear(
        sceneRoot: ViewGroup, view: View, startValues: TransitionValues?, endValues: TransitionValues?
    ) = animator(sceneRoot, view, appearing = false)

    fun gestureAnimator(root: ViewGroup, page: View, appearing: Boolean, edge: Int): Animator =
        animator(root, page, appearing, edge).setDuration(duration)

    private fun animator(root: ViewGroup, page: View, appearing: Boolean, edge: Int? = null): Animator {
        val animation = when (style) {
            Style.MD3_HORIZONTAL -> if (edge != null) {
                cardPreview(page, appearing, edge)
            } else {
                MaterialSharedAxis(MaterialSharedAxis.X, forward).pageAnimator(root, page, appearing)
            }
            Style.HORIZONTAL, Style.VERTICAL -> slide(root, page, appearing, edge)
            Style.SCALE -> MaterialSharedAxis(MaterialSharedAxis.Z, forward).apply {
                (primaryAnimatorProvider as ScaleProvider).apply {
                    incomingStartScale = 0.94f
                    outgoingEndScale = 1.04f
                }
                secondaryAnimatorProvider = FadeProvider()
            }.pageAnimator(root, page, appearing)
            Style.FADE -> MaterialFade().apply {
                primaryAnimatorProvider.incomingEndThreshold = 1f
                secondaryAnimatorProvider = null
            }.pageAnimator(root, page, appearing)
            Style.NONE, Style.FOLLOW -> error("Expected a resolved page animation")
        }
        // System back progress is already eased.
        animation.interpolator = if (edge != null) gestureEasing else standardEasing
        return animation
    }

    private fun Visibility.pageAnimator(root: ViewGroup, page: View, appearing: Boolean): Animator =
        if (appearing) checkNotNull(onAppear(root, page, null, null))
        else checkNotNull(onDisappear(root, page, null, null))

    private fun Transition.hasSiblingSettingsPageMotion(current: SettingsPageTransition): Boolean = when (this) {
        is TransitionSet -> (0 until transitionCount).any {
            getTransitionAt(it)?.hasSiblingSettingsPageMotion(current) == true
        }
        is SettingsPageTransition -> this !== current
        else -> false
    }

    private fun slide(root: ViewGroup, page: View, appearing: Boolean, edge: Int?): Animator {
        val horizontal = style == Style.HORIZONTAL
        val covered = forward != appearing
        val towardLeft = horizontal && when (edge) {
            NavigationEvent.EDGE_LEFT -> false
            NavigationEvent.EDGE_RIGHT -> true
            else -> root.layoutDirection == View.LAYOUT_DIRECTION_RTL
        }
        val property = if (horizontal) View.TRANSLATION_X else View.TRANSLATION_Y
        val extent = if (horizontal) root.width else root.height
        val signedExtent = if (towardLeft) -extent.toFloat() else extent.toFloat()
        val offset = if (covered) -signedExtent * PARALLAX else signedExtent
        // A quick second pop can turn the entering page into the exiting one mid-frame.
        val from = if (appearing) offset else property.get(page)
        val to = if (appearing) 0f else offset
        val elevation = page.elevation
        val oldClip = page.clipBounds
        // An incoming full-screen page can be waiting for layout when the gesture starts.
        val clip = Rect(0, 0, root.width, root.height)
        val statusTop = if (horizontal) 0 else ViewCompat.getRootWindowInsets(root)
            ?.getInsets(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout())?.top ?: 0
        val scrim = if (covered) ColorDrawable(Color.BLACK).apply { bounds = clip } else null
        return ValueAnimator.ofFloat(0f, 1f).apply {
            addUpdateListener {
                val progress = it.animatedFraction
                property.set(page, from + (to - from) * progress)
                if (scrim == null) return@addUpdateListener
                val coverage = if (appearing) 1f - progress else progress
                scrim.alpha = (SCRIM_ALPHA * coverage).roundToInt()
                if (!horizontal) {
                    // Keep the moving list below the transparent status bar in both directions.
                    clip.top = (statusTop - page.translationY).roundToInt().coerceAtLeast(0)
                }
                if (forward) {
                    // Visibility draws the old page in the overlay, above the entering page.
                    // Clip at their shared edge so the incoming page is visible throughout.
                    val hidden = (extent * (1f - PARALLAX) * progress).roundToInt()
                    when {
                        !horizontal -> clip.bottom = page.height - hidden
                        towardLeft -> clip.left = hidden
                        else -> clip.right = page.width - hidden
                    }
                }
                if (forward || !horizontal) page.clipBounds = clip
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: Animator) {
                    if (scrim != null) page.overlay.add(scrim)
                    else page.elevation = 8f * root.resources.displayMetrics.density
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (scrim != null) page.overlay.remove(scrim)
                    if (covered && (forward || !horizontal)) page.clipBounds = oldClip
                    page.elevation = elevation
                    // A reversed seek can end one millisecond away from the resting position.
                    if (edge != null) property.set(page, 0f)
                }
            })
        }
    }

    private fun cardPreview(page: View, appearing: Boolean, edge: Int): Animator {
        val density = page.resources.displayMetrics.density
        val available = (page.width * (1f - CARD_SCALE) / 2f - 8f * density).coerceAtLeast(0f)
        val shift = if (edge == NavigationEvent.EDGE_LEFT) available else -available
        val elevation = page.elevation
        val outline = page.outlineProvider
        val clipped = page.clipToOutline
        var radius = 0f
        val cardOutline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
        return ValueAnimator.ofFloat(0f, 1f).apply {
            addUpdateListener {
                val progress = it.animatedFraction
                if (appearing) {
                    page.scaleX = 0.96f + 0.04f * progress
                    page.alpha = 0.85f + 0.15f * progress
                } else {
                    page.scaleX = 1f - (1f - CARD_SCALE) * progress
                    page.translationX = shift * progress
                    page.alpha = ((1f - progress) / 0.35f).coerceAtMost(1f)
                    radius = 28f * density * progress
                    page.invalidateOutline()
                }
                page.scaleY = page.scaleX
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationStart(animation: Animator) {
                    if (!appearing) {
                        page.outlineProvider = cardOutline
                        page.clipToOutline = true
                        page.elevation = 12f * density
                    }
                }

                override fun onAnimationEnd(animation: Animator) {
                    page.scaleX = 1f
                    page.scaleY = 1f
                    page.alpha = 1f
                    if (!appearing) {
                        page.translationX = 0f
                        page.outlineProvider = outline
                        page.clipToOutline = clipped
                        page.elevation = elevation
                    }
                }
            })
        }
    }

    private companion object {
        const val CARD_SCALE = 0.9f
        const val PARALLAX = 0.25f
        const val SCRIM_ALPHA = 31 // 12% of 255
    }
}
