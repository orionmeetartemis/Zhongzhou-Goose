# 宏、手势与层切换

本页只维护 TextKeyboardLayout 的动作格式。工具栏/状态区 macroSteps 另见[关联文件](<special-layouts.md#buttons>)，两种线格式不能互抄。依据：[P1](<sources.md#p1>)、[P4](<sources.md#p4>)、[P6](<sources.md#p6>)。

## 动作与键事件

动作槽必须是对象 `{"macro":[步骤,...]}`。不存在 Foxy 的 action/ref、commit 别名、repeat/times/delay 通用字段或命名宏库；不要凭其它项目经验添加。

```json
{"type":"MacroKey","label":"复制","tap":{"macro":[{"type":"shortcut","modifiers":[{"fcitx":"Ctrl_L"}],"key":{"fcitx":"c"}}]}}
```

`tap` 键事件让输入法处理；`text` 直接提交文本、绕过 Rime 的组合/标点转换。要让方案接收字母，使用 AlphabetKey 或宏 tap 的 fcitx 引用；要固定上屏短语，使用 text。修改 label/displayText/iconSlot 均不会自动修改输入。

## 八种步骤

| type | 规范字段 | 说明 |
| --- | --- | --- |
| tap | keys：非空 KeyRef 数组 | 按下并释放各键，不是 text |
| down | keys：非空数组 | 保持按下；新宏通常使用 shortcut 避免遗漏释放 |
| up | keys：非空数组 | 释放对应按键 |
| text | text：非空字符串 | 直接提交字面文本，可含 JSON 转义的换行 |
| edit | action：copy/cut/paste/selectAll/undo/redo | 编辑器操作，不一定由每个目标应用支持 |
| app | id：有效动作 ID | 当前 App 功能，未知 ID 不会变成任意命令执行 |
| layer | mode：to/osl/back；to 的 target 可显式为空，osl 的 target 必须非空 | 同一 profile 的布局/层；空 target/to 清除强制覆盖，不是切整个 profile |
| shortcut | modifiers：非空 KeyRef 数组；key：一个 KeyRef | 修饰键按序按下，主键敲击，修饰逆序释放 |

实现兼容但新配置不依赖：text 缺省为空、edit 缺省 copy、app 缺省 theme；layer 未识别 mode 按 to；shortcut 可用单个 modifier 对象代替 modifiers。edit 运行时会 lowercase，接受 selectall/select_all；推荐统一写编辑器输出的 selectAll。文本编辑面板还单独拦截 `toggleSelection` / `toggle_selection` 来切换选择状态并点亮对应键；这两个值只用于该面板，不是普通键盘通用执行器的编辑动作。参见[编辑面板](<special-layouts.md#editing>)和 [P11](<sources.md#p11>)。

KeyRef 二选一：`{"fcitx":"Left"}` 或 `{"android":21}`。Fcitx 名字使用已确认 X11/Rime 键名：a、1、space、Return、BackSpace、Tab、Escape、Left、Right、Up、Down、Home、End、Delete、Page_Up、Page_Down 等，区分大小写。Android 写整数 KEYCODE，不写 Left 或 KEYCODE_DPAD_LEFT 字符串。两个字段同时存在时手机优先 fcitx；非整数 android 文本可被旧兼容转为 Fcitx 名；这种混写容易掩盖错误，禁止新生成。

shortcut 的 Fcitx 修饰名：Ctrl_L/R、Alt_L/R、Shift_L/R、Meta_L/R、Super_L/R、Hyper_L/R、Mode_switch、ISO_Level3_Shift、ISO_Level5_Shift。其中 /R 表示相应后缀替换，不是字面名字。StickyModifierKey 的小写 ctrl 不是合法 Ctrl_L 引用。主键单个字母规范化为小写，实际快捷键由宿主处理。

转换 Foxy 的字母上划大写时，使用 `MacroKey` 保留点击事件，并让 `swipeUp` 明确发送 Shift 加字母。`AlphabetKey` 只处理内置的备选字符手势，直接追加 `swipeUp` 会丢失该动作。

```json
{
  "type": "MacroKey",
  "label": "q",
  "tap": {"macro":[{"type":"tap", "keys":[{"fcitx":"q"}]}]},
  "swipeUp": {"macro":[{"type":"shortcut", "modifiers":[{"fcitx":"Shift_L"}], "key":{"fcitx":"q"}}]}
}
```

要固定上屏 `Q`，可把 `swipeUp.macro` 数组里的快捷键步骤换成 `{"type":"text","text":"Q"}`。

手机宏执行按序检查输入会话；普通 down/up/tap 后有固定 50ms 间隔。不要凭这一点添加未支持的 delay 步骤。shortcut 有 finally 释放；成功 down-only 宏可跨宏保持按下，取消/失败及会话结束另有释放控制，不能声称“一切宏结束都释放所有键”。网页表单按 down/up 数量做平衡检查，不能证明先后顺序正确。([P7](<sources.md#p7>))

<a id="slots"></a>
## 普通键盘的动作槽支持矩阵

字段能被通用 parser 读取，不等于对应键型会消费它。

| 键型 | 自定义 tap | swipeUp/Down | 自定义长按宏 | 备注 |
| --- | --- | --- | --- | --- |
| MacroKey | 普通宏必须；有效 sharedLetters 共键可省略 | 支持 | 支持 | 标签分别配置；长按宏候选可与 popup 共存 |
| StickyModifierKey | 不支持 | 支持 | 支持 | 内置点击负责锁存修饰 |
| CapsKey/LayoutSwitchKey/SymbolKey/ReturnKey/BackspaceKey | 不支持 | 支持 | 不替换预设长按 | 要全自定义点击/长按，改 MacroKey 并明确保留原动作 |
| SpaceKey | 不支持 | 不走这套双槽 | 不替换预设 | 专用旧 swipe，受空格光标滑动设置影响 |
| AlphabetKey | 不支持 | 不消费双槽 | 不替换预设 | main 点击、alt 传统滑动与 popup |
| CommaKey/LanguageKey/NumPadKey/MiniSpaceKey | 不支持 | 不消费双槽 | 不替换预设 | 使用内置行为 |
| PlaceholderKey | 不支持 | 不支持 | 不支持 | 只占位/装饰 |

要给普通字母独立配置上下滑宏，可换成 MacroKey，把原主字母写入 tap；还要保留所需标点/长按动作。不能只往 AlphabetKey 加 swipeUp 然后宣称有效。

新配置在支持键型上写 swipeUp/swipeDown，与 swipeUpLabel/swipeDownLabel 一一对应。它们是物理方向，覆盖旧全局符号滑动方向/禁用设置。缺某方向就没有该方向宏，标签也不创建动作。

旧 swipe 的兼容必须分端理解：手机按用户旧方向设置迁移；没有设置上下文时，结合现有方向字段线索，无法判上时结构默认下。若动作组已有任一方向动作，旧动作不补另一个方向；标签组同理，两个组独立。MacroKey 的旧标签是 altLabel，其它支持键型用 swipeLabel。SpaceKey 不参与此通用迁移。网页遇到歧义会保留旧字段并要求选择原方向；不要批量猜测。([P1](<sources.md#p1>)、[E1](<sources.md#e1>))

MacroKey 空 tap 对象可构造，但没有有效动作时不应期待触发输入；网页按键表单可能补为空文本宏，宏编辑表单则会拒绝空文本。新示例均写真实非空动作。

## 粘滞修饰

`{"type":"StickyModifierKey","modifier":"ctrl","label":"Ctrl"}` 单次有效点击抬手才切换 latched；滑动/长按/取消不提前锁存。下一次可消费普通按键消费一次修饰；恰好单步、单个 Fcitx Tap 的宏可按普通键消费，多步/text/shortcut/down/up 不按此规则消费。不要用 down-only 模拟这种 UI 状态。([P7](<sources.md#p7>))

<a id="layers"></a>
## 层与返回路径

`mode:to` 持续切到目标；`osl` 为一次性层，下一次可消费动作后返回；`back` 回到上一持续层并清理一次性层。`{"type":"layer","mode":"to","target":""}` 是有意清除强制覆盖、回到正常默认链的合法步骤，不能当作缺少目标拒绝。要切往具体层时，从当前文件中确认实际存在的目标。运行时空 osl 不改变层；新配置的 osl 必须提供非空、实际有效的目标，不用空值表达返回。纯层动作和空宏不会消费 OSL。

本 base 下建议目标写 `__layer__:数字`，磁盘存 `rime["__layer__:数字"]`；也可写内部完整条目键 `rime:__layer__:数字`。跨 base 完整目标仍可能先在当前 base 解析同名子项，避免冲突命名。target 不能指向 profile 文件名或 split 排列 entryKey。要回正常默认链，可用 back 或明确的空 target/to；不要误跳到另一个 schema。

TO 的 Symbol、Emoji、Kaomoji 是内置选择窗口特殊目标，OSL 不走同样的窗口切换。其他名称应实际存在，LayoutSwitchKey.subLabel 还包含内置切换惯例；制作自定义层优先显式 layer 宏并在目标层放返回键。([P2](<sources.md#p2>)、[P8](<sources.md#p8>))

## App 动作 ID

常用精确 ID：undo、redo、cursor_move、floating_toggle、hide_keyboard、split_keyboard、key_alt_labels_toggle（切换「显示按键副标签」）、clipboard、emoji、voice_input、theme_toggle、random_theme、language_switch、theme、icon_theme、input_method_options、switch_input_method、rime_schema_menu、reload_config、virtual_keyboard、one_handed_keyboard、edit_text_keyboard_layout、text_keyboard_layout_file_select、text_keyboard_layout_profiles、ai_assistant、js_tools。

用 `{"type":"app","id":"emoji"}` 直接打开表情面板，工具栏图标槽为 `toolbar.emoji`。`settings_symbol` 打开符号与表情设置。网页表单若尚未列出该动作，可在手机宏编辑器中添加。

布局文件和手机宏编辑器用 `{"type":"app","id":"hide_keyboard"}` 收起输入法。可直接参考[混排示例](<../examples/05-mixed-grid.json>)末行的「收起」键。工具栏仍使用固定收起入口。应用内布局助手的新增动作清单尚未包含此 ID，已有动作应原样保留。

设置入口：browse_user_data_dir、settings_global_options、settings_input_methods、settings_candidates_window、settings_clipboard、settings_symbol、settings_input_stats、settings_js_plugins、settings_scheme_updates、settings_data_backup、settings_advanced、settings_developer、settings_about、settings_license、edit_fontset。more 是历史兼容 ID，不能据此推导新的任意命令。动态 JS App 动作必须从当前编辑器/插件读取稳定 pluginId/appId，编码为 `js_app:js:<pluginId>/<appId>`，不编造下标或把显示名称当 ID。只使用当前上下文明确列出的 App 动作；纯语音来源不自动等同于 App 动作，插件/App 缺失时不回退到另一个工具。插件来源或源码改变后重新取上下文和确认，旧提案不能据旧 ID 或旧授权继续应用；是否可用和网络/模型授权以手机为准。([P9](<sources.md#p9>))

示例 `{"type":"app","id":"clipboard"}` 是宏步骤，仍需包在某动作的 macro 数组里。不要把工具栏专用扩展 ID 自动当作键盘宏已支持动作。

<a id="popup-keys"></a>
## 长按菜单与工具栏入口

普通键盘可给可交互按键指定 `longPress.popupKey`。先确认当前弹出配置里有对应键名，逐字保留大小写。例子中的 `tools` 需要事先存在。

```json
{"type":"AlphabetKey","main":"g","alt":"=","longPress":{"popupKey":"tools"}}
```

这个字段替代该键原来的长按动作和连发，保留点击。要恢复原行为，移除该引用。一个 `longPress` 只能包含 `popupKey` 或宏中的一种。占位键和文本编辑网格不可用。不要在按键上写 `popup` 数组。普通字母跟随键名时可直接改 [PopupPreset](<special-layouts.md#popup-presets>) 中的 `g`，无需给每个键都加引用。

应用内布局助手先请求 `{"type":"popupKeys"}` 或 `{"type":"toolbarContainers"}`，再加 `name` 精确查询。绑定菜单用 `update_key` 的 `set.longPress`。直接打开已有文件夹用其 `actionId`，例如 `{"swipeUp":{"macro":[{"type":"app","id":"toolbar_folder:common"}]}}` 仅适用于支持上下滑的键且 `common` 存在时。展开状态区用 `id:"more"`。工具栏配置、菜单内容和键盘设置只读。目标缺失时让用户先在相应编辑器创建或选择已有目标，避免猜测 ID。

<a id="js-gestures"></a>
## JS 工具与键盘手势

先查手机当前有效的 `jsAppActions` 或编辑器的 JS 工具列表。应用内助手可按需查询 `plugins`、`pluginApps`、`pluginServices`、`pluginHostCapabilities`，具体格式见宿主协议。选 `pluginApps` 条目的完整 `id`。`pluginId` 已含 `js:`，不要重复拼前缀。服务 ID、插件名称和权限名都不能当作 App ID。外部生成布局时用用户提供的实际清单，缺少目标时说明所需 ID。

例如已确认手机上有 `js:xingzhi-calculator` 的 `xingzhi_calculator` 时，保留回车点击，上滑全选并调用计算器。新建键可用下面的完整对象。更新现有键只改 `swipeUp` 与 `swipeUpLabel`，保留其他字段。

```json
{"type":"ReturnKey","swipeUpLabel":"计算","swipeUp":{"macro":[{"type":"edit","action":"selectAll"},{"type":"app","id":"js_app:js:xingzhi-calculator/xingzhi_calculator"}]}}
```

紧邻 JS App 前的 `selectAll` 由宿主在目标、会话和所需授权通过后执行。只处理当前选区时省去全选。JS 工具异步运行，宜放在宏末尾。是否直接替换或弹出预览由工具和设置决定。更换插件后重新核对声明、来源及权限。

手机还能导入下列 Foxy 键片段。布局 AI 提案与编辑器新建动作统一用上面的标准槽、`macro` 和完整 ID。

```json
{"ref":"rime.KP_Enter","override":{"swipe":{"up":{"label":"计算","actions":[{"type":"app","command":"select_all"},{"type":"app","command":"js.xingzhi_calculator","popup":false}]}}}}
```

- `swipe.up`、`swipe.down` 映射到 `swipeUp`、`swipeDown`，内部 `label` 迁到对应方向标签，显式字段优先。只有这个回车 `ref` 在省略 `type` 时合并 `override`，顶层同名字段优先。
- `actions` 对应 `macro`，`select_all` 精确映射为 `edit/selectAll`。`js.<appId>` 只在该 App ID 唯一时可用。缺失或重名时改用当前清单中的精确绑定。`popup:false` 无法代替授权或强制静默执行。
- 反例包括 `command:"selectAll"`、以显示名作 `id`、用 `js.<pluginId>` 代替 App 命令、将整份 Foxy 根结构粘贴进 profile。网页往返优先使用标准字段。
