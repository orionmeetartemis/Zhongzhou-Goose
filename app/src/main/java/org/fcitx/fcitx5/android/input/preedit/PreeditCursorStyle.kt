/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class PreeditCursorStyle(override val stringRes: Int) : ManagedPreferenceEnum {
    Underline(R.string.preedit_cursor_underline),
    Caret(R.string.preedit_cursor_caret),
    Hidden(R.string.preedit_cursor_hidden)
}
