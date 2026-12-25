package org.fcitx.fcitx5.android.input.voice.js

import android.content.ClipboardManager
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.descendants
import com.dokar.quickjs.binding.function
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.fcitx.fcitx5.android.FcitxApplication
import org.fcitx.fcitx5.android.input.FcitxInputMethodService
import org.fcitx.fcitx5.android.ui.main.settings.behavior.editor.EditorApplicationShadow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowListPopupWindow
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], qualifiers = "zh-rCN-w393dp-h851dp-xhdpi", application = FcitxApplication::class,
    shadows = [EditorApplicationShadow::class])
class BilibiliTranslatePanelTest {
    @Test fun rejectedCompositionStillShowsTheWholeCopyableTranslationBelowTheSource() = runBlocking {
        val service = Robolectric.buildService(FcitxInputMethodService::class.java).get()
        val source = "请翻译这段文字。"
        val translation = (1..18).joinToString("\n") { "第${it}行：これは翻訳結果です。" }
        val application = EditText(service).apply { setText(source); selectAll() }
        val previewAttempts = mutableListOf<String>()
        val connection = object : InputConnectionWrapper(requireNotNull(application.onCreateInputConnection(EditorInfo())), false) {
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                previewAttempts += text.toString()
                return false
            }
        }
        val editor = JsAppEditor(connection, { true }, {})
        val events = ArrayDeque<Pair<String, JsonObject>>()
        val dialog = JsAppDialog(service, { id, values -> events.add(id to values) }, { service.jsAppInputConnection = null })
        val js = JsVoiceRuntime.create()
        var requests = 0
        try {
            JsVoiceStubNatives.install(js, "zh-CN")
            js.function("__n_appEditor") { args -> editor.call(args[0].toString(), args[1].toString()) }
            js.function("__n_appSettings") { _ -> null }
            js.function("__n_appHttp") { _ ->
                requests++
                val body = buildJsonObject { put("choices", buildJsonArray { add(buildJsonObject {
                    put("message", buildJsonObject { put("content", translation) })
                }) }) }
                buildJsonObject { put("ok", true); put("status", 200); put("body", body.toString()) }.toString()
            }
            JsVoiceRuntime.initialize(js, JsVoicePrelude.SOURCE + "\n" + File("src/main/assets/bundled/js-apps/bilibili-translate.js").readText())
            suspend fun invoke(event: String, values: JsonObject) {
                val context = buildJsonObject {
                    put("appId", "bilibili_translate"); put("event", event); put("values", values)
                    put("settings", buildJsonObject { put("defaultTarget", "Japanese") })
                }
                val outcome = JsVoiceInvoker.call({ js.evaluate<String>(it) }, "app", context.toString(), 5000)
                assertNull(outcome.error)
                dialog.render(requireNotNull(outcome.result).jsonObject)
            }
            suspend fun dispatch(expected: String) {
                val (event, values) = events.removeFirst()
                assertEquals(expected, event)
                invoke(event, values)
            }
            fun panel() = dialog.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup
            fun button(id: String) = requireNotNull(panel().findViewWithTag<MaterialButton>(id))
            fun checkResult(): EditText {
                val root = panel()
                val density = root.resources.displayMetrics.density
                root.measure(View.MeasureSpec.makeMeasureSpec((380 * density).toInt(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec((440 * density).toInt(), View.MeasureSpec.AT_MOST))
                root.layout(0, 0, root.measuredWidth, root.measuredHeight)
                fun field(id: String) = requireNotNull(root.findViewWithTag<ViewGroup>(id))
                fun bounds(view: View) = Rect(0, 0, view.width, view.height).also { root.offsetDescendantRectToMyCoords(view, it) }
                val resultField = field("result")
                val result = resultField.descendants.filterIsInstance<EditText>().single()
                val input = field("input").descendants.filterIsInstance<EditText>().single()
                assertTrue(resultField.descendants.filterIsInstance<TextView>().any { it.text.toString() == "译文 · 日本語" })
                assertEquals(translation, result.text.toString())
                assertEquals(source, input.text.toString())
                assertNull(result.keyListener)
                assertTrue(result.isTextSelectable)
                assertTrue(result.lineCount > 1 && result.height > 0)
                val sourceBox = bounds(input)
                val resultBox = bounds(result)
                assertTrue(sourceBox.height() > 0 && sourceBox.top >= 0 && sourceBox.bottom <= resultBox.top)
                assertEquals(sourceBox.height(), resultBox.height())
                assertNull(root.findViewWithTag<View>("confirm"))
                for (id in listOf("clear", "close", "translate")) {
                    val action = button(id)
                    val area = bounds(action)
                    assertTrue("$id: $area inside ${root.width}×${root.height}", action.isShown && action.isEnabled &&
                        area.width() > 0 && area.height() > 0 && area.left >= 0 && area.right <= root.width &&
                        area.top >= resultBox.bottom && area.bottom <= root.height)
                }
                return result
            }

            invoke("open", buildJsonObject {})
            dialog.show()
            assertTrue(button("translate").performClick())
            dispatch("translate")
            assertEquals(listOf(translation), previewAttempts)
            val result = checkResult()
            result.requestFocus()
            result.selectAll()
            assertTrue(result.onTextContextMenuItem(android.R.id.copy))
            val clipboard = requireNotNull(service.getSystemService(ClipboardManager::class.java))
            assertEquals(translation, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
            val target = panel().descendants.filterIsInstance<MaterialAutoCompleteTextView>().single()
            val english = (0 until target.adapter.count).single { target.adapter.getItem(it) == "English" }
            target.showDropDown()
            assertTrue(ShadowListPopupWindow.getLatestListPopupWindow().performItemClick(english))
            dispatch("target")
            assertEquals("English", dialog.values().text("target"))
            checkResult()
            assertTrue(button("clear").performClick())
            dispatch("clear")
            assertNull(panel().findViewWithTag<View>("result"))
            assertEquals(1, requests)
            assertEquals(source, application.text.toString())
        } finally {
            try { dialog.dismiss() } finally { js.close() }
        }
    }
}
