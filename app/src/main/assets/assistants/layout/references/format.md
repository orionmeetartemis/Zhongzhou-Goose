# 文件文法与布局选择

本页维护唯一的根结构、命名与选择规则。键字段见[按键](<keys.md>)，动作见[宏](<actions.md>)。下文“实现”表示当前源码确认；“推荐”表示为跨手机和网页稳定使用而采用的写法。证据编号链接到[来源](<sources.md>)。

<a id="structure"></a>
## 标准文法

根是对象，每个顶层键是布局名。布局值可直接为排列数组，也可为对象。对象的 `default`（兼容空字符串键）保存普通排列，其他条目保存方案、层或分体。主键盘和数字盘的每份排列可混用数组行、对象行与显式网格。新写的键位使用完整对象。([P1](<sources.md#p1>)、[P2](<sources.md#p2>))

```text
Profile := { LayoutName: Entry, ... }
Entry   := Rows | {
  "default": Rows,
  "__meta__": Metadata?,
  "__variant__:split": Rows?,
  SchemaIdOrName: Rows | { "default": Rows, "__variant__:split": Rows?, "__meta__": Metadata? },
  "__layer__:名称": Rows | { "default": Rows, "__variant__:split": Rows?, "__meta__": Metadata? }
}
Rows    := [ Section, ... ]
Section := [ Key, ... ] | { "keys": [ Key, ... ], "totalWeight": Number? } | Grid
Grid    := { "type": "grid", "columns": Int, "rows": Int, "rowHeights": [ Number, ... ]?, "keys": [ GridKey, ... ] }
GridKey := Key 加 column、row 和可选的 columnSpan、rowSpan
```

上面的问号和 SchemaIdOrName 是文法说明，不能粘进 JSON。实际范例见[层与分体文件](<../examples/02-layers-split.json>)。只有需要元数据、方案或 split 时才把数组提升成对象，并把原数组放入 `default`；不要丢原有内容。

每个排列至少一个区段，每段至少一个键。新文件用 `default` 表示默认排列。顶层 `default` 是全局回退布局，`rime.default` 是 Rime 无专用条目时的普通排列。

<a id="grid"></a>
## 普通键盘网格与混排

按数组顺序从上到下排区段。每个 `grid` 都有独立的坐标原点，`keys` 是一维数组，每个键只写一次。即使只有一个网格，也要用数组包住它，例如 `{"rime":[{"type":"grid","columns":1,"rows":1,"keys":[{"type":"ReturnKey","column":0,"row":0}]}]}`。基础、方案、层与 `__variant__:split` 排列都可以混排。分体模式保留网格整体，若需要中央留缝，可在分体副本里预留空列。[混排文件](<../examples/05-mixed-grid.json>) · [内置大网格](<configuration.md#cc-grid-4>) · [源码依据](<sources.md#p15>)

| 位置 | 写法与校验 |
| --- | --- |
| 网格 | `"type":"grid"`，`columns` 为 1..128 的整数，`rows` 为 1..32 的整数，`keys` 含 1..512 个[支持的按键](<keys.md>) |
| 键的左上角 | `column` 向右、`row` 向下，均为从 0 开始的整数。结构页的行列编号从 1 开始 |
| 键的大小 | `columnSpan`、`rowSpan` 为正整数，分别是占用的列数和行数，缺省各为 1。兼容 `col`、`colSpan`，与长名并存时须相等。新文件使用长名 |
| 网格内部行高 | 省略 `rowHeights` 时等高显示。指定时数组长度等于 `rows`，元素为有限正数，例如 `[1,2]` 使第二行高度为第一行的两倍。[区段高度与行权重](<keys.md#sizes>) |

逐键检查 `column + columnSpan ≤ columns` 和 `row + rowSpan ≤ rows`。遍历每个键覆盖的矩形，任一格只能归一个键。要留空就省略该位置。要扩大点击区且动作完全相同，优先延长跨度。需要独立手势的无字键用 `MacroKey`、`"label":""` 与非空 `tap.macro`。静态占位用 `PlaceholderKey`。

示例的中间区段有 4 列 2 行。右侧回车从 `(3,0)` 跨两行，退格从 `(0,1)` 跨两列。`(1,0)` 留白但能发送 `a`，`(2,1)` 是空槽。坐标顺序为列、行。`gridColumns`、`gridRows`、`gridRowHeights` 和 `__layoutRowMetadata` 是内部展开字段，输出文件时用上表的区段结构。

### 从 Foxy 转换

1. 保留目标套装的布局名、方案、层和分体归属。提取 Foxy 的排列，按中州鹅根结构组织。可按下例将 `sections` 放在布局或子布局对象上，代替同级的 `default` 或空字符串键。`type:"rows"` 中的 `rows` 是普通行列表，`type:"grid"` 中的 `rows` 是行数。
2. 按键库逐项展开 `ref`、覆盖和条件分支，写成中州鹅的 `type`、显示字段和[动作槽](<actions.md#slots>)。缺 `type` 的引用仅有 [`rime.KP_Enter` 兼容写法](<actions.md#js-gestures>)。只按 `ascii_mode` 切换的布局，可在已确认英文模式标签为 `abc` 时把两份排列分别写入 `rime.default` 和 `rime.abc`。按方案实际匹配顺序核对两层，分别检查字母键事件和直接上屏文本。
3. 编辑器保存时将 `sections` 展开为混排数组。核对顺序、坐标、跨度、行高、原始权重和动作。若方案 ID 恰好为 `sections`，将该子布局写作 `"sections":{"default":[…]}` 来明确其归属。校验配置时使用[原生编辑器](<configuration.md#structure-editor>)，旧版网页的普通行预览无法验证这份结构。

```json
{
  "rime": {
    "sections": [
      {"type":"rows", "rows":[[{"type":"SpaceKey"}]]},
      {"type":"grid", "columns":2, "rows":2, "keys":[
        {"type":"AlphabetKey", "main":"a", "column":0, "row":0},
        {"type":"BackspaceKey", "column":0, "row":1},
        {"type":"ReturnKey", "column":1, "row":0, "rowSpan":2}
      ]}
    ]
  }
}
```

## 编码、注释和重复定义

推荐：UTF-8 无 BOM、标准 JSON、双引号、有限数字、真正的布尔值，结尾一个换行；LF 和常规 JSON 空白即可。字符串内换行写 `\n`，双引号和反斜线必须转义。十六进制颜色/keysym 必须加引号，例如 `"0xffe9"`，不能写 JSON 数字 `0xffe9`。

网页用 `JSON.parse`，手机部分加载入口先移除 `//` 注释并用 lenient parser；这些不是 JSON5 承诺，块注释、尾逗号、非法字段类型均不应生成。([P1](<sources.md#p1>)、[E1](<sources.md#e1>))

同一对象内不重复任何成员名；同一数组中重复放键则是两个独立键位。对象解析后按成员名存储，重复信息可能已经丢失，不能靠编辑器的“重复名称”检查保证发现原文重复项。既有未知字段应保留，但“往返保留”不代表运行时会消费该字段。不要自行往根对象加 `author`、`type` 或 `version` 等无此格式依据的标记。([P1](<sources.md#p1>)、[E1](<sources.md#e1>))

## 名称与条目身份

| 身份 | 磁盘位置或含义 |
| --- | --- |
| profile | 整份布局文件，由手机偏好选择；不是根 JSON 的一个字段 |
| 顶层布局 | 通常以输入法 uniqueName 命中，例如 `rime`；也可作为显式跳转的独立条目 |
| 方案子布局 | 例如 `rime.luna_pinyin`，新增时取真实 schema ID；既有按显示名存储的键继续保留 |
| 层 | 当前文件内 `rime["__layer__:数字"]`，通过 layer 动作跳转，不是 Rime schema |
| split | 该子布局内 `__variant__:split`，与它自己的 `default` 同级 |
| 编辑器 entryKey | 内部选择标识，例如 `rime:luna_pinyin:__variant__:split`；不能把它直接平铺成根 JSON 键 |

新增或重命名时，方案子布局可手填或从已启用方案中选 ID（优先）或实际名称，如 `fx_t9` 或 `九键`。两者是可匹配的不同键，不是别名同步写入。已有名称键继续用原键；ID 与名称都有可用行时先取 ID。改名须一并检查指向原对象的宏（含合成态、辅助键和 T9）、`displayText` 映射、分体行及全部元数据。遇同级重名或同一映射两键值冲突先停止，不覆盖。

共享布局、输入法布局、子布局及 `__layer__:` 后的自定义名称不得为空、带首尾空白、控制字符、冒号、斜杠、反斜杠或以 `__` 开头；保留 `default`、`@builtin`、`@wanxiang-number`、`constructor`、`prototype`、`.`、`..`。顶层回退 `default`、普通排列 `default`（旧式 `""` 二选一）、`__meta__`、`__layer__:名称`、`__variant__:split` 是结构，不能挪作用户名称、重复嵌套或任意拆分。旧磁盘解析可保留未知变体，严格传输不接受，不要批量删改原文件。([P1](<sources.md#p1>))

<a id="selection"></a>
## 选择与回退顺序

这些链分别在不同条件下运行，不应拼成“所有对象逐层深度合并”。选中一份 Rows 后，不会继承未写的按键或把其它 Rows 补到尾部。分体和普通 Rows 是独立数组。([P2](<sources.md#p2>)、[P3](<sources.md#p3>))

| 场景 | 实现顺序 |
| --- | --- |
| 普通文本键盘 | 显式 forced 层先处理；否则密码模式走专用链；否则输入法 uniqueName 对应条目（仅该键不存在时再试 displayName）→ 全局 `default` → 内置键盘 |
| 当前方案候选 | 从输入法信息取 schemaId → subMode.label → subMode.name；trim、去空、去重；仅选择可提供当前排列行的候选 |
| 普通排列 Docked | 可用方案普通项 → 基础布局 `default`/空字符串键；不主动选择 split |
| 分体排列 Split | 可用方案的 split → 基础布局的 split → 方案普通项 → 基础布局普通项 |
| 密码默认链 | 当前 uniqueName → displayName → rime → default → keyboard-us，去重后只取各条目的普通默认 Rows，跳过只有占位键的结果，最终内置 QWERTY；不按当前 schema 挑子布局 |
| 数字布局偏好 | `@builtin` 强制内置；显式目标有效则使用；空或无效走自动：当前 base 命名数字层 → 独立数字条目 → 其它 base 下唯一匹配层 → 内置 |
| 文本编辑布局偏好 | 同样支持 `@builtin`、显式、自动；自动优先当前 base 编辑层 → 独立编辑条目 → 其它 base 唯一匹配层；详见[特殊布局](<special-layouts.md#editing>) |

基础 split 优先于方案普通项：如果给默认配置了一套 split，而某方案只有普通排列，分体时会选默认 split。这是有意的选择规则，不是编辑器丢了方案。坏的 split 值不当作可用排列，但“空数组存在”也不等于一个完整可用键盘；生成时必须补齐有效行与按键。

当前运行形态仅 **Docked / Split**。横屏不另选 `landscape` 或 `split_landscape` 行集合；横屏高度使用元数据。分体 JSON 不负责开启全局自动分体设置。([P3](<sources.md#p3>))

<a id="metadata"></a>
## 元数据

元数据放在**布局或子布局对象本身**的 `__meta__`；不要放进行数组、单键或 split 变体对象中期待生效。普通和 split 共用所属子布局的设置。辅助栏解析还会考虑当前方案的元数据及回退来源，不能只凭选中的 Rows 推断配置。具体字段存在性见下文。([P2](<sources.md#p2>)、[P3](<sources.md#p3>)、[P13](<sources.md#p13>))

键盘默认使用全局高度。以下元数据只是已有的可选覆盖，布局编辑器更多菜单的「布局专用键盘高度」可管理，不要求每份布局另设高度。高度 owner 与候选筛选归属一致，**可只含元数据或分体排列，不要求自己提供普通行**：

| 条件（按顺序） | 高度元数据来源 |
| --- | --- |
| 强制目标能解析出普通 Rows | 指定子布局 → 所属 base；强制顶层则按当前方案元数据 owner → 该顶层 base |
| 启用密码默认布局，且没有命中的强制目标 | 按 uniqueName → displayName → rime → default → keyboard-us，取第一个可解析普通排列的基础对象高度，不按当前 schema 挑子布局 |
| 普通当前输入法 | 按 ID → 标签 → 名称找首个存在的子对象（可无行），取该 owner → 当前 base |
| 上一行没有覆盖、当前 base 也不能提供普通行 | 再取全局 `default` 布局中匹配 owner → 该 base 的高度 |

任何已选来源最终没有覆盖时，窗口采用全局键盘高度偏好；有普通行但无覆盖的当前 base 不借另一个 `default` 布局的覆盖。分体变体数组本身不提供窗口高度。同一对象内，横屏先取 `keyboard_height_percent_landscape`，缺省再取自己的 `keyboard_height_percent`，**然后**才检查父对象；因此父横屏60、子仅竖屏40时，子横屏是40，不是60。复制应保留这条有效解析顺序，不把父横屏字段逐项补进副本，也不冻结全局偏好。([P2](<sources.md#p2>))

| 字段 | 规范值 | 行为 |
| --- | --- | --- |
| candidate_filter_mode | `pinyin` / `stroke` | 拼音或笔画筛选；子布局缺省继承 base，base 缺省拼音。独立于 `aux_bar` 及 T9 |
| keyboard_height_percent | 整数 10..90 | 该布局键盘总高度覆盖；不是行高 |
| keyboard_height_percent_landscape | 整数 10..90 | 横屏优先；缺省回普通高度，再随布局/全局偏好回退 |
| aux_bar.position | top / bottom / left / right / above_preedit | 辅助选择栏位置；省略或未知位置不构造有效配置 |
| aux_bar.size_percent | 数字 5..95 | 前四种位置需要；手机对有限值夹紧至范围，网页导入拒绝越界；above_preedit 不用此尺寸 |
| aux_bar.tab_visible_count | 数字 3..9 | 纵向音节/T9 符号区可见项数，缺省 6.5；手机有限值夹紧至范围 |
| aux_bar.pin_last_key | 布尔，缺省 false | left/right 的 T9 模式开关；保存沿用此字段名 |
| aux_bar.keys | 一维按键对象数组 | 普通辅助键，使用键型/宏文法；与 T9 功能键独立 |
| aux_bar.t9 | 对象，可省略 | T9 独立符号、颜色及功能键，见下文 |

候选筛选单独按 ID → 标签 → 名称取首个存在的子布局（包括仅有元数据的子布局），不要求能提供行。该对象没有筛选字段就查 base，不继续试后面的别名。显式 null 或非法值按拼音处理；要继承请省略字段，不要写 null。强制层看层自身再回 base。只有筛选设置而没有自定义行也可保存，例如 `{"rime":{"九键":{"__meta__":{"candidate_filter_mode":"stroke"}}}}`；保留这类对象，不用空行占位。

推荐完整片段：

```json
{"__meta__":{"keyboard_height_percent":35,"keyboard_height_percent_landscape":45,"aux_bar":{"position":"above_preedit","keys":[{"type":"MacroKey","label":"复制","tap":{"macro":[{"type":"edit","action":"copy"}]}}]}}}
```

只有这段元数据不能单独当完整布局文件。网页可兼容某些二维 keys 输入，新生成始终使用一维以匹配手机读取。其它导入/保存差异见[配置说明](<configuration.md#differences>)。

<a id="aux-bar"></a>
## 辅助栏与 T9

辅助栏属于一个布局或子布局 owner，普通与 split 共用该 owner 的 `__meta__.aux_bar`。缺少 `aux_bar` 时继续查找更泛的回退来源；字符串 `"inherit"` 没有特殊语义，不会阻止回退。显式 `"aux_bar":null` 与对象 `{"position":"none"}` 都阻止该 owner 之后更泛来源，前面已命中的更具体配置仍优先。编辑保存分别保留 null 与 none 对象（包括对象里的未知扩展及未启用 T9 内容），不因未构造可见辅助栏就省略禁用标记。原生“无”选项在子 owner 保存为 null；顶层则删除配置、省略字段，顶层仍可能回退其他来源，不把这项操作等同显式禁用。有效配置整份读取，不与另一份辅助栏逐字段合并。([P13](<sources.md#p13>))

`pin_last_key:true` 只在 left/right 启用 T9。T9 的符号列表和引擎音节共用上部滚动区，底部按 `t9.keys` 顺序显示独立功能键。普通 `aux_bar.keys` 继续独立保存，启用 T9 不会迁移它们；关闭 T9 后恢复普通辅助栏路径。top/bottom/above_preedit 继续使用普通辅助键，保留的 T9 字段在这些位置不启用。([P13](<sources.md#p13>))

普通纵向辅助栏在没有指定高度时等分可用高度。若部分按键指定 `rowHeightPercent`，其余按键平分剩余高度，再整体归一。

应用内布局助手可写同一 owner 的 `position`、`size_percent`、`tab_visible_count`、`pin_last_key`（`set_aux_bar`）与普通 `aux_bar.keys`（`set_aux_keys`、`insert_aux_key`、`delete_aux_key`），不能写 `t9` 的符号、颜色与功能键；它不会从普通 `auxKeys` 推断或迁移 T9 内容。没有配置的 owner 需先建配置再改键，否则键不会保存。详见[助手范围](<configuration.md#assistant-scope>)。

| t9 内字段 | 规范值与行为 |
| --- | --- |
| symbols | 字符串数组，每项一个完整符号，可多字符、可重复；读取时 trim 并去空项；缺省使用内置符号，显式 `[]` 保持空列表 |
| keys | 一维按键对象数组，使用普通键型及动作槽规则；缺省/`[]` 无功能键，保留各键独立颜色和手势 |
| background_color / text_color / shadow_color | JSON 32 位有符号整数或 null；缺省/null 跟随主题，0 表示显式透明；字符串 `"#FF336699"`、数字字符串和浮点数不作为这些字段的静态色 |
| background_color_ref / text_color_ref / shadow_color_ref | 非空字符串，支持 `theme:字段名` 或 Android Monet 资源名；引用优先，失败回对应静态色，再回主题 |

`t9` 缺省或无效时使用默认内容，不从 `aux_bar.keys` 取替代值。默认符号依序为 `，`、`。`、`？`、`！`、`、`、`；`、`：`、`……`、`——`、`“”`、`（）`。T9 区域三种颜色作用于符号/音节列表，底部功能键继续使用各键的 camelCase 颜色及 Monet 字段。颜色引用可用值见[颜色规则](<keys.md#appearance>)。([P13](<sources.md#p13>))

`tab_visible_count` 控制滚动区项目高度，原生滑块按 0.5 步进；6.5 表示六项加半项。T9 项目不足时保持原行高并靠上，多余项目继续滚动；五类笔画控件保持五槽。每个 T9 功能键的 `rowHeightPercent` 按整栏高度计算，未设置时取主键盘最后一个物理行的高度。末段为网格时取 `rowHeights` 分配后的最后一行。末行高度低于 1% 时按 `100% / 主键盘物理总行数` 回退。功能键总高度超过半栏时按比例缩小。([P13](<sources.md#p13>))

下面是单个 owner 的元数据片段，仍须放入完整布局对象。

```json
{"__meta__":{"aux_bar":{"position":"left","size_percent":15,"tab_visible_count":6.5,"pin_last_key":true,"t9":{"symbols":["，","……","“”"],"background_color":null,"text_color_ref":"theme:keyTextColor","keys":[{"type":"BackspaceKey","rowHeightPercent":20}]}}}}
```
