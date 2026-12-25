/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main

import android.app.Activity
import android.content.Intent
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inspector.WindowInspector
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import androidx.activity.BackEventCompat
import androidx.appcompat.widget.Toolbar
import androidx.navigation.fragment.NavHostFragment
import androidx.preference.ListPreference
import androidx.preference.PreferenceManager
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.recyclerview.widget.RecyclerView
import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.SettingsUiMotionPreferences
import org.fcitx.fcitx5.android.data.prefs.SettingsUiMotionPreferences.Style
import org.fcitx.fcitx5.android.data.theme.ThemeManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.ui.main.settings.SettingsRoute
import org.fcitx.fcitx5.android.ui.main.settings.group.SettingsGroupFragment
import org.fcitx.fcitx5.android.ui.main.settings.group.SettingsGroupSpecs
import org.fcitx.fcitx5.android.ui.main.settings.theme.CustomThemeActivity
import org.fcitx.fcitx5.android.ui.main.settings.theme.SettingsUiAppearanceFragment
import org.fcitx.fcitx5.android.ui.main.settings.theme.SettingsUiMotionFragment
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeFamilyAdapter
import org.fcitx.fcitx5.android.ui.main.settings.theme.ThemeFragment
import org.fcitx.fcitx5.android.utils.navigateWithAnim
import org.junit.Assert.*
import org.junit.Test

