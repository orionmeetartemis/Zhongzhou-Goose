# 来源、版本与覆盖矩阵

## baseline

网格键盘的混排文法对应 Android 提交 `556cb05b815a38ac8a693fcd575567b06d669b5a`，大小键共同让位与越界点选对应 `2dbd6f16bbce10978df7937128efc94a27a44866`。内置网格套装和助手提案的权重校验见 [P15](#p15)。常规文本编辑面板继续使用行数组。ZzG-see-me 的 `site@45e790be` 用 `isRows`、`unwrapRows` 读取二维数组，混排文件使用 Android 导入、保存和重载检查。

当前规则已按布局／主题职责重构后的应用源码复核；不以旧试用分支或“本地重构”作为通用能力基线。2026-12-29 的配套责任修正同步了 `TextKeyboard.resolveCurrentLayoutHeightPercentOverride` 的元数据 owner／密码回退、复制有效横竖覆盖而非全局数值、改名引用身份检查、Foxy 回车 ref 严格传输例外和辅助栏显式禁用往返；源码未提交时不虚构新提交 SHA。网页现行 T9 入口另按 `site@45e790be14fbeff3d724ff0af511bc8f4c99402a` 核对，不沿用下方606393dc历史说明。涉及以下规则时优先看当前代码而非下方旧版行号：`LayoutPurposeTemplates`、`TextKeyboardLayoutEditorActivity.showTemplateChooser`、`LayoutObjects.validName/transform`、`LayoutClipboard.capture/paste`、`LayoutTransferValidation`、`LayoutJsonUtils.resolveSubLayoutStorageLabel/resolveDisplayText/resolveCandidateFilterMode/convertToSaveJson`、`LayoutDataManager.loadSharedLayout`、`SchemaKeyboardBindings`、`CurrentLayoutSource`、`IconTheme.letterSlotOf/resolveEnabledIcon`、`KeyFaceIconLayer`、`LayoutAssistantPatch` 与 `LayoutAssistantWorkspace`。用途模板仅新增当前套装草稿，助手仍只改当前 entry；筛选、大小写槽、结构复制和主题／图标／字体职责以这些实际消费者为准。下方网页与上游测试数据只代表各自记录的历史版本。

长按菜单、文件夹及布局助手查询依据 `PopupProfiles`、`PopupCandidate`、`PopupComponent`、`TextKeyboard`、`LayoutJsonUtils`、`LayoutMenuCapabilities` 与 `LayoutAssistantPatch`。字段与回退顺序见 [弹出菜单配置](<special-layouts.md#popup-presets>)，自动化覆盖 `PopupProfilesTest`、`LayoutMenuCapabilitiesTest` 和 `LayoutAssistantPatchTest`。

2026-12-15 增量核对了 `LayoutJsonUtils.normalizeGestureKey`、`parseMacroStep`、`JsAppCommand.resolve`、`JsAppButtonBinding`、`CustomActionExecutor`、`LayoutAssistantPatch.validateAction` 与布局助手宿主协议。手机导入兼容写法和 AI 提案允许的标准动作分别见 [JS 手势](<actions.md#js-gestures>)。

2026-12-16 增量核对布局与 T9 辅助栏实现和助手可见上下文，并在 PR #119 合并后复核主线 `Zhongzhou-Goose`，代码固定在 `d024eac8c86a571bcc755ed42c1330c662329f86`。没有核对安装包、设备或网页视觉行为。

2026-12-16 增量核对 `f5a-see-me` 的 `site` 分支，HEAD `606393dc70e03149694d94e0054b05723cef2f4d`。该版本的网页辅助栏表单和合成预览仍使用普通自定义键与占位音节示例，不能代表 Android 当前 T9 显示。

本 skill 的初始核对基线（2026-12-03）：

- Android：`fx-rime-only`，分支 `Zhongzhou-Goose`，HEAD `ea4483e8f000c750c376439187e4953277fb19d6`。
- 网页编辑器：`f5a-see-me`，分支 `site`，HEAD `46c47d7d73b4b260f2d10e5accf48b3b16c1c445`。
- 手册：`docs-site-worktree`，分支 `docs`，HEAD `054f158a065cc33439effc2b8ae0d1c9ba2191f7`。
- 本 skill 以 Android parser/runtime 为行为权威；网页实现用于描述导入、归一化、预览、保存及其差异。报告和示例只在上述版本上核对，未宣称线上网页、浏览器视觉、APK 或设备验收。

## Android source map

| 编号 | 事实 | 证据 |
| --- | --- | --- |
| <a id="p1"></a>P1 | JSON 字段解析、displayText、宏步骤/KeyRef、键型构造、颜色、composeOverride、行字段 | [LayoutJsonUtils.kt:350-610](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/utils/LayoutJsonUtils.kt#L350-L610)、[LayoutJsonUtils.kt:907-960](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/utils/LayoutJsonUtils.kt#L907-L960)、[LayoutJsonUtils.kt:1289-1544](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/utils/LayoutJsonUtils.kt#L1289-L1544) |
| <a id="p2"></a>P2 | 当前 profile、forced layer、schema 子布局、主布局和窗口高度覆盖的选择与运行时回退 | [TextKeyboard.kt:538-584](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/TextKeyboard.kt#L538-L584)、[TextKeyboard.kt:663-729](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/TextKeyboard.kt#L663-L729)、[TextKeyboard.kt:998-1231](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/TextKeyboard.kt#L998-L1231)、[InputView.kt:3177-3190](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/InputView.kt#L3177-L3190) |
| <a id="p3"></a>P3 | Docked/Split 仅两种形态，分体回退与辅助栏 owner | [LayoutVariant.kt:8-44](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/LayoutVariant.kt#L8-L44)、[LayoutVariantResolver.kt:38-127](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/LayoutVariantResolver.kt#L38-L127) |
| <a id="p4"></a>P4 | 14 键型默认行为与动作槽消费范围 | [KeyDefPreset.kt:44-239](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/KeyDefPreset.kt#L44-L239)、[LayoutJsonUtils.kt:1289-1523](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/utils/LayoutJsonUtils.kt#L1289-L1523) |
| <a id="p5"></a>P5 | 静态颜色、theme: token 和 Android Monet 资源名 | [ColorLiteral.kt:15-35](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/utils/ColorLiteral.kt#L15-L35)、[LayoutKeyColorResolver.kt:11-67](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/LayoutKeyColorResolver.kt#L11-L67) |
| <a id="p6"></a>P6 | 行高、分体断点、合成覆盖运行时限制 | [KeyDef.kt:23-57](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/KeyDef.kt#L23-L57)、[LayoutJsonUtils.kt:1533-1544](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/utils/LayoutJsonUtils.kt#L1533-L1544)、[BaseKeyboard.kt:2452-2477](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt#L2452-L2477) |
| <a id="p7"></a>P7 | 宏执行、粘滞修饰与释放 | [KeyAction.kt:17-60](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/KeyAction.kt#L17-L60)、[BaseKeyboard.kt:3482-3684](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/BaseKeyboard.kt#L3482-L3684)、[StickyModifierController.kt:10-114](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/StickyModifierController.kt#L10-L114)、[MacroInputController.kt:13-72](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/MacroInputController.kt#L13-L72) |
| <a id="p8"></a>P8 | layer target 解析和特殊窗口行为 | [TextKeyboard.kt:663-729](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/TextKeyboard.kt#L663-L729)、[KeyboardWindow.kt:515-613](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/KeyboardWindow.kt#L515-L613) |
| <a id="p9"></a>P9 | 键盘宏可用 App action ID | [ButtonAction.kt:141-143](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/action/ButtonAction.kt#L141-L143)、[ButtonAction.kt:239-1100](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/action/ButtonAction.kt#L239-L1100) |
| <a id="p10"></a>P10 | profile 文件名、config 路径、监听与选用 | [UserConfigFiles.kt:48-104](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/config/UserConfigFiles.kt#L48-L104)、[ConfigProvider.kt:26-52](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/config/ConfigProvider.kt#L26-L52)、[TextKeyboardLayoutProfileManagerActivity.kt:138-206](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/TextKeyboardLayoutProfileManagerActivity.kt#L138-L206) |
| <a id="p11"></a>P11 | 数字/编辑布局选择、编辑网格和 text_editor | [NumericLayoutResolver.kt:33-184](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/NumericLayoutResolver.kt#L33-L184)、[TextEditingLayoutResolver.kt:24-41](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/editing/TextEditingLayoutResolver.kt#L24-L41)、[TextEditingLayout.kt:41-134](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/editing/TextEditingLayout.kt#L41-L134)、[ConfiguredTextEditingUi.kt:35-59](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/editing/ConfiguredTextEditingUi.kt#L35-L59)、[TextEditingWindow.kt:221-238](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/editing/TextEditingWindow.kt#L221-L238) |
| <a id="p12"></a>P12 | ButtonsLayout 数据形状与工具栏/状态区动作执行 | [ButtonsConfig.kt:15-149](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/config/ButtonsConfig.kt#L15-L149)、[KeyAction.kt:26-90](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/KeyAction.kt#L26-L90)、[CustomActionExecutor.kt:22-215](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/input/action/CustomActionExecutor.kt#L22-L215) |
| <a id="p13"></a>P13 | 辅助栏/T9 配置解析与保存、普通/分体 owner 回退、可见项及功能键高度 | [AuxBarT9Config.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/AuxBarT9Config.kt)、[AuxBarT9Layout.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/AuxBarT9Layout.kt)、[TextKeyboard.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/TextKeyboard.kt)、[LayoutVariantResolver.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/input/keyboard/LayoutVariantResolver.kt)、[LayoutDataManager.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/data/LayoutDataManager.kt)、[LayoutJsonUtils.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/utils/LayoutJsonUtils.kt); targeted suites `AuxBarT9ConfigTest`, `AuxBarT9LayoutTest`, `AuxBarT9JsonTest`, `LayoutAuxBarOptionsRoundTripTest`, `LayoutAuxBarSharingTest`, `VerticalAuxBarPinnedKeyTest`, `AuxiliaryT9ModeTest` |
| <a id="p14"></a>P14 | 应用内布局助手上下文和受限操作 | [LayoutAssistantWorkspace.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/assistant/layout/LayoutAssistantWorkspace.kt)、[LayoutAssistantPatch.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/assistant/layout/LayoutAssistantPatch.kt)、[LayoutAssistantWorkspaceTest.kt](https://github.com/SandyYuR/Zhongzhou-Goose/blob/d024eac8c86a571bcc755ed42c1330c662329f86/app/src/test/java/org/fcitx/fcitx5/android/ui/main/settings/assistant/layout/LayoutAssistantWorkspaceTest.kt) |

<a id="p15"></a>
### P15 普通键盘网格与对象行

- 文法与往返见 `LayoutJsonUtils.normalizeLayoutOwner / normalizeLayoutRows / expandLayoutRow / layoutRowToJson / foxyRowWidths`、`LayoutTransferValidation`、`LayoutDataManager`。对象行的 `totalWeight` 和键权重共同参与计算。
- 实际高度和命中见 `BaseKeyboard.resolveHeightPercents`、`BaseKeyboard.kt` 中的网格视图、`SplitRowLayoutPolicy`、`NumericLayoutResolver`。文本编辑网格单独见 [P11](#p11)。
- 结构编辑与预览拖动见 `KeyboardGridSettings`、`KeyboardGridOperations`、`KeyboardCanvasOverlay`、`KeyboardLayoutAdapter`、`TextKeyboardLayoutEditorActivity` 和 `KeyEditorForm`。收起输入法见 `HideKeyboardAction`。助手允许的操作、对象行权重校验和上限见 `LayoutAssistantPatch`。可复现检查见[验证记录](<verification.md>)。
- [内置 cc_grid_4](<configuration.md#cc-grid-4>) 的原始键位与动作见代码仓库 `app/src/main/assets/bundled/keyboard_layouts/TextKeyboardLayout.cc_grid_4.json`，安装与选择见 `BundledPresets`、`TextKeyboardLayoutProfileManagerActivity.showSwitchProfileDialog`。套装文件与布局助手的 `examples/` 分开打包。

## Web/editor source map

| 编号 | 事实 | 证据 |
| --- | --- | --- |
| <a id="e1"></a>E1 | 网页导入、草稿应用、归一化、分体/meta 与宏表单 | [app.js:3440-3962](../../../f5a-see-me/js/app.js#L3440-L3962)、[app.js:7183-7255](../../../f5a-see-me/js/app.js#L7183-L7255)、[app.js:7879-8038](../../../f5a-see-me/js/app.js#L7879-L8038)、[app.js:9213-9297](../../../f5a-see-me/js/app.js#L9213-L9297)、[app.js:9552-9581](../../../f5a-see-me/js/app.js#L9552-L9581) |
| <a id="e2"></a>E2 | 网页到手机 bridge、profile 保存、QR 和系统分享差异 | [ImeWebEditorBridgeServer.kt:302-319](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/webeditor/ImeWebEditorBridgeServer.kt#L302-L319)、[LayoutQrTransferCodec.kt:135-143](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/share/LayoutQrTransferCodec.kt#L135-L143)、[TextKeyboardLayoutEditorActivity.kt:4443-4524](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/settings/behavior/TextKeyboardLayoutEditorActivity.kt#L4443-L4524)、[ShareReceiveManager.kt:302-337](../../../fx-rime-only/app/src/main/java/org/fcitx/fcitx5/android/ui/main/ShareReceiveManager.kt#L302-L337) |
| <a id="e3"></a>E3 | 网页定向测试与 harness | [layout-parity.test.cjs](../../../f5a-see-me/tests/layout-parity.test.cjs)、[editor-parity.test.cjs](../../../f5a-see-me/tests/editor-parity.test.cjs)、[layout-ime-feedback.test.cjs](../../../f5a-see-me/tests/layout-ime-feedback.test.cjs)、[layout-swipe-workspace.test.cjs](../../../f5a-see-me/tests/layout-swipe-workspace.test.cjs)、[dom-app-harness.cjs](../../../f5a-see-me/tests/dom-app-harness.cjs#L265-L316) |
| <a id="e4"></a>E4 | 网页左右 T9 辅助栏的符号、配色、独立功能键与模拟音节 | [预览](https://github.com/SandyYuR/ZzG-see-me/blob/45e790be14fbeff3d724ff0af511bc8f4c99402a/js/app.js#L6140-L6173)、[编辑与保存](https://github.com/SandyYuR/ZzG-see-me/blob/45e790be14fbeff3d724ff0af511bc8f4c99402a/js/app.js#L7520-L7714)、[辅助栏测试](https://github.com/SandyYuR/ZzG-see-me/blob/45e790be14fbeff3d724ff0af511bc8f4c99402a/tests/aux-t9.test.cjs)、[顶层改名](https://github.com/SandyYuR/ZzG-see-me/blob/45e790be14fbeff3d724ff0af511bc8f4c99402a/js/app.js#L9719-L9730) |

## 覆盖矩阵

| 主题 | skill 落点 | 证据级别 |
| --- | --- | --- |
| 根结构/profile/命名 | [format.md](<format.md>)、[configuration.md](<configuration.md>) | 源码确认 |
| schema/layer/split/回退 | [format.md](<format.md#selection>)、[actions.md](<actions.md#layers>) | 源码确认 |
| 14 键型/默认宽度/字段 | [keys.md](<keys.md>) | 源码确认 |
| 宏/KeyRef/动作槽 | [actions.md](<actions.md>) | 源码确认；宏行为未设备实测 |
| 辅助栏/T9 与分体共享 owner | [format.md](<format.md#aux-bar>) | P13 的生产解析、绘制与回归源码已核对；本轮未运行 Android 测试或设备 |
| 应用内布局助手上下文/操作边界 | [configuration.md](<configuration.md#assistant-scope>) | P14、P15 与 LayoutAssistantWorkspaceTest |
| Android T9 与网页辅助栏预览差异 | [configuration.md](<configuration.md#aux-preview-differences>) | P13/E4 生产源码与测试源码已核对；网页预览不验收 Android T9 |
| 颜色/尺寸/合成态 | [keys.md](<keys.md>) | 源码确认；视觉未设备实测 |
| 网页导入/保存/激活 | [configuration.md](<configuration.md>) | 源码确认；真实浏览器未运行 |
| 普通键盘混排/对象行/跨格键 | [混排](<format.md#grid>)、[尺寸](<keys.md#sizes>)、[完整示例](<../examples/05-mixed-grid.json>) | [P15](#p15)，包含文件与助手权限的区别 |
| 编辑网格/特殊布局/ButtonsLayout | [special-layouts.md](<special-layouts.md>) | 源码确认；设备未运行 |
| 报错定位 | [troubleshooting.md](<troubleshooting.md>) | 源码日志模板 |
| 示例解析与结构校验 | [verification.md](<verification.md>)、[scripts/validate-examples.cjs](<../scripts/validate-examples.cjs>) | 6 份 JSON，00–04 另经网页函数检查，05 检查占格和权重。Android 复读由仓库 JVM 测试覆盖 |
