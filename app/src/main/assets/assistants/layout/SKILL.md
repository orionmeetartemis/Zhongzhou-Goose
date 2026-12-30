---
name: zhongzhou-goose-layout
description: Use when creating, editing, validating, configuring, or troubleshooting 中州鹅 (Zhongzhou Goose) keyboard layout JSON, profiles, Rime schema sublayouts, layers, split arrangements, key gestures, macros, or the ZzG-see-me web editor. Read the linked grammar before writing a layout.
---

# 中州鹅键盘布局

本 skill 帮助 AI 撰写、修改、配置和排查中州鹅布局。以手机端当前解析器与运行代码为行为依据，分别说明网页编辑器的校验与保存行为。源码基线、证据索引和覆盖表见[来源与核对记录](<references/sources.md>)。后续源码若有变化，先复核相关符号再更新规则。

## 开始工作

先定位目标：**应用/包 → profile 文件 → 顶层布局 → 方案或层 → 普通/分体排列 → 行与按键**。读取用户现有布局，确认要保留的部分；已有信息足够时直接做，不重复询问。无法确定方案 ID 时保留现有键，不凭显示名猜 ID。

必须阅读[文件结构与选择规则](<references/format.md>)和[键型与字段](<references/keys.md>)；涉及动作时再读[宏与手势](<references/actions.md>)。语法表只在参考文档维护，任务流程不另造一套规则。

| 任务 | 继续阅读 | 起点 |
| --- | --- | --- |
| 从零生成普通键盘 | [结构](<references/format.md>)、[按键](<references/keys.md>) | [四行 QWERTY 示例](<examples/01-qwerty.json>) |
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
3. 给每行写二维数组，给每键写真实 `type`。默认功能键依键型自带行为，普通 MacroKey 要写 `tap` 对象；有效 `sharedLetters` 共键可用默认点击。字段和值精确区分大小写。
4. 先决定输入语义：普通字母和控制键发送键事件；固定短语用宏 `text` 直接提交。显示文字不决定输入。
5. 检查宽度、行高、层的去向与返回路径。分体副本与普通排列独立；改其中一份不会自动同步另一份。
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

它也保存在[最小文件](<examples/00-minimal.json>)，可直接交给编辑器。新增方案专用条目放在 `rime` 内，使用实际方案 ID（优先）或方案名称；勿把预览名当作唯一键。`__meta__.candidate_filter_mode` 由当前布局或子布局持有，普通与分体共用，见[元数据](<references/format.md#selection>)。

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

中州鹅的布局根对象直接包含 `default`、`rime` 等布局条目。Foxy 的 `foxy.keyboard-layout`、`layouts/sections/keys/actions/macros/ref` 不是这里的根结构。中州鹅的 `ButtonsLayout` 使用另一种宏格式，详见[关联文件](<references/special-layouts.md#buttons>)。本 skill 同时用于外部 AI 与应用内布局助手。应用内助手随包加载本文件、结构、按键及动作参考；其他参考按需读取。语法规则仍以本 skill 为准；应用内受限变更协议由宿主的 `assistants/layout/system.md` 单独声明，不把它当作磁盘布局 JSON。外部 AI 没有应用会话时继续输出标准布局文件，不伪造宿主操作结果。应用内助手只提交宿主已有操作：它可独立改候选筛选方式，也可改辅助栏位置、尺寸、显示数量、`pin_last_key` 与普通 `aux_bar.keys`，T9 符号、配色与 `t9.keys` 仍须在原生辅助栏设置中修改，具体上下文与操作范围见[助手范围](<references/configuration.md#assistant-scope>)。
