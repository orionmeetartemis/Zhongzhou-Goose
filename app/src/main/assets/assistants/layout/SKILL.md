---
name: zhongzhou-goose-layout
description: Use when creating, editing, validating, configuring, or troubleshooting 中州鹅 (Zhongzhou Goose) keyboard layout JSON, mixed row/grid sections, spanning keys, Foxy layout conversions, profiles, Rime schema sublayouts, layers, split arrangements, key gestures, macros, or the ZzG-see-me web editor. Read the linked grammar before writing a layout.
---

# 中州鹅键盘布局

本 skill 帮助 AI 撰写、修改、配置和排查中州鹅布局。以手机端当前解析器与运行代码为行为依据，分别说明网页编辑器的校验与保存行为。源码基线、证据索引和覆盖表见[来源与核对记录](<references/sources.md>)。后续源码若有变化，先复核相关符号再更新规则。

## 开始工作

先定位目标：**应用/包 → profile 文件 → 顶层布局 → 方案或层 → 普通/分体排列 → 行与按键**。读取用户现有布局，确认要保留的部分；已有信息足够时直接做，不重复询问。无法确定方案 ID 时保留现有键，不凭显示名猜 ID。

必须阅读[文件结构与选择规则](<references/format.md>)和[键型与字段](<references/keys.md>)；涉及动作时再读[宏与手势](<references/actions.md>)。语法表只在参考文档维护，任务流程不另造一套规则。

