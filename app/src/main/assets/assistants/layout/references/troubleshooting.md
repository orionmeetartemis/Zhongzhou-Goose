# 排错与修改边界

按顺序排查：实际包/目录 → 活动 profile → base/schema/层/形态 → JSON/键型 → 显示与动作 → 设备设置。不要先把整份用户布局替换成示例。

## 症状对照

| 症状 | 优先检查与修复 |
| --- | --- |
| 网页保存成功，手机仍旧键盘 | 保存的 profile 是否已在手机启用；仅网页切换 profile 不激活；检查写入实际包目录 |
| 原生预览正常但有损坏警告 | 可能展示内置回退；检查磁盘原文和 lastParseFailure，勿直接覆盖原文件 |
| 某 Rime 方案未命中 | 子布局应在 rime 内；实际 schema ID 优先显示名；若 ID 与旧名都存在，先看 ID 项 |
| 分体时用通用键盘而非方案普通键盘 | 按[分体优先顺序](<format.md#selection>)，base split 先于方案普通项；需要方案自己的 split |
| 横屏专用 Rows 不出现 | 当前没有 landscape/split_landscape 形态；用既有行与横屏高度/边距设置 |
| 按键消失 | type 缺失、MacroKey 缺 tap 且无有效 sharedLetters、StickyModifierKey.modifier 非法 |
| 拼错键型却出现空格 | 普通 createKeyDef 未知 type 回退 SpaceKey，逐字核对[14 键型](<keys.md>) |
| 键面显示问号但点击仍句点 | SymbolKey.label 仅外观；若要发送 question，用 MacroKey 的 Fcitx tap 或字面 text，明确两者语义 |
| displayText 不随 Shift | 显式非空覆盖按原样显示；删除覆盖恢复固有大小写 |
| displayText 映射写了空值但没有空白键面 | 空串命中后构造阶段回 main/label；真正空白可用静态 PlaceholderKey，而非误改输入 |
| 给 AlphabetKey 写 swipeUp 没动作 | 键型不消费该槽；转 MacroKey 且保留原 tap/标点 |
| 合成态仍执行外层键 | 覆盖可能缺必需字段而构造失败；写齐 composeOverride 的 type/动作/显示，不能当 patch |
| 空格挤没了 | 固定 weight 已用满或超 1；减少固定比例，给弹性键留余量 |
| 行高与单个键设置不同 | 同行取最大有效提示，再全行归一；总高是 __meta__ 而非 rowHeightPercent |
| 滑动方向反了/标签空 | 动作与标签独立；检查旧 swipe 原方向，别将网页预览方向当手机偏好 |
| 下载丢刚写的 JSON | JSON 面板草稿未应用；核对导出守卫选择和导出内容 |
| QR 导入后重进丢失 | 原生编辑器导入只更新草稿，仍需保存 |
| 分享后辅助栏没了 | 检查实际套装及 owner、`aux_bar:null`、有效位置和尺寸，分别对照普通 keys 与 t9.keys |
| 小写图标不切换 | 查 `keys.letter.lowercase.a` 等小写槽和同字母旧槽；显式 `iconSlot` 会固定图标，非空 `displayText` 可固定键面大小写 |
| 关闭辅助栏后仍按笔画筛选 | 看当前子布局与 base 的 `__meta__.candidate_filter_mode`；要覆盖成拼音用 `pinyin`，要继承删掉字段 |
| 宏键有图但不输入 | label 不是动作；检查 tap.macro、坏步骤日志、目标 App/插件可用性和授权 |
| 数字键显示正确但输出错 | NumPadKey.sym 与 label 独立，明确写 KP_*；Android 键码不是 keysym |
| 编辑网格整体退内置 | 检查每键 column、span、行数、重叠和支持类型；普通网页 Rows 预览不验证网格 |

## 真实错误与日志

以下是当前源码中的文本，动态布局名/行列/内容会替换占位；不是本次设备故障复现。原生保存行列从 1 起，某些解析日志 row/col 从 0 起。来源：[P1](<sources.md#p1>)、[E2](<sources.md#e2>)。

| 来源 | 原文/模板 | 意义 |
| --- | --- | --- |
| 原生保存 | 布局 "X" 没有任何行 | Rows 空，补有效行 |
| 原生保存 | 布局 "X" 第 1 行为空 | 不是合法可保存的空行占位 |
| 原生保存 | 布局 "X" 第 1 行第 1 个键缺少 type 字段 | 键必须是合法对象并指定类型 |
| 原生保存 | 布局 "X" 第 1 行第 1 个键 (AlphabetKey) 缺少 main 字段 | main 不得空白；alt 可省略或为空 |
| 原生保存 | 布局 "X" 第 1 行第 1 个键 (AlphabetKey) 的 main 字段必须是单个字符 | UTF-16 长度不为 1；文本用宏 |
| 原生保存 | 布局 "X" 第 1 行第 1 个键 (MacroKey) 缺少 tap 动作 | 缺 tap 且无有效 sharedLetters 时跳过键 |
| 原生保存 | weight 字段必须在 0.0 到 1.0 之间 | 该片段前有布局/行列/键型；不要写百分整数 |
| 手机宏日志 | Skipping invalid macro step: Missing step type | 坏步骤被丢弃，不表示整宏成功 |
| 手机宏日志 | Unknown step type: X | 手写解析器没有该步骤名 |
| 手机宏日志 | Invalid KeyRef: {...} | 缺有效引用字段/结构错误 |
| 手机宏日志 | Missing modifiers for shortcut / Missing key for shortcut | 快捷键结构不完整 |
| 手机键日志 | Skipping MacroKey without 'tap' action: label=... | 整键被跳过 |
| 手机键日志 | Skipping StickyModifierKey with invalid 'modifier': ... | modifier 只收 ctrl/shift/alt |
| 网页宏校验 | 步骤 1 的 Android 键码必须是整数 | Android 引用必须整数且落入 32 位范围 |
| 网页宏校验 | 按键 down/up 数量不匹配：... | 表单拒绝不平衡序列 |
| 网页 JSON 草稿 | JSON 错误：... | 浏览器 JSON.parse 或归一化失败；细节依浏览器版本 |

容错只是局部：非对象键可跳过、部分坏宏步骤可丢弃；把 macro 写成字符串、行写成对象、应为 primitive/object 的字段写错仍可能抛异常。不要承诺“坏配置一定安全回退”。网页成功导入/bridge 保存均不是所有字段已验证。

## 局部修改的影响范围

| 修改 | 可能牵动 |
| --- | --- |
| displayText / iconSlot / 颜色 | 外观、Shift 显示、主题适配；不自动改输入 |
| main / alt / MacroKey 各动作 | 输入/标点/手势；不要只检查键面 |
| weight | 同行弹性键宽度和分体几何 |
| rowHeightPercent | 整行最大值及所有行归一化 |
| splitAfter / 行首 splitRowDisabled | 断点、整行分体、中键复制；拖动键要再看整行 |
| rime.default / base split | 多个没有专用条目的方案 |
| rename schema / layer | 匹配优先级、切层目标、数字/编辑自动选择 |
| composeOverride | 整份覆盖态定义；缺字段不深度继承 |
| profile 文件整体替换 | 该文件内所有条目、辅助栏和元数据 |

修复后对照原文件，只保留必要 diff，逐个核对普通/分体、非合成/合成、目标/其它 schema。检查方法与本包实际验证结果见[验证记录](<verification.md>)。
