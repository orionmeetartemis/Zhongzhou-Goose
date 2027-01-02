# 特殊布局与关联配置

普通 Rows 语法见[结构](<format.md>)，键和宏见[按键](<keys.md>)及[动作](<actions.md>)。本页防止不同消费者被误当作同一种运行路径。

<a id="editing"></a>
## 文本编辑面板与网格

数字/文本编辑布局选择支持偏好 `@builtin`（内置）、空值自动、显式条目。数字名自动匹配包括数字/数字键盘/数字层/数字键/数字输入/123/1234/number/numbers/numeric/num/numpad/keypad/digits；编辑名包括 editor/texteditor/textedit/编辑/文本编辑/编辑键盘/文本编辑布局/编辑布局。匹配会规范全角 ASCII、大小写及非字母数字，优先当前 base 命名层，再独立条目，再其它 base 唯一匹配层；多个其它匹配不猜。命名匹配不是行为验证，显式设置更可控。([P11](<sources.md#p11>))

数字／文本编辑用途仍按当前方案有效套装解析。旧数字偏好 `@wanxiang-number` 已退役并规范为自动，不再有“万象专用数字盘”选择器；万象IME 套装自己的数字布局仍保留。需要新增用途条目时由原生「从模板新建布局…」创建当前套装草稿，助手不跨 entry 建立或绑定目标。

**数字盘**可以使用与主键盘相同的[显式网格](<format.md#grid>)。例如两行高的回车只写一个带 `rowSpan:2` 的 `ReturnKey`。普通辅助栏和 T9 功能键各用一维按键数组。

**常规文本编辑面板**使用二维行数组。外层数组下标决定 `row`，格子位置只写在行内各键上。这里的网格与 `type:"grid"` 区段分开处理，使用[编辑网格示例](<../examples/04-editing-grid.json>)。文本编辑面板支持普通 14 键型中的 12 种，排除 PlaceholderKey 和 StickyModifierKey。总计 1..32 行、≤512 键。任一键出现 `column`、`columnSpan` 或 `rowSpan`，整份就进入网格模式：

| 字段 | 约束 |
| --- | --- |
| column | 每键必填整数，0..127 |
| columnSpan | 缺省 1，整数 1..128，column+columnSpan≤128 |
| rowSpan | 缺省 1，整数 1..32，不得跨过声明的总行数 |

网格重叠、坏坐标、坏键或不支持键型拒绝整个自定义编辑布局；普通行模式可以跳过坏键。箭头没有显式 Repeat 时可从点击动作自动重复。编辑面板先用键型预设 Press/LongPress，再回退 keyJson.tap/longPress，不能把普通键盘的“非 MacroKey 忽略 tap”规则原样套过来。([P11](<sources.md#p11>))

示例单独提供 editor 条目，需在手机文本编辑布局偏好中选择相应目标或让自动规则命中。示例中“选择”键使用 `{"type":"edit","action":"toggleSelection"}` 切换面板的选择状态；“全选”用 selectAll，“复制”用 copy。键面标签不会替代动作。网格 column 不是普通键盘行的通用宽度，网页普通键盘预览不能证明网格已按 Android 面板排布。

## text_editor 旧触控板底部栏

根键 `text_editor` 用于 Foxy 触控板模式的专用底栏；这里的 Foxy 是中州鹅 UI 内的模式名，不是另一套 JSON 文法。栏高固定 50dp，使用普通行数组，读取默认普通排列，不按 schema/split 选择，也不套普通行高/合成态逻辑。空配置时显示的参考六键不是自动写回的数据。它被编辑布局自动检测排除，但仍可显式选择。不要把它当普通编辑网格的同义名字。([P11](<sources.md#p11>)、[E1](<sources.md#e1>))

<a id="buttons"></a>
## ButtonsLayout 工具栏和状态区

关联文件是应用 config 目录中的 ButtonsLayout.json，不是 TextKeyboardLayout 根对象里的一个布局。根为：

```json
{
  "kawaiiBarButtons":[{"id":"clipboard"},{"id":"emoji"}],
  "statusAreaButtons":[{"id":"theme"}],
  "toolbarToggleButton":{"id":"toolbar_toggle"},
  "hideKeyboardButton":{"id":"hide_keyboard"}
}
```

前两个数组是模型必需字段；后两个有默认。按钮字段为 id（必填）、icon、iconAscii、label、text、longPressAction、macroSteps。text 优先图标；iconAscii 仅语言键 ASCII 态使用。longPressAction 虽有模型声明，未发现生产消费者；不能承诺写它即可自定义长按。建议最多六个工具栏按钮是 UI 建议，不是 JSON 解析硬上限。([P12](<sources.md#p12>))

这里 macroSteps 是 Kotlin Serializable 步骤数组，**不是** `{"macro":[...]}`。KeyRef 带 type/code；app 与 layer 步骤名为 app_action/layer_switch，层 mode 是大写枚举。示例：

```json
{"id":"custom_copy","label":"复制","text":"复制","macroSteps":[{"type":"shortcut","modifiers":[{"type":"fcitx","code":"Ctrl_L"}],"key":{"type":"fcitx","code":"c"}}]}
```

| 语义 | 键盘 TextKeyboardLayout | ButtonsLayout |
| --- | --- | --- |
| 动作容器 | tap 等槽内 {macro:[...]} | 按钮 macroSteps:[...] |
| KeyRef | {fcitx:"c"} / {android:29} | {type:"fcitx",code:"c"} / {type:"android",code:29} |
| App 步骤 | {type:"app",id:"theme"} | {type:"app_action",id:"theme"} |
| 层步骤 | {type:"layer",mode:"back",target:""} | {type:"layer_switch",mode:"BACK",target:""} |
| 普通 tap 键路径 | BaseKeyboard/Fcitx 键输入 | CustomActionExecutor 映射有限 Android 子集 |
| 坏步骤 | 部分坏步骤丢弃并记日志 | typed read 可能整体失败回默认，不是逐步容错 |

工具栏非空 macroSteps 覆盖默认点击；null/空数组回到 id 默认行为。状态区 macroSteps 只要非 null 就当自定义，空数组仍是空宏。状态区按 id 去重，固定输入法选项自动补入。CustomActionExecutor 的键映射有限，例 Return 与 Enter 不能因另一条路径有效就认定相同；工具栏 edit 名称大小写也有差异。优先从对应编辑器生成，不直接搬键盘宏。([P12](<sources.md#p12>))

`kawaiiBarPosition` 留空或设为 null 时均分。整数 0–100 指定整组按钮在剩余横向空间中的位置，0 靠左，50 居中，100 靠右。文件夹由独立 `id` 和有序 `members` 构成，成员沿用按钮结构，只支持一层。首项提供封面。默认点按展开，`tapFirst:true` 时点按首项、长按展开。引用文件夹应使用其自身 ID。

<a id="popup-presets"></a>
## 弹出菜单配置

应用内通过「长按弹出菜单」选择配置、方案和普通或 Shift 状态，可搜索键名、短语和动作。编辑时点候选名称或图标更换内容，拖动或用上下按钮排序。图标只帮助识别候选，引用仍使用实际键名和稳定 ID。应用内布局助手可以查询已有菜单并提议绑定按键。创建菜单、修改候选和排序需在菜单编辑页保存。

`config/PopupPreset.json` 兼容 `{"g":["G","/"],"G":["g"]}`。也可按方案和 Shift 配置。下例需要当前工具栏存在 `common` 文件夹、已注册相应计算器 App。修改现有文件时保留其他键、方案和定义。

```json
{
  "type":"foxy.popup-profile",
  "schemas":{
    "default":{"tools":{"normal":[
      "G",
      {"type":"text","text":"固定短语","label":"词"},
      {"type":"app","command":"theme"},
      {"type":"app","command":"expand_toolbar"},
      {"type":"app","command":"expand_toolbar","container":"common"},
      {"type":"app","id":"js_app:js:xingzhi-calculator/xingzhi_calculator"},
      {"label":"复制","macro":[{"type":"edit","action":"selectAll"},{"type":"edit","action":"copy"}]}
    ],"shifted":["!","?"]}},
    "pinyin":{"tools":{"shifted":null}}
  }
}
```

- 查找顺序为当前方案对应状态、default 同状态。Shift 仍缺失时再找普通状态。显式 `null` 或 `[]` 清空该状态。旧大写键名单独保留。多套配置外包 `{"selected":"工作","profiles":{"工作":{"g":["G"]},"default":{"g":["/"]}}}`。
- 字符串沿用原有单字符按键和多字符上屏路径。`type:text` 直接提交，`label` 只影响显示。应用和 JS 动作用已核实的 ID。省略标签时可沿用工具栏图标。`expand_toolbar` 无参数展开状态区，指定 `container` 指向文件夹。`actions` 也可写组合步骤，插件授权规则见 [JS 手势](<actions.md#js-gestures>)。
- 带 `schemas` 的配置可定义 `keys`、`actions`、`macros`、`icons`。候选 `{"ref":"键名"}` 读取键的 `tap`，`{"action":"动作名"}` 引用单个动作，`{"macro":"宏名"}` 引用步骤数组。宏内允许动作名和直接步骤，禁止嵌套宏。菜单定义与布局定义各自解析。
- 布局助手按需查询 `popupProfiles`、`popupKeys`、`popupDefinitions`（如 `actions:copy`）、`toolbarProfiles`、`toolbarContainers`、`keyboardSettings`。设置项为 `gestures`、`theme`、`keyboardSize`、`fonts`、`voice`。布局提案仅绑定已存在的菜单或文件夹，详见[菜单引用](<actions.md#popup-keys>)。
