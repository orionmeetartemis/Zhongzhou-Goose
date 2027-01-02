/*
 * SPDX-License-Identifier: LGPL-2.1-or-later
 * SPDX-FileCopyrightText: Copyright 2021-2023 Fcitx5 for Android Contributors
 */
package org.fcitx.fcitx5.android.input.picker

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import androidx.constraintlayout.widget.ConstraintLayout
import org.fcitx.fcitx5.android.data.theme.Theme
import org.fcitx.fcitx5.android.input.BackspaceBoundaryGuard
import org.fcitx.fcitx5.android.input.keyboard.KeyActionListener
import org.fcitx.fcitx5.android.input.popup.PopupActionListener
import splitties.views.dsl.constraintlayout.bottomOfParent
import splitties.views.dsl.constraintlayout.lParams
import splitties.views.dsl.constraintlayout.leftOfParent
import splitties.views.dsl.constraintlayout.matchConstraints
import splitties.views.dsl.constraintlayout.rightOfParent
import splitties.views.dsl.constraintlayout.topOfParent
import splitties.views.dsl.core.add

/**
 * 符号面板的外层布局：**面板独占整个键盘区域**。
 *
 * 这里刻意不放底部嵌入式键盘行。早期版本沿用旧结构在底部保留了一行
 * `ABC , <切换> 空格 . 回车`，但符号面板的按键本身是「点一下即时上屏」，
 * 空格/回车/逗号在面板里没有意义，那行只会白白吃掉约 1/4 的键盘高度。
 *
 * 分组与操作栏由 [SymbolPanelStyle] 决定。天鹅风格的表情和颜文字面板共用搜索入口。
 */
@SuppressLint("ViewConstructor")
class PickerLayout(
    context: Context,
    theme: Theme,
    catalogType: SymbolCatalogType,
    columns: Int,
    textSize: Float,
    policy: PickerPolicy,
    keyActionListener: KeyActionListener,
    popupActionListener: PopupActionListener,
    backspaceBoundaryGuard: BackspaceBoundaryGuard,
    onSearchRequested: (SymbolPanelUi) -> Unit = {}
) : ConstraintLayout(context) {

    val symbolPanel = SymbolPanelUi(
        ctx = context,
        theme = theme,
        catalogType = catalogType,
        columns = columns,
        textSize = textSize,
        policy = policy,
        keyActionListener = keyActionListener,
        popupActionListener = popupActionListener,
        backspaceBoundaryGuard = backspaceBoundaryGuard,
        onSearchRequested = onSearchRequested
    )

    init {
        symbolPanel.root.id = View.generateViewId()
        add(symbolPanel.root, lParams(matchConstraints, matchConstraints) {
            topOfParent()
            bottomOfParent()
            leftOfParent()
            rightOfParent()
        })
    }
}
