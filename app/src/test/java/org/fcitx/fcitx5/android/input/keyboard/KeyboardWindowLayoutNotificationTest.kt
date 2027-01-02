/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.keyboard

import android.hardware.display.DisplayManager
import android.os.Looper
import android.view.Display
import android.view.View
import java.lang.reflect.Array
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.core.Action
import org.fcitx.fcitx5.android.core.CandidateActionContext
import org.fcitx.fcitx5.android.core.CandidateSelectionTarget
import org.fcitx.fcitx5.android.core.CandidateWord
import org.fcitx.fcitx5.android.core.FcitxAPI
import org.fcitx.fcitx5.android.core.FcitxEvent
import org.fcitx.fcitx5.android.core.FormattedText
import org.fcitx.fcitx5.android.core.InputMethodEntry
import org.fcitx.fcitx5.android.daemon.FcitxConnection
import org.fcitx.fcitx5.android.data.prefs.SplitKeyboardStateManager
import org.fcitx.fcitx5.android.data.theme.ThemePreset
import org.fcitx.fcitx5.android.input.CandidatesView
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.input.InputDeviceManager
import org.fcitx.fcitx5.android.input.InputView
import org.fcitx.fcitx5.android.input.bar.KawaiiBarComponent
import org.fcitx.fcitx5.android.input.broadcast.PagedCandidateReceiver
import org.fcitx.fcitx5.android.input.broadcast.PreeditEmptyStateComponent
import org.fcitx.fcitx5.android.input.candidates.floating.FloatingCandidatesMode
import org.fcitx.fcitx5.android.input.dependency.InputUniqueComponent
import org.fcitx.fcitx5.android.input.wm.InputWindowManager
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mechdancer.dependency.DynamicScope
import org.mechdancer.dependency.plusAssign
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = FcitxApplication::class, shadows = [EditorApplicationShadow::class])
class KeyboardWindowLayoutNotificationTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val entry = InputMethodEntry("rime")
    private var panel = FcitxEvent.InputPanelEvent.Data()
    private var candidateContext = CandidateActionContext(1, 3)
    private var candidateEvent: FcitxEvent<*>? = null
    private val eventFlow = MutableSharedFlow<FcitxEvent<*>>(extraBufferCapacity = 1)
    private var nextImmediateRead = 0
    private var activeImmediateRead = -1
    private val immediateReadProperties = mutableMapOf<Int, MutableSet<String>>()
    private val api = Proxy.newProxyInstance(
        FcitxAPI::class.java.classLoader,
        arrayOf(FcitxAPI::class.java)
    ) { _, method, args ->
        activeImmediateRead.takeIf { it >= 0 }?.let { read ->
            immediateReadProperties.getOrPut(read) { mutableSetOf() } += method.name
        }
        when (method.name) {
            "getEventFlow" -> eventFlow
            "getInputMethodEntryCached" -> entry
            "getStatusAreaActionsCached" -> emptyArray<Action>()
            "getClientPreeditCached" -> FormattedText.Empty
            "getInputPanelCached" -> panel
            "getCandidateEventCached" -> candidateEvent
            "getCandidateActionContext" -> candidateContext
            "isReady", "getAcceptsInput" -> true
            "getInputSession" -> candidateContext.inputSession
            "translate" -> args?.firstOrNull() as? String ?: ""
            else -> defaultValue(method.returnType)
        }
    } as FcitxAPI
    private val connection = object : FcitxConnection {
        override val interactiveDispatcher = Dispatchers.Unconfined
        override val lifecycleScope = scope
        override fun <T> runImmediately(block: org.fcitx.fcitx5.android.core.FcitxImmediateState.() -> T): T {
            val read = nextImmediateRead++
            activeImmediateRead = read
            return try {
                runBlocking { block(api) }
            } finally {
                activeImmediateRead = -1
            }
        }
        override suspend fun <T> runOnReady(block: suspend FcitxAPI.() -> T): T = block(api)
        override fun runIfReady(block: suspend FcitxAPI.() -> Unit) = Unit
    }

    private var inputView: InputView? = null

    private fun visualService(): FcitxInputMethodService {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val display = service.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val displayContext = service.createDisplayContext(display)
        ReflectionHelpers.setField(service, "mBase", displayContext)
        ReflectionHelpers.setField(service, "fcitx", connection)
        return service
    }

    @After
    fun tearDown() {
        try {
            inputView?.let {
                ReflectionHelpers.callInstanceMethod<Unit>(it, "onDetachedFromWindow")
            }
        } finally {
            inputView = null
            scope.cancel()
        }
    }

    private fun createInputView(): InputView {
        SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication())
        val service = visualService()
        val inputView = InputView(service, connection, ThemePreset.PixelLight)
            .also { this.inputView = it }
        service.inputView = inputView
        shadowOf(Looper.getMainLooper()).idle()
        return inputView
    }

    private fun resetImmediateReadTracking() {
        activeImmediateRead = -1
        nextImmediateRead = 0
        immediateReadProperties.clear()
    }

    @Test
    fun initialKeyboardViewCreationUsesOneImmediateFrameForLifecycleAndAttach() {
        SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication())
        val service = visualService()
        resetImmediateReadTracking()

        val inputView = InputView(service, connection, ThemePreset.PixelLight)
            .also { this.inputView = it }
        service.inputView = inputView

        val frameKeys = setOf("getInputMethodEntryCached", "getInputPanelCached")
        val orderedReads = immediateReadProperties.entries.sortedBy { it.key }
        val firstFullFrame = orderedReads.firstOrNull { it.value.containsAll(frameKeys) }
        assertTrue(firstFullFrame != null)
        assertFalse(orderedReads.any { read ->
            read.key < firstFullFrame!!.key &&
                read.value.any { key -> key in frameKeys } &&
                !read.value.containsAll(frameKeys)
        })
    }

    @Test
    fun startHandleFcitxEventCapturesTheInitialDisplayFrameInOneImmediateRead() {
        val inputView = createInputView()
        resetImmediateReadTracking()

        ReflectionHelpers.callInstanceMethod<Unit>(inputView, "onStartHandleFcitxEvent")

        val frameKeys = setOf(
            "getInputPanelCached",
            "getClientPreeditCached",
            "getCandidateEventCached",
            "getInputMethodEntryCached",
            "getStatusAreaActionsCached"
        )
        assertEquals(1, immediateReadProperties.values.count { it.containsAll(frameKeys) })
        assertFalse(immediateReadProperties.values.any { read ->
            read.any { key -> key in frameKeys } && !read.containsAll(frameKeys)
        })
    }

    @Test
    fun alwaysFloatingWindowShowsOnlyContentAfterThemeReplacement() {
        val service = visualService()
        var mode = FloatingCandidatesMode.Always
        val manager = InputDeviceManager(onChange = {}, floatingModeProvider = { mode })
        val light = CandidatesView(service, connection, ThemePreset.PixelLight)
        val dark = CandidatesView(service, connection, ThemePreset.PixelDark)
        val emptyPage = FcitxEvent.PagedCandidateEvent.Data.Empty
        fun cachePage(page: FcitxEvent.PagedCandidateEvent.Data) {
            candidateEvent = FcitxEvent.PagedCandidateEvent(page).apply {
                inputSession = candidateContext.inputSession
                candidateActionContext = candidateContext
            }
        }
        try {
            cachePage(emptyPage)
            manager.setCandidatesView(light)
            shadowOf(Looper.getMainLooper()).idle()
            light.handleEvents = false
            manager.setCandidatesView(dark)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.INVISIBLE, dark.visibility)
            dark.updateCursorAnchorForFloating(floatArrayOf(80f, 600f, 560f), floatArrayOf(900f, 1600f), 1000f)
            assertEquals(View.INVISIBLE, dark.visibility)

            mode = FloatingCandidatesMode.Disabled
            manager.onFloatingModeChanged()
            assertEquals(View.GONE, dark.visibility)
            cachePage(emptyPage.copy(candidates = arrayOf(CandidateWord("1", "你", "")), cursorIndex = 0))
            mode = FloatingCandidatesMode.Always
            manager.onFloatingModeChanged()
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(View.VISIBLE, dark.visibility)

            cachePage(emptyPage)
            panel = panel.copy(preedit = FormattedText(arrayOf("ni"), intArrayOf(0), 2))
            manager.onFloatingModeChanged()
            assertEquals(View.VISIBLE, dark.visibility)
            panel = FcitxEvent.InputPanelEvent.Data()
            manager.onFloatingModeChanged()
            assertEquals(View.INVISIBLE, dark.visibility)
        } finally {
            light.handleEvents = false
            dark.handleEvents = false
        }
    }

    @Test
    fun restartingViewsReplayOneCurrentPageAndClearThePreviousSession() {
        val input = createInputView()
        val floating = CandidatesView(input.service, connection, ThemePreset.PixelLight)
        val receiver = CandidateReceiver()
        val components = ReflectionHelpers.getField<DynamicScope>(input, "scope")
        components += receiver
        val word = CandidateWord("1", "你", "").apply {
            selectionTarget = CandidateSelectionTarget(candidateContext, 0, global = false)
        }
        val page = FcitxEvent.PagedCandidateEvent.Data.Empty.copy(candidates = arrayOf(word), cursorIndex = 0)
        panel = panel.copy(preedit = FormattedText(arrayOf("ni"), intArrayOf(0), 2))
        candidateEvent = FcitxEvent.PagedCandidateEvent(page).apply {
            inputSession = candidateContext.inputSession
            candidateActionContext = candidateContext
        }
        fun replay() {
            input.handleEvents = true
            floating.handleEvents = true
            shadowOf(Looper.getMainLooper()).idle()
        }
        try {
            replay()
            assertSame(page, receiver.updates.single())
            assertSame(page, ReflectionHelpers.getField<Any>(floating, "paged"))
            assertSame(panel, ReflectionHelpers.getField<Any>(floating, "inputPanel"))
            for (view in listOf(input, floating)) {
                assertEquals(candidateContext, ReflectionHelpers.getField<Any>(view, "displayedCandidateContext"))
            }

            input.handleEvents = false
            floating.handleEvents = false
            candidateContext = CandidateActionContext(2, 3)
            replay()
            assertSame(FcitxEvent.PagedCandidateEvent.Data.Empty, receiver.updates[1])
            assertSame(FcitxEvent.PagedCandidateEvent.Data.Empty, ReflectionHelpers.getField<Any>(floating, "paged"))
            assertEquals(FcitxEvent.InputPanelEvent.Data(), ReflectionHelpers.getField<Any>(floating, "inputPanel"))
            for (view in listOf(input, floating)) {
                assertNull(ReflectionHelpers.getField<Any?>(view, "displayedCandidateContext"))
            }
        } finally {
            ReflectionHelpers.callInstanceMethod<Unit>(floating, "onDetachedFromWindow")
        }
    }

    @Test
    fun candidateUpdateDuringInitialRenderIsDeliveredAfterTheCachedPage() {
        val input = createInputView()
        val nextPage = FcitxEvent.PagedCandidateEvent.Data.Empty.copy(hasNext = true)
        val receiver = CandidateReceiver {
            assertTrue(eventFlow.tryEmit(FcitxEvent.PagedCandidateEvent(nextPage)))
        }
        val components = ReflectionHelpers.getField<DynamicScope>(input, "scope")
        components += receiver
        input.handleEvents = true
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(FcitxEvent.PagedCandidateEvent.Data.Empty, nextPage), receiver.updates)
        input.handleEvents = false
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, eventFlow.subscriptionCount.value)
    }

    @Test
    fun listReplayRejectsAnExpiredVersionAndAnUnboundEvent() {
        val input = createInputView()
        val receiver = CandidateReceiver()
        val components = ReflectionHelpers.getField<DynamicScope>(input, "scope")
        components += receiver
        val list = FcitxEvent.CandidateListEvent.Data(1, arrayOf(CandidateWord("1", "你", "")))
        candidateEvent = FcitxEvent.CandidateListEvent(list).apply {
            inputSession = candidateContext.inputSession
            candidateActionContext = candidateContext
        }
        ReflectionHelpers.callInstanceMethod<Unit>(input, "onStartHandleFcitxEvent")
        candidateContext = candidateContext.copy(version = 4)
        ReflectionHelpers.callInstanceMethod<Unit>(input, "onStartHandleFcitxEvent")
        candidateEvent = FcitxEvent.CandidateListEvent(list).apply { candidateActionContext = candidateContext }
        ReflectionHelpers.callInstanceMethod<Unit>(input, "onStartHandleFcitxEvent")
        val empty = FcitxEvent.PagedCandidateEvent.Data.Empty
        assertEquals(listOf(list, empty, empty), receiver.updates)
    }

    private class CandidateReceiver(private val onFirstPage: () -> Unit = {}) :
        InputUniqueComponent<CandidateReceiver>(CandidateReceiver::class), PagedCandidateReceiver {
        val updates = mutableListOf<Any>()
        override fun onCandidateUpdate(data: FcitxEvent.CandidateListEvent.Data) { updates += data }
        override fun onPagedCandidateUpdate(data: FcitxEvent.PagedCandidateEvent.Data) {
            updates += data
            if (updates.size == 1) onFirstPage()
        }
    }

    @Test
    fun attachLayoutSeedsImeAndPanelFromOneImmediateRead() {
        val inputView = createInputView()
        val keyboardWindow = ReflectionHelpers.getField<KeyboardWindow>(inputView, "keyboardWindow")
        resetImmediateReadTracking()

        ReflectionHelpers.callInstanceMethod<Unit>(
            keyboardWindow,
            "attachLayout",
            ReflectionHelpers.ClassParameter.from(String::class.java, NumberKeyboard.Name)
        )

        val frameKeys = setOf("getInputMethodEntryCached", "getInputPanelCached")
        assertEquals(1, immediateReadProperties.values.count { it.containsAll(frameKeys) })
        assertFalse(immediateReadProperties.values.any { read ->
            read.any { key -> key in frameKeys } && !read.containsAll(frameKeys)
        })
    }

    @Test
    fun preeditEmptyStateDefaultsCaptureBothPreeditsInOneImmediateRead() {
        val inputView = createInputView()
        val component = ReflectionHelpers.getField<PreeditEmptyStateComponent>(inputView, "preeditEmptyState")
        resetImmediateReadTracking()

        component.updatePreeditEmptyState()

        val frameKeys = setOf("getClientPreeditCached", "getInputPanelCached")
        assertEquals(1, immediateReadProperties.values.count { it.containsAll(frameKeys) })
        assertFalse(immediateReadProperties.values.any { read ->
            read.any { key -> key in frameKeys } && !read.containsAll(frameKeys)
        })
    }

    @Test
    fun sameTargetSwitchLayoutRefreshesTheBarLayoutState() {
        SplitKeyboardStateManager.init(RuntimeEnvironment.getApplication())
        val service = visualService()
        val inputView = InputView(service, connection, ThemePreset.PixelLight)
            .also { this.inputView = it }
        service.inputView = inputView
        shadowOf(Looper.getMainLooper()).idle()

        val keyboardWindow = ReflectionHelpers.getField<KeyboardWindow>(inputView, "keyboardWindow")
        val windowManager = ReflectionHelpers.getField<InputWindowManager>(inputView, "windowManager")
        val bar = ReflectionHelpers.getField<KawaiiBarComponent>(inputView, "kawaiiBar")
        assertTrue(windowManager.isAttached(keyboardWindow))
        assertEquals(
            TextKeyboard.Name,
            ReflectionHelpers.getField<String>(keyboardWindow, "currentKeyboardName")
        )

        // A numeric-override redirect can keep the same visible keyboard target while changing
        // whether that target is numeric. Seed the stale bar state directly; the regression is
        // whether the same-target branch publishes the current state at all.
        ReflectionHelpers.setField(bar, "isKeyboardLayoutNumber", true)
        keyboardWindow.switchLayout(
            TextKeyboard.Name,
            remember = false,
            inheritTextHeight = false,
            notifyHeightChange = false
        )
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(ReflectionHelpers.getField<Boolean>(bar, "isKeyboardLayoutNumber"))
    }

    private fun defaultValue(type: Class<*>): Any? = when {
        type == java.lang.Boolean.TYPE -> false
        type == java.lang.Integer.TYPE -> 0
        type == java.lang.Long.TYPE -> 0L
        type == java.lang.Float.TYPE -> 0f
        type == java.lang.Double.TYPE -> 0.0
        type == java.lang.Void.TYPE -> null
        type.isArray -> Array.newInstance(type.componentType!!, 0)
        type == String::class.java -> ""
        else -> null
    }
}
