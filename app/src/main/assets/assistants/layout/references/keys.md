# 键型与字段权威表

本页依据手机 `parseKeyJson/createKeyDef` 与预设行为；网页表单更严格的要求单独标明。来源：[P1](<sources.md#p1>)、[P4](<sources.md#p4>)、[E1](<sources.md#e1>)。本文的“必填”是建议生成并能经原生编辑器保存的规范要求，不表示所有读取入口都会拒绝省略项。

## 支持的 14 种 type

类型名区分大小写。普通行的未知类型可能回退为 SpaceKey，缺少 type 的键可能被跳过。显式网格校验要求使用下表中的键型。默认权重一列适用于普通数组行。

| type | 规范必填/可选专属字段 | 默认 weight | 实际行为 |
| --- | --- | --- | --- |
| AlphabetKey | main：非空白 1 个 UTF-16 单元；alt 可省略或为空，最长 1 单元；可选 displayText | 0.1 | 点击 main、滑动已配置的 alt，均发键事件；多字文本改用宏 |
| CapsKey | 可选物理双向滑动宏和标签 | 0.15 | 点击切临时大写，长按/双击锁定；不是任意 tap 容器 |
| LayoutSwitchKey | label 非空；subLabel 是目标字符串 | 0.15 | 内置切层/窗口，长按有符号/数字菜单；空 subLabel 有内置默认行为 |
| CommaKey | 无专属必填字段 | 0.1 | 固定逗号，带表情入口 |
| LanguageKey | 无专属必填字段 | 0.1 | 切 Rime 中英/ASCII，长按方案菜单 |
| SpaceKey | 可选 label、旧 swipe/swipeLabel | 0（弹性） | 空格、专用长按/滑动路径；label 非空白才覆盖显示 |
| SymbolKey | label 非空；可选物理双向滑动宏和标签 | 0.1 | **点击发标准句点**；label 仅键面，不是提交任意符号的方法 |
| ReturnKey | 可选物理双向滑动宏和标签 | 0.15 | 回车或编辑器动作 |
| BackspaceKey | 可选物理双向滑动宏和标签 | 0.15 | BackSpace，内置重复删除 |
| NumPadKey | label；推荐显式 sym | 0.1 | sym 决定 keysym，带 NumLock；不能从自定义键面猜输入 |
| MiniSpaceKey | 无专属必填字段 | 0.15 | 发送小空格键 |
| PlaceholderKey | 可选 main、alt、transparent | 0.1 | 静态装饰/占位，无输入、手势和 popup |
| StickyModifierKey | modifier：严格小写 ctrl/shift/alt；可选 label、双划和长按宏 | 0.1 | 点击锁存一次修饰状态；不消费自定义 tap |
| MacroKey | 普通键写非空 label 和有效 tap，显式网格中有非空 tap.macro 的键可写 `"label":""`；可选 displayText、sharedLetters、双划和长按 | 0.1 | 按相应槽执行宏；缺 tap 且无有效共键成员会被跳过 |

网页表单以 Unicode code point 计数，原生保存以 UTF-16 长度计数。不要将 emoji/非 BMP 字符用作 AlphabetKey.main/alt 的单字符。用 MacroKey 的 `text` 宏步骤输出完整文本。

## 全量字段与适用范围

| 字段 | 规范值与用途 |
| --- | --- |
| type | 上表 14 个字符串之一 |
| main / alt | AlphabetKey 实际输入/备选输入；PlaceholderKey 静态显示。非通用提交字段 |
| displayText | AlphabetKey/MacroKey 显示字符串，或方案 ID／名称→字符串对象；不改动作 |
| sharedLetters | MacroKey 共键成员，1..4 个互不重复的 ASCII 字母字符串，按 trim 和转小写后校验；缺 tap 时点击首字母，空标签可用成员拼接 |
| label | MacroKey、StickyModifierKey、SpaceKey、LayoutSwitchKey、SymbolKey、NumPadKey 的键面，语义依键型 |
| subLabel | LayoutSwitchKey 目标；不是所有按键的通用副标签 |
| modifier | 仅 StickyModifierKey：ctrl/shift/alt；错值使该键被跳过 |
| sym | NumPadKey keysym：推荐 KP_0..KP_9、KP_Add、KP_Subtract、KP_Multiply、KP_Divide、KP_Decimal、KP_Enter；可用命名 keysym/整数/数字字符串 |
| altLabel | MacroKey 旧滑动标签；新写法用明确方向字段 |
| swipeLabel | 支持键型的旧滑动标签；SpaceKey 专用旧槽继续用它 |
| swipeUpLabel / swipeDownLabel | 物理上下方向标签，不自动创建动作 |
| longPressLabel | MacroKey 的长按宏候选/预览文字 |
| tap / swipeUp / swipeDown / swipe / longPress | 动作对象；按[支持矩阵](<actions.md#slots>)使用 |
| ref / override | 手机兼容导入时，仅省略 `type` 且 `ref` 为 `rime.KP_Enter` 才转换为 `ReturnKey` 并合并 `override`。详见 [JS 手势](<actions.md#js-gestures>) |
| weight | 数组行取 0..1，省略或 null 使用键型默认。对象行取正数或 `"auto"`，省略按 1 份。网格由跨度设宽 |
| column / row / columnSpan / rowSpan | 主键盘和数字盘的[显式网格](<format.md#grid>)使用区段内坐标与跨度。文本编辑网格用[数组下标](<special-layouts.md#editing>)确定行号 |
| rowHeightPercent | 键上填写 1..100，可小数。在同一个普通行或显式网格中取最大有效值作为整个区段的高度提示 |
| splitAfter | 布尔；分体在该键之后断开，同一行最后有效标记胜出 |
| splitRowDisabled | 布尔；只写行首，分体时该行保持连接 |
| transparent | PlaceholderKey 布尔；省略/true 透明，false 绘制键底/边距，依旧不能点击 |
| iconSlot | 非空主题图标槽名；覆盖该键图标，不改动作，也不接受任意文件路径 |
| composeOverride | 合成态独立键定义，见[覆盖规则](#compose) |
| independentColor | 仅 composeOverride 内有效，布尔，缺省 false |
| textColor / altTextColor / backgroundColor / shadowColor | 静态主字/副字/键底/阴影颜色；副字颜色只对实际有相应副标签的键型有效 |
| activeBackgroundColor / activeTextColor | 点亮态颜色，主要用于粘滞修饰状态 |
| 上述 6 色名 + Monet | 例如 backgroundColorMonet；字符串引用，优先解析引用再回静态值 |

数值新生成直接写 JSON number，布尔写 true/false；虽然手机可把部分数字字符串、空字符串、字符串 null 视为数值缺省，不应依赖这些兼容形式。颜色 null/缺省沿主题；不要把所有普通字符串字段都设为 null 来清空，清除显示覆盖优先删除字段。

<a id="appearance"></a>
## 显示、图标、颜色与尺寸

`displayText` 对象取值顺序为 schemaId → subMode.label → subMode.name → default → 空字符串键。前面的值是空字符串也算命中映射，随后键构造将空串视作未设置，回到 main/label，不再继续查后面的映射。显式非空值按原样显示并保留大小写和空白；省略时恢复键型固有 Shift/Caps 显示。不要把它当 Rime 输入映射。([P1](<sources.md#p1>))

静态颜色接受加引号的 `#RGB`、`#ARGB`、`#RRGGBB`、`#AARRGGBB`、`0xAARRGGBB` 或十进制整数/字符串；六位补不透明 alpha，不接受任意 CSS 颜色名。建议使用 `"#FF336699"`。([P5](<sources.md#p5>))

这套 camelCase 颜色字段用于按键，包括 `aux_bar.keys` 和 `aux_bar.t9.keys`。T9 符号/音节列表另用 snake_case 的三种颜色及 `_ref` 字段，静态色只读取 JSON 32 位整数；写法见[辅助栏](<format.md#aux-bar>)。([P13](<sources.md#p13>))

Monet 后缀字段同时容纳两种引用：`theme:字段名` 读取当前主题；其他非空字符串按 Android 系统颜色资源名解析，如 `system_accent1_500`。引用解析失败回该角色静态色，再按外观默认主题处理。theme 引用不限于 Android 12；系统资源是否存在由设备决定。([P5](<sources.md#p5>))

可用 theme 字段名：backgroundColor、barColor、keyboardColor、keyBackgroundColor、keyTextColor、keyAltTextColor、keyIconColor、candidateTextColor、candidateLabelColor、candidateCommentColor、altKeyBackgroundColor、altKeyTextColor、altKeyIconColor、accentKeyBackgroundColor、accentKeyTextColor、accentKeyIconColor、keyPressHighlightColor、keyShadowColor、popupBackgroundColor、popupTextColor、spaceBarColor、spaceKeyTextColor、spaceKeyIconColor、dividerColor、clipboardEntryColor、genericActiveBackgroundColor、genericActiveForegroundColor。前缀和大小写必须准确；不支持 CSS var()/算式。独立主键副字、普通／功能／强调图标、空格文字／图标 token 经主题的 resolved 回退读取；它们是颜色引用，不是字体或图标素材路径。

`iconSlot` 应复制编辑器槽选择器中的真实值，例如 `keys.capslock.none`。它不是 SVG、图片 URL、键底文件或行为字段。小写 a…z 的槽是 `keys.letter.lowercase.a` … `keys.letter.lowercase.z`，大写 A…Z 沿用 `keys.letter.a` … `keys.letter.z`；槽名后缀始终是小写。小写图标未配置时回退同字母旧槽，不批量替换旧槽或自定义槽。

自动匹配时以当前可见字母为准，字母与输入码需相符；要随 Shift/Caps 变化，通常不写 `iconSlot`，也不要用固定 `displayText` 锁定键面。显式 `iconSlot` 固定图标，不会自动换大小写；合成态需要单独指定。字母键底素材由外观主题按可见标签解析，不把主题图片写进布局。交换位置、复制或导出要连同键本身的标签、槽、宏和 `composeOverride` 一起保留。

<a id="sizes"></a>
### 宽度和高度

**数组行**宽度以整行为 1。正 weight 固定占相应比例，所有 weight≤0 的键平分 `max(1−固定比例之和,0)`；正数不会自动归一化。推荐每行固定比例≤1，并给弹性键留下空间。要 10% 写 0.1，不写 10。省略 BackspaceKey.weight 仍是 0.15，省略 SpaceKey.weight 才是弹性。分体另有缩放，不用它掩盖普通宽度超配。([P6](<sources.md#p6>))

**对象行**用 `keys` 和可选的 `totalWeight` 分配份数。固定 `weight` 必须是有限正数，可大于 1。缺省键每个计 1 份，包括空格。全部固定时，宽度为各键份数除以实际合计。有 `"auto"` 时必须指定大于固定合计的有限 `totalWeight`。每个自动键分得 `(totalWeight − 固定合计) / 自动键数` 份，再除以 `totalWeight` 得到宽度。例见[混排文件](<../examples/05-mixed-grid.json>)末行，缺省、`2`、`"auto"` 在总计 10 份时分别占 10%、20%、70%。保存时保留原单位。兼容的行级 `width`（0..1）和 `height`（正数）可随对象行保存，实际排版使用上述权重和下方的区段高度。

**显式网格**中每键宽度为 `columnSpan / columns`，高度为覆盖的 `rowHeights` 之和占该网格总份数的比例。省略 `rowHeights` 时各行等高。跨格键在整块矩形内共用同一套动作。

**区段高度**取各键 `rowHeightPercent` 的最大有效值。未指定的区段按物理行数分配剩余高度，普通行计 1，网格计 `rows`。显式高度合计达到或超过 100 时，未指定区段可为零高。最后把所有区段归一到 100%，网格再按内部行高分配。示例的三个区段都省略此字段时，高度占比为 25%、50%、25%。键盘窗口总高度默认跟随全局设置，可通过[元数据](<format.md#metadata>)覆盖。

相对行高示例：原有四行等高，新增数字行，要求高度为字母行的 72.5%。五行分别用 `72.5, 100, 100, 100, 100`，实际归一化后约占 `15.34%, 21.16%, 21.16%, 21.16%, 21.16%`。只写数字行 `72.5` 而其余行缺省时，数字行会占整盘的 72.5%。若原底栏较矮，先算出原各行实际比例，按目标字母行乘 0.725 推出新行，统一按最高行缩放到 100，保留原比例。再次编辑前先检查数字行是否存在，避免重复插入。

普通行的分体标记仅用于按键顺序排列的行。splitAfter 放在非末尾键；多标记以最后一个为准，末键标记不能形成有效断点时回自动。splitRowDisabled 放在行首；其优先让该行不拆分并禁用中键复制。若行首键畸形被跳过，解析器仍把原行首标记传给首个成功解析的键。移动/复制行首键要保留行语义；普通单键复制不应意外带走行设置。([P1](<sources.md#p1>)、[P6](<sources.md#p6>))

<a id="compose"></a>
## 合成态覆盖

合成态按 preedit 或候选非空判断。`composeOverride` 在外层键的位置上重新构造另一份显示/动作定义，**不逐字段继承**；只在它省略 type 时补入外层 type。例：外层 MacroKey 里只写覆盖 label，会因覆盖缺 tap 而无法构造。需明确写齐覆盖态动作。

`weight`、`rowHeightPercent`、网格坐标与跨度及更深 composeOverride 不参与覆盖态尺寸构造；助手不接受嵌套覆盖。改 `composeOverride` 时保留原态的 `iconSlot`、`sharedLetters`、`displayText` 各方案映射、完整宏步骤和手势；勿只写本次变化字段。键位尺寸和排列保持外层，写在覆盖内的 split 标记也不会重新排版。independentColor=false（缺省）跟外层颜色；true 使用覆盖色。PlaceholderKey 自身保持静态显示/无动作语义，不用于制作交互合成键。([P1](<sources.md#p1>)、[P6](<sources.md#p6>))

```json
{"type":"MacroKey","label":"a","tap":{"macro":[{"type":"tap","keys":[{"fcitx":"a"}]}]},"composeOverride":{"type":"MacroKey","label":"选1","tap":{"macro":[{"type":"tap","keys":[{"fcitx":"1"}]}]},"independentColor":true,"backgroundColor":"#FF336699"}}
```

这只是单键对象；放进目标 Rows 才是文件。实际示例见[键型与手势文件](<../examples/03-key-features.json>)。