| 任务 | 继续阅读 | 起点 |
| --- | --- | --- |
| 从零生成普通键盘 | [结构](<references/format.md>)、[按键](<references/keys.md>) | [四行 QWERTY 示例](<examples/01-qwerty.json>) |
| 创建网格、跨格键或转换 Foxy 布局 | [混排文法与转换](<references/format.md#grid>)、[三种尺寸规则](<references/keys.md#sizes>)、[结构页](<references/configuration.md#structure-editor>) | [数组行、网格与对象行混排示例](<examples/05-mixed-grid.json>) |
| 查看或修改内置 `cc_grid_4` | [套装结构与启用方法](<references/configuration.md#cc-grid-4>)、[宏与手势](<references/actions.md#slots>) | 先核对手机当前套装。注音和英文主键盘各有 194 键，大键之间的无字键也有独立动作 |
| 加方案专用键盘、数字层、分体排列 | [选择顺序](<references/format.md#selection>)、[层动作](<references/actions.md#layers>) | [方案/层/分体示例](<examples/02-layers-split.json>) |
| 改显示、颜色、宽高、合成态 | [显示与尺寸](<references/keys.md#appearance>)、[合成态](<references/keys.md#compose>) | [键型与手势示例](<examples/03-key-features.json>) |
| 改辅助栏、T9 符号与功能键 | [Android 辅助栏契约](<references/format.md#aux-bar>)、[网页预览差异](<references/configuration.md#aux-preview-differences>)、[助手范围](<references/configuration.md#assistant-scope>) | 网页可编辑纵向 T9，真实方案音节须在手机上核对 |
| 改点击、上下滑、长按、快捷键 | [动作语法与支持范围](<references/actions.md>) | 同上；先检查键型是否消费该槽 |
| 让手势调用计算器等 JS 工具 | [JS App 调用](<references/actions.md#js-gestures>) | 从当前插件清单确定完整绑定，再改动作和方向标签 |
| 让长按菜单混排字符、短语、动作或工具图标 | [菜单引用](<references/actions.md#popup-keys>) | [弹出配置和工具栏文件夹](<references/special-layouts.md#popup-presets>)，先核实当前配置与目标 ID |
| 导入、导出、保存与启用 | [配置与编辑器](<references/configuration.md>) | 先区分草稿、文件、活动 profile |
| 编辑面板、旧触控板底栏、工具栏 | [特殊布局及关联文件](<references/special-layouts.md>) | [编辑网格示例](<examples/04-editing-grid.json>) |
| 布局不生效、键消失、动作错位 | [排错](<references/troubleshooting.md>) | 先检查目标和选择链，再看语法 |

## 新建一份布局

1. 选择新 profile 或在现有 profile 内新增条目。profile 是一整份文件，方案与层是文件内部结构；不要混用。手机已有用途模板：添加布局菜单 →「从模板新建布局…」可新建 `数字`、`editor`、`text_editor` 草稿，详见[原生流程](<references/configuration.md>)。应用内助手应主动引导用户在此创建并切到目标后再请求修改，不能提交新建或跨 entry 操作。
2. 从完整示例复制，再按请求改。最小示例只证明文件结构；生产字母键盘通常需要完整字母、删除、空格、回车及必要切层入口。
3. 主键盘和数字盘按从上到下的顺序写区段。普通数组行按比例设宽，对象行按份数分配，跨行或跨列用 `type:"grid"` 和带坐标的 `keys`。常规文本编辑面板沿用[行数组网格](<references/special-layouts.md#editing>)。给每键写真实 `type`。普通 MacroKey 要写 `tap` 对象，有效 `sharedLetters` 共键可用默认点击。字段和值精确区分大小写。
4. 先决定输入语义：普通字母和控制键发送键事件；固定短语用宏 `text` 直接提交。显示文字不决定输入。
5. 检查宽度、行高、层的去向与返回路径。逐格核对网格边界、重叠、预留空槽和可点击的无字键。分体副本与普通排列独立，分别核对。
6. 输出完整、无注释的标准 JSON，使用 UTF-8。不要在 JSON 内放省略号、说明或 Markdown 围栏。
7. 按[配置流程](<references/configuration.md>)保存并启用，记录实际验证范围。

最小完整文件（教学用途，一行四键）：

```json
{
  "default": [[
    {"type":"AlphabetKey","main":"a","alt":"1","weight":0.25},
    {"type":"BackspaceKey","weight":0.25},
    {"type":"SpaceKey","weight":0.25},
    {"type":"ReturnKey","weight":0.25}
  ]]
}
```

它也保存在[最小文件](<examples/00-minimal.json>)，可直接交给编辑器。新增方案专用条目放在 `rime` 内，使用实际方案 ID（优先）或方案名称；勿把预览名当作唯一键。`__meta__.candidate_filter_mode` 由当前布局或子布局持有，普通与分体共用，见[元数据](<references/format.md#metadata>)。

## 修改现有布局

1. 读全目标对象和相关引用；保留其它 profile、布局、方案、未知字段及元数据。不要用完整示例覆盖用户原文件。
2. 根据当前手机实际命中的条目改键。显示名、内部冒号 entryKey、磁盘嵌套结构各有用途，不能互相替换。
3. 只改请求涉及的字段。改 `displayText`/颜色通常只改外观；改 `main`/动作会改输入；改 `weight` 会影响同一行弹性键；改行首标记会影响整行；改 `rime.default` 会影响没有专用条目的方案。
4. `composeOverride` 是一份重新解析的键定义，仅缺省 `type` 才沿用外层类型。修改时写齐覆盖态需要的输入与动作，不能当普通 patch。
5. 迁移旧 `swipe` 前确认原方向。新写法使用物理方向槽；保留动作与标签的配对，避免凭主题副标签位置猜方向。
6. 对比修改前后：键数、行序、目标条目、普通/分体、合成前后、其它 schema 均须符合预期。保存前保留可恢复原件；不擅自改变手机设置或部署到设备。

## 验证与交付

至少完成：严格 JSON 解析、目标层级检查、支持键型/动作检查、尺寸和往返差异检查。若有网页源码，可用本 skill 的[示例检查器](<scripts/validate-examples.cjs>)调用真实编辑器函数；用法及每项检查的边界见[验证记录](<references/verification.md>)。它不会启动浏览器或写手机。

能解析、网页能导入、手机文件保存成功、profile 已启用、Rime 实际收到预期事件，是不同的结论。只有对应证据才能声称该项通过。交付时说明目标文件/条目、具体改动、验证结果和未测部分；设备可用时再验证上下滑、长按、合成态和横竖屏。

## 避免跨格式误用

中州鹅的布局根对象直接包含 `default`、`rime` 等布局条目。手机兼容排列中的 Foxy 风格 `sections`。转换整份 Foxy 文件时先提取目标排列，再展开键库引用、条件和动作，按[混排规则](<references/format.md#grid>)输出。中州鹅的 `ButtonsLayout` 使用另一种宏格式，详见[关联文件](<references/special-layouts.md#buttons>)。

外部 AI 生成完整文件。应用内布局助手随包加载本文件、结构、按键及动作参考，按 `assistants/layout/system.md` 提交当前条目的受限操作。每个显式网格在助手中计一行，每行最多 64 键。已有对象行可调整键的正数或 `"auto"` 权重。新建网格、调整跨度或行总权重、编辑 `cc_grid_4` 的两份主键盘请用原生编辑器。候选筛选和普通辅助栏可独立编辑，T9 符号、配色与 `t9.keys` 在原生辅助栏设置中修改。详见[助手范围](<references/configuration.md#assistant-scope>)。

在顶部预览或「键盘结构」中长按网格键拖到目标行，所占各行的邻键默认横向让位，保留跨度，行尾不会自动换行。大键之间的手势小键也能独立拖动、参与让位和作为插入目标。横向越界后仍可单击同一网格的任意键修改键面和动作，包括越界键。长按可继续拖动，也可以撤销。红框消失后才能保存。拖动的键超出底边时松手取消。只想交换两枚键时，勾选右上角 `⋮` 中的「网格拖动时交换按键」。详见[网格重排](<references/configuration.md#structure-editor>)。
