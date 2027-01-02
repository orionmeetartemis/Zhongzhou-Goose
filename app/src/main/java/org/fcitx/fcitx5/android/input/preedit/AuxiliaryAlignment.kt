/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.input.preedit

import org.fcitx.fcitx5.android.R
import org.fcitx.fcitx5.android.data.prefs.ManagedPreferenceEnum

enum class AuxiliaryAlignment(override val stringRes: Int) : ManagedPreferenceEnum {
    Follow(R.string.auxiliary_follow_composition),
    End(R.string.auxiliary_compact_end)
}