/** Real system edge gestures, with animations enabled, on a disposable emulator. */
@SdkSuppress(minSdkVersion = 34)
class SettingsNavigationGesturesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(
        instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    private fun capture(name: String) = shell("screencap -p /data/local/tmp/settings-$name.png")

    private fun awaitCondition(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            onMain { ready = condition() }
            if (ready) { instrumentation.waitForIdleSync(); return }
            SystemClock.sleep(30)
        }
        capture("failure")
        fail(description)
    }

    private fun host(activity: MainActivity) =
        activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment

    private fun awaitPage(activity: MainActivity, expected: Class<*>) {
        var lastState = ""
        try {
            awaitCondition("Page did not settle: ${expected.simpleName}") {
                val page = host(activity).childFragmentManager.primaryNavigationFragment
                val view = page?.view ?: return@awaitCondition false
                lastState = "page=${page.javaClass.simpleName} resumed=${page.isResumed} " +
                    "translation=(${view.translationX},${view.translationY}) scale=${view.scaleX} alpha=${view.alpha}"
                activity.hasWindowFocus() && expected.isInstance(page) && page.isResumed &&
                    view.width > 0 && kotlin.math.abs(view.translationX) < 1f &&
                    kotlin.math.abs(view.translationY) < 1f && kotlin.math.abs(view.scaleX - 1f) < 0.01f &&
                    kotlin.math.abs(view.scaleY - 1f) < 0.01f && view.alpha > 0.99f &&
                    !view.clipToOutline && view.clipBounds == null && view.elevation == 0f
            }
        } catch (e: AssertionError) {
            throw AssertionError("${e.message} [$lastState]", e)
        }
    }

    private fun awaitWindow(activity: Activity) = awaitCondition("Activity must regain focus without the IME") {
        activity.hasWindowFocus() && !activity.isFinishing && activity.window.decorView.width > 0 &&
            activity.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) != true
    }

    private fun launchMain(route: SettingsRoute? = null): MainActivity =
        instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_RUN)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .apply { route?.let { putExtra(MainActivity.EXTRA_SETTINGS_ROUTE, it) } }) as MainActivity

    private fun navigate(activity: MainActivity, route: SettingsRoute) =
        onMain { host(activity).navController.navigateWithAnim(route) }

    private fun finish(activity: Activity) {
        onMain { if (!activity.isFinishing) activity.finish() }
        instrumentation.waitForIdleSync()
    }

    private fun gestures(block: (SettingsUiMotionPreferences.Selection) -> Unit) {
        val old = SettingsUiMotionPreferences.read(context)
        shell("pm grant ${context.packageName} android.permission.POST_NOTIFICATIONS")
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        val notifications = preferences.all["need_notifications"] as? Boolean
        val predictiveWasSet = preferences.contains(SettingsUiMotionPreferences.KEY_PREDICTIVE)
        val savedMotion = listOf(
            SettingsUiMotionPreferences.KEY_ENTER,
            SettingsUiMotionPreferences.KEY_RETURN,
            SettingsUiMotionPreferences.KEY_DURATION
        ).associateWith { preferences.getString(it, null) }
        preferences.edit().putBoolean("need_notifications", false).commit()
        SettingsUiMotionPreferences.save(context, old.copy(
            enter = Style.HORIZONTAL,
            returning = Style.FOLLOW, predictiveBack = true))
        try {
            block(old)
        } finally {
            // Keep unset choices and the original speed encoding intact on upgrades.
            val editor = preferences.edit()
            savedMotion.forEach { (key, value) -> editor.putString(key, value) }
            if (predictiveWasSet) editor.putBoolean(SettingsUiMotionPreferences.KEY_PREDICTIVE, old.predictiveBack)
            else editor.remove(SettingsUiMotionPreferences.KEY_PREDICTIVE)
            if (notifications == null) editor.remove("need_notifications")
            else editor.putBoolean("need_notifications", notifications)
            check(editor.commit())
        }
    }

    private fun injectPointer(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try { assertTrue("Touch event must be injected", instrumentation.uiAutomation.injectInputEvent(event, true)) }
        finally { event.recycle() }
    }

    private fun swipeBack(
        activity: Activity, cancel: Boolean, right: Boolean, name: String,
        preview: (() -> Boolean)? = null
    ) {
        val width = activity.resources.displayMetrics.widthPixels.toFloat()
        val y = activity.resources.displayMetrics.heightPixels * 0.6f
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, progress: Float) {
            val x = if (right) width - 2f - progress * width else 2f + progress * width
            injectPointer(down, action, x, y)
        }
        var released = false
        try {
            send(MotionEvent.ACTION_DOWN, 0f)
            for (step in 1..12) { send(MotionEvent.ACTION_MOVE, step * 0.025f); SystemClock.sleep(20) }
            if (preview != null) awaitCondition("Missing preview for $name", preview)
            capture("$name-progress")
            if (cancel) {
                for (step in 11 downTo 0) { send(MotionEvent.ACTION_MOVE, step * 0.025f); SystemClock.sleep(20) }
                send(MotionEvent.ACTION_UP, 0f)
            } else {
                for (step in 13..24) { send(MotionEvent.ACTION_MOVE, step * 0.025f); SystemClock.sleep(20) }
                send(MotionEvent.ACTION_UP, 0.6f)
            }
            released = true
        } finally {
            if (!released) send(MotionEvent.ACTION_CANCEL, 0f)
        }
        if (cancel) {
            // Android 14 finishes its cancellation spring after app focus returns. Starting
            // another injected gesture immediately can make that callback reset the new
            // ProgressAnimator and the framework then drops its onBackInvoked callback.
            SystemClock.sleep(700)
            instrumentation.waitForIdleSync()
        }
    }

    @Test fun cancellingThenCompletingBothEdgeGesturesKeepsNavigationConsistent() = gestures { old ->
        for (style in listOf(Style.MD3_HORIZONTAL, Style.HORIZONTAL, Style.VERTICAL, Style.SCALE, Style.FADE)) {
            SettingsUiMotionPreferences.save(context, old.copy(
                enter = style, returning = Style.FOLLOW, predictiveBack = true
            ))
            val activity = launchMain(SettingsRoute.SettingsGroup(SettingsGroupSpecs.ID_APPEARANCE))
            try {
                awaitPage(activity, SettingsGroupFragment::class.java)
                navigate(activity, SettingsRoute.SettingsUiAppearance)
                awaitPage(activity, SettingsUiAppearanceFragment::class.java)
                lateinit var page: View
                onMain { page = host(activity).childFragmentManager.primaryNavigationFragment!!.requireView() }
                fun preview(sign: Int) = when (style) {
                    Style.MD3_HORIZONTAL -> page.clipToOutline && page.scaleX < 1f &&
                        page.translationX * sign > 0f && page.translationX * sign < (1f - page.scaleX) * page.width / 2
                    Style.HORIZONTAL -> page.translationX * sign > 0f && page.scaleX == 1f
                    Style.VERTICAL -> page.translationY > 0f && page.translationX == 0f
                    else -> page.alpha < 1f
                }
                swipeBack(activity, cancel = true, right = false, name = style.value + "-cancel") { preview(1) }
                awaitPage(activity, SettingsUiAppearanceFragment::class.java)
                capture("${style.value}-cancelled")
                swipeBack(activity, cancel = false, right = true, name = style.value + "-commit") { preview(-1) }
                awaitPage(activity, SettingsGroupFragment::class.java)
                navigate(activity, SettingsRoute.Theme)
                awaitPage(activity, ThemeFragment::class.java)
                capture("theme-${style.value}")
            } finally { finish(activity) }
        }
    }

    @Test fun predictiveBackSeeksBothPagesOnTheSelectedTimeline() = gestures { old ->
        for (duration in listOf(SettingsUiMotionPreferences.DURATION_FAST, SettingsUiMotionPreferences.DURATION_SLOW)) {
            SettingsUiMotionPreferences.save(context, old.copy(
                enter = Style.HORIZONTAL, returning = Style.FOLLOW, durationMillis = duration, predictiveBack = true
            ))
            val activity = launchMain(SettingsRoute.SettingsUiAppearance)
            try {
                awaitPage(activity, SettingsUiAppearanceFragment::class.java)
                lateinit var outgoing: SettingsUiAppearanceFragment
                onMain {
                    outgoing = host(activity).childFragmentManager.primaryNavigationFragment as SettingsUiAppearanceFragment
                    activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 0f, 0f, BackEventCompat.EDGE_LEFT))
                }
                awaitCondition("Home must be laid out for the preview") {
                    val page = host(activity).childFragmentManager.primaryNavigationFragment
                    page is MainFragment && page.view?.isLaidOut == true
                }
                onMain {
                    val home = host(activity).childFragmentManager.primaryNavigationFragment as MainFragment
                    val width = host(activity).requireView().width.toFloat()
                    // Seek both tiers to exactly 40% without depending on the emulator's frame rate.
                    val event = BackEventCompat(width * 0.4f, 0f, 0.4f, BackEventCompat.EDGE_LEFT)
                    activity.onBackPressedDispatcher.dispatchOnBackProgressed(event)
                    assertNull(outgoing.returnTransition)
                    assertNull(home.reenterTransition)
                    assertEquals(duration, checkNotNull(outgoing.onCreateAnimator(0, false, 0)).duration)
                    assertEquals(duration, checkNotNull(home.onCreateAnimator(0, true, 0)).duration)
                    assertEquals(width * 0.4f, outgoing.requireView().translationX, 1f)
                    assertEquals(-width * 0.15f, home.requireView().translationX, 1f)
                    activity.onBackPressedDispatcher.onBackPressed()
                }
                awaitPage(activity, MainFragment::class.java)
            } finally { finish(activity) }
        }
    }

    @Test fun repeatedBackGesturesReturnThroughEachDestination() = gestures {
        val activity = launchMain(SettingsRoute.SettingsGroup(SettingsGroupSpecs.ID_APPEARANCE))
        try {
            awaitPage(activity, SettingsGroupFragment::class.java)
            navigate(activity, SettingsRoute.SettingsUiAppearance)
            awaitPage(activity, SettingsUiAppearanceFragment::class.java)
            navigate(activity, SettingsRoute.SettingsUiMotion)
            awaitPage(activity, SettingsUiMotionFragment::class.java)
            swipeBack(activity, cancel = false, right = true, name = "repeated-first")
            awaitPage(activity, SettingsUiAppearanceFragment::class.java)
            swipeBack(activity, cancel = false, right = false, name = "repeated-second")
            awaitPage(activity, SettingsGroupFragment::class.java)
            swipeBack(activity, cancel = false, right = true, name = "repeated-third")
            awaitPage(activity, MainFragment::class.java)
            onMain { assertFalse(activity.isFinishing) }
            capture("repeated-home")
        } finally { finish(activity) }
    }

    @Test fun searchQuerySurvivesChildReturnAndCancelledBackThenClearsOnCommit() = gestures {
        val activity = launchMain()
        val query = context.getString(R.string.settings_group_appearance)
        fun search() = activity.findViewById<EditText>(R.id.settings_search_input)
        try {
            awaitPage(activity, MainFragment::class.java)
            onMain { search().setText(query); search().clearFocus() }
            awaitCondition("Search query must be shown") { search().text.toString() == query }
            navigate(activity, SettingsRoute.SettingsUiAppearance)
            awaitPage(activity, SettingsUiAppearanceFragment::class.java)
            swipeBack(activity, cancel = false, right = false, name = "search-child-return")
            awaitPage(activity, MainFragment::class.java)
            onMain { assertEquals(query, search().text.toString()) }
            swipeBack(activity, cancel = true, right = true, name = "search-cancel")
            awaitPage(activity, MainFragment::class.java)
            onMain { assertEquals(query, search().text.toString()) }
            swipeBack(activity, cancel = false, right = true, name = "search-clear")
            awaitCondition("Completed back must clear search without finishing the Activity") {
                !activity.isFinishing && activity.hasWindowFocus() && search().text.isEmpty()
            }
            capture("search-cleared")
        } finally { finish(activity) }
    }

    private fun descendants(view: View): Sequence<View> = sequence {
        yield(view)
        if (view is ViewGroup) for (i in 0 until view.childCount) yieldAll(descendants(view.getChildAt(i)))
    }

    private fun dialog(activity: Activity): View? = WindowInspector.getGlobalWindowViews().firstOrNull {
        it !== activity.window.decorView && it.findViewById<View>(android.R.id.button1)?.isShown == true
    }

    private fun tapMenuAction(activity: Activity, title: String) {
        awaitCondition("Menu action must be ready: $title") {
            descendants(activity.window.decorView).filterIsInstance<Toolbar>().any { toolbar ->
                (0 until toolbar.menu.size()).any { index ->
                    val item = toolbar.menu.getItem(index)
                    item.isVisible && item.isEnabled && item.title.toString() == title
                }
            }
        }
        fun action() = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants).firstOrNull {
            it.isShown && it.isEnabled && (it.contentDescription?.toString() == title ||
                it is TextView && it.text.toString() == title)
        }
        var target: View? = null
        onMain {
            target = action()
            if (target == null) activity.openOptionsMenu()
        }
        if (target == null) awaitCondition("Menu action must be visible: $title") {
            target = action()
            target != null
        }
        val bounds = Rect()
        var stableSince = 0L
        // Popup children can be isShown before their first layout on API 36.
        // Wait for the focused window and stable screen coordinates before injecting a tap.
        awaitCondition("Menu action must finish layout and gain focus: $title") {
            val view = action()
            val visible = Rect()
            if (view == null || !view.isAttachedToWindow || !view.hasWindowFocus() ||
                view.width <= 0 || view.height <= 0 || !view.getGlobalVisibleRect(visible) ||
                visible.width() < view.width || visible.height() < view.height) {
                stableSince = 0L
                false
            } else {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                val next = Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
                if (view !== target || next != bounds || stableSince == 0L) {
                    target = view
                    bounds.set(next)
                    stableSince = SystemClock.uptimeMillis()
                }
                SystemClock.uptimeMillis() - stableSince >= 200
            }
        }
        val down = SystemClock.uptimeMillis()
        var released = false
        try {
            injectPointer(down, MotionEvent.ACTION_DOWN, bounds.exactCenterX(), bounds.exactCenterY())
            SystemClock.sleep(60)
            injectPointer(down, MotionEvent.ACTION_UP, bounds.exactCenterX(), bounds.exactCenterY())
            released = true
        } finally {
            if (!released) injectPointer(down, MotionEvent.ACTION_CANCEL, bounds.exactCenterX(), bounds.exactCenterY())
        }
    }

    @Test fun unsavedThemeRequiresAnExplicitDiscardAfterCompletedBack() = gestures {
        val original = ThemePreset.PixelLight.deriveCustomNoBackground("Gesture original")
        val draftName = "Gesture draft ${SystemClock.uptimeMillis()}"
        val activity = instrumentation.startActivitySync(Intent(context, CustomThemeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra(CustomThemeActivity.ORIGIN_THEME, original)) as CustomThemeActivity
        try {
            awaitWindow(activity)
            tapMenuAction(activity, activity.getString(R.string.theme_name))
            awaitCondition("Theme rename dialog must open") { dialog(activity) != null }
            onMain {
                val root = checkNotNull(dialog(activity))
                descendants(root).filterIsInstance<EditText>().first().setText(draftName)
                root.findViewById<View>(android.R.id.button1).performClick()
            }
            awaitWindow(activity)
            swipeBack(activity, cancel = true, right = false, name = "draft-cancel")
            awaitWindow(activity)
            onMain {
                assertEquals(draftName, activity.supportActionBar?.title.toString())
                assertNull(dialog(activity))
            }
            swipeBack(activity, cancel = false, right = true, name = "draft-prompt")
            awaitCondition("Completed back must ask about unsaved changes") {
                dialog(activity)?.findViewById<TextView>(android.R.id.message)?.text?.toString() ==
                    activity.getString(R.string.theme_unsaved_message)
            }
            capture("draft-confirmation")
            onMain {
                assertFalse(activity.isFinishing)
                checkNotNull(dialog(activity)).findViewById<View>(android.R.id.button2).performClick()
            }
            awaitWindow(activity)
            onMain { assertEquals(draftName, activity.supportActionBar?.title.toString()) }
            swipeBack(activity, cancel = false, right = false, name = "draft-discard")
            awaitCondition("Discard confirmation must open again") { dialog(activity) != null }
            onMain {
                val discard = checkNotNull(dialog(activity)).findViewById<TextView>(android.R.id.button3)
                assertEquals(activity.getString(R.string.theme_discard), discard.text.toString())
                discard.performClick()
            }
            awaitCondition("Explicit discard must close the editor") { activity.isFinishing || activity.isDestroyed }
            onMain { assertFalse(ThemeManager.getAllThemes().any { theme -> theme.name == draftName }) }
        } finally { finish(activity) }
    }

    private fun swipeThemes(themes: RecyclerView, toNext: Boolean) {
        val bounds = Rect()
        onMain { assertTrue(themes.getGlobalVisibleRect(bounds)) }
        assertTrue(bounds.width() > 0 && bounds.height() > 0)
        val down = SystemClock.uptimeMillis()
        val start = if (toNext) 0.8f else 0.2f
        val end = if (toNext) 0.2f else 0.8f
        val y = bounds.exactCenterY()
        fun send(action: Int, position: Float) = injectPointer(down, action,
            bounds.left + bounds.width() * position, y)
        var released = false
        try {
            send(MotionEvent.ACTION_DOWN, start)
            for (step in 1..16) {
                send(MotionEvent.ACTION_MOVE, start + (end - start) * step / 16)
                SystemClock.sleep(20)
            }
            send(MotionEvent.ACTION_UP, end)
            released = true
        } finally { if (!released) send(MotionEvent.ACTION_CANCEL, start) }
    }

    @Test fun themeListSwipesRemainSeparateFromCancelledAndCompletedSystemBack() = gestures {
        val activity = launchMain(SettingsRoute.SettingsGroup(SettingsGroupSpecs.ID_APPEARANCE))
        try {
            awaitPage(activity, SettingsGroupFragment::class.java)
            navigate(activity, SettingsRoute.Theme)
            awaitPage(activity, ThemeFragment::class.java)
            lateinit var themes: RecyclerView
            awaitCondition("The theme library must be ready for horizontal swipes") {
                val list = descendants(activity.window.decorView).filterIsInstance<RecyclerView>()
                    .firstOrNull { it.adapter is ThemeFamilyAdapter && it.canScrollHorizontally(1) }
                    ?: return@awaitCondition false
                themes = list
                list.requestRectangleOnScreen(Rect(0, 0, list.width, list.height), true)
                list.getGlobalVisibleRect(Rect())
            }
            var offset = 0
            onMain { offset = themes.computeHorizontalScrollOffset() }
            for ((index, forward) in listOf(true, false, true).withIndex()) {
                swipeThemes(themes, forward)
                awaitCondition("The theme list must move and settle after swipe $index") {
                    val current = themes.computeHorizontalScrollOffset()
                    themes.scrollState == RecyclerView.SCROLL_STATE_IDLE &&
                        (if (forward) current > offset else current < offset)
                }
                onMain { offset = themes.computeHorizontalScrollOffset() }
                capture("theme-list-$index")
            }
            swipeBack(activity, cancel = true, right = false, name = "theme-page-cancel")
            awaitPage(activity, ThemeFragment::class.java)
            onMain { assertEquals(offset, themes.computeHorizontalScrollOffset()) }
            swipeBack(activity, cancel = false, right = true, name = "theme-page-commit")
            awaitPage(activity, SettingsGroupFragment::class.java)
        } finally { finish(activity) }
    }

    @Test fun motionPickerPersistsParallaxAndReturnsToSharedAxis() = gestures {
        SettingsUiMotionPreferences.save(context, SettingsUiMotionPreferences.Selection())
        val activity = launchMain(SettingsRoute.SettingsUiMotion)
        fun enterPreference(): ListPreference {
            val page = host(activity).childFragmentManager.primaryNavigationFragment as SettingsUiMotionFragment
            return checkNotNull(page.findPreference(SettingsUiMotionPreferences.KEY_ENTER))
        }
        try {
            awaitPage(activity, SettingsUiMotionFragment::class.java)
            onMain { assertEquals(Style.MD3_HORIZONTAL.value, enterPreference().value) }
            instrumentation.uiAutomation.waitForIdle(250, 4000)
            capture("motion-default")
            for (style in listOf(Style.HORIZONTAL, Style.MD3_HORIZONTAL)) {
                onMain { enterPreference().performClick() }
                lateinit var list: ListView
                awaitCondition("Motion choices must open") {
                    list = WindowInspector.getGlobalWindowViews().asSequence().flatMap(::descendants)
                        .filterIsInstance<ListView>().firstOrNull { it.hasWindowFocus() && it.childCount > 0 }
                        ?: return@awaitCondition false
                    true
                }
                instrumentation.uiAutomation.waitForIdle(250, 4000)
                capture("motion-choices-${style.value}")
                onMain {
                    val index = enterPreference().findIndexOfValue(style.value)
                    val row = checkNotNull(list.getChildAt(index - list.firstVisiblePosition))
                    assertTrue(list.performItemClick(row, index, list.getItemIdAtPosition(index)))
                }
                awaitCondition("Both directions must follow the selection") {
                    activity.hasWindowFocus() && SettingsUiMotionPreferences.read(context).returnStyle == style
                }
                onMain { activity.onSupportNavigateUp() }
                awaitPage(activity, MainFragment::class.java)
                navigate(activity, SettingsRoute.SettingsUiMotion)
                awaitPage(activity, SettingsUiMotionFragment::class.java)
                onMain { assertEquals(style.value, enterPreference().value) }
            }
        } finally { finish(activity) }
    }

    @Test fun rapidBackTapsFromDeepSettingsWithoutPredictiveBackSettleCleanly() = gestures { old ->
        for (style in listOf(Style.MD3_HORIZONTAL, Style.HORIZONTAL)) {
            SettingsUiMotionPreferences.save(context, old.copy(
                enter = style,
                returning = Style.FOLLOW,
                predictiveBack = false
            ))
            val activity = launchMain(SettingsRoute.SettingsGroup(SettingsGroupSpecs.ID_APPEARANCE))
            try {
                awaitPage(activity, SettingsGroupFragment::class.java)
                navigate(activity, SettingsRoute.SettingsUiAppearance)
                awaitPage(activity, SettingsUiAppearanceFragment::class.java)
                navigate(activity, SettingsRoute.SettingsUiMotion)
                awaitPage(activity, SettingsUiMotionFragment::class.java)

                // A second click on the departing toolbar must not pop its successor.
                lateinit var back: View
                onMain {
                    val page = host(activity).childFragmentManager.primaryNavigationFragment!!.requireView()
                    val toolbar = page.findViewById<Toolbar>(R.id.toolbar)
                    back = descendants(toolbar).first { it.contentDescription == toolbar.navigationContentDescription }
                    assertTrue(back.performClick())
                }
                SystemClock.sleep(80)
                onMain { back.performClick() }
                awaitPage(activity, SettingsUiAppearanceFragment::class.java)
                navigate(activity, SettingsRoute.SettingsUiMotion)
                awaitPage(activity, SettingsUiMotionFragment::class.java)

                repeat(3) {
                    onMain { activity.onBackPressedDispatcher.onBackPressed() }
                    SystemClock.sleep(80)
                }
                awaitPage(activity, MainFragment::class.java)
                awaitCondition("Settled home page must have clean translation and elevation for ${style.value}") {
                    val view = host(activity).childFragmentManager.primaryNavigationFragment?.view
                        ?: return@awaitCondition false
                    !activity.isFinishing && view.translationX == 0f && view.translationY == 0f && view.elevation == 0f
                }
            } finally { finish(activity) }
        }
    }
}
