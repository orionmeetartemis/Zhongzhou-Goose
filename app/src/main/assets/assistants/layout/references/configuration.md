# 配置、导入与编辑器操作

本页描述实际文件与用户操作路径，语法依[结构](<format.md>)和[按键](<keys.md>)。来源：[P10](<sources.md#p10>)、[E1](<sources.md#e1>)、[E2](<sources.md#e2>)。

## 手机上的文件与 profile

权威目录是应用 `getExternalFilesDir(null)/config/`，常见形式为 `/storage/emulated/0/Android/data/<实际 applicationId>/files/config/`。不要硬编码另一个应用或正式/Debug 包的目录。Direct Boot 使用独立活动快照；不要把它当另一个用户 profile 去改。

| profile | 文件名 |
| --- | --- |
| default | TextKeyboardLayout.json |
| 其它，例如 工作 | TextKeyboardLayout.工作.json |

文件名例子是运行时命名规则。profile normalize 会 trim、合并空白，去路径/Windows 非法/控制字符和首尾点，default 大小写归一；新建用简单唯一名称。备份名含 `_backup_日期时间`，被 profile 枚举过滤；default 始终显示，即使文件不存在，不能用“出现在列表”证明文件有效。

手机“键盘”设置的“键盘布局自定义”组包含修改键盘定义、布局管理、数字键盘布局和在线编辑器等入口。管理器**选中名字供编辑**与**勾选启用**是两种操作；后者才更新活动 textKeyboardLayoutProfile 并刷新配置监听。精确打开某个 profile 编辑，不能据此认定已切换活动文件。

先区分整份文件和文件里的子布局：Rime 的方案 ID 可绑定套装，正常输入优先可用的绑定文件，未绑定或不可读时回全局选择。名称匹配的是文件内子布局，不等于按名称绑定文件。检查时确认引擎、工作目录和当前方案；数字、文本编辑应在同一当前套装内找目标。复制套装不代表切换方案选择，改名后核对原有绑定。

新 profile 完成后：保存目标文件 → 在布局管理中勾选启用 → 切回输入框 → 检查当前 Rime 方案命中 → 检查普通/分体及动作。外部文件替换也须确认写入的是目标 profile 和实际包目录；只写已授权位置。不要为了刷新清应用数据。

## 原生编辑器

编辑器保存会提交正在编辑的表单、校验 entries、捕获保存快照、尝试备份、序列化并原子写入。保存中继续编辑的内容仍可能未保存。遇到损坏原文件，编辑器可显示内置回退并保留警告，保存另有覆盖确认；看到预览不等于原文件正常。

备份通常保留最近 3 份，但备份异常只记日志，不承诺每次任意入口保存都一定备份成功。重要布局在覆盖前保留原件。草稿用于 Activity 重建恢复，并非保证永久自动保存；恢复草稿后仍须主动保存。

## 网页编辑器

官方页面：[ZzG-see-me](https://sandyyur.github.io/ZzG-see-me/)。本地实现是静态页面；离线编辑无需连接手机。参考本文的“网页”特指[已核对版本](<sources.md#baseline>)，线上部署版本可能不同。

1. 导入完整 JSON 会**替换**当前浏览器布局，不是合并。先下载要保留的当前文件。
2. 选择目标 base、方案/层和普通/分体编辑模式；新建时可复制来源，但复制后是独立内容。
3. 单键表单需要应用/保存才写入当前布局；JSON 面板还有独立草稿，需“应用”才替换已应用 state。
4. 下载/二维码/保存手机之前，若仍有 JSON 草稿，按界面守卫明确选应用草稿或使用已应用布局，不能假设编辑区文字已生效。
5. 文件下载固定名为 TextKeyboardLayout.json；profile 分享名不会自动进入下载文件名。要保留非默认 profile，传到手机时明确目标或按规则重命名。
6. 浏览器 localStorage 草稿只属于该 origin；正式备份应下载 JSON，不能只依赖浏览器缓存。

预览中的合成、Shift、横竖屏、分体开关和名义屏幕参数主要是显示状态；不自动改变 JSON 或手机偏好。网页不运行 librime、Android 输入事件、触摸和目标编辑器，不能替代手机检查。连接手机后可读主题/屏幕参数，也不等于已验证输入动作。

## 直连手机、二维码和系统分享

直连：手机在线编辑器入口启动会话 → 打开它提供的编辑地址 → 输入配对码 → 选择读取/保存的 profile → 保存。不要从未配对的公共页面猜 API 地址；按当前 UI 使用同一网络与手机服务。切换网页 profile 下拉框只是读取对应文件。

**网页保存成功只表示写入目标 profile，不会自动激活它。** bridge 的写链只做 profile 归一化、JSON 解析格式化、原子写入与监听刷新；不调用原生 validateEntries 和备份保存链。若写的是已经活动的 profile，监听可更新；若写其它 profile，仍需手机布局管理启用。

二维码是完整已应用布局的分片传输，不是键盘截图识别。导入原生编辑器后替换草稿，可能切换目标 profile；**仍须点保存才持久化**。系统分享接收则是另一条直接保存路径，不自动激活。导入前按严格规则检查整份文件（含名称、层、分体、辅助栏、合成态与宏），导出重读后对照全部 owner 的高度、候选筛选和普通／T9 辅助键，不能由预览断言无损。([E2](<sources.md#e2>))

<a id="differences"></a>
## 两端差异表

| 事项 | 手机实现 | 网页实现/作者应对 |
| --- | --- | --- |
| 注释/宽松 JSON | 一些布局入口删除 // 并 lenient；并非所有配置相同 | JSON.parse 严格；统一输出标准无注释 JSON |
| 整体导入检查 | 原生 entries 校验覆盖部分字段；未知 type 未全面拒绝 | normalize 检查对象/二维数组并归一化部分字段，不遍历证明宏可执行 |
| 字母长度 | 原生保存检查 UTF-16 长度 1 | 表单按 code point；选 BMP 单字符，短语用 text |
| 缺主/副字 | main 需 1 个非空白 UTF-16 单元；alt 可省略或为空 | 为兼容旧版表单可显式给一个副字，不给用户键擅自补动作 |
| MacroKey 缺 tap | 有效 sharedLetters 可用首字母点击；其它缺 tap 的宏会跳过 | 普通宏显式写有效动作，不用空文本占位 |
| aux size | 有限值夹至 5..95 | 导入有越界拒绝；新生成直接写合法值 |
| aux keys | 读取一维数组 | 可兼容首行二维输入；新生成用一维 |
| 旧 swipe | 按旧设置/结构线索迁移 | 歧义保留并要求选原方向，不能直接全改 |
| 未知字段/type | 可能保留、不消费，未知普通键型退 SpaceKey | 可保留但类型归一化会删不适用字段；diff 才能发现损失 |
| 保存 | 原生校验、快照、尝试备份、写盘 | bridge 写盘不等于原生校验；草稿/下载/直连各自不同 |
| 启用 | 由手机活动 profile 偏好决定 | 网页保存和读取 profile 均不负责启用 |

这些是源码确认的差异，不把两端的宽松交集当成推荐语法。设备上检查实际方案、键码和宏；未测时明确标注未测。

<a id="aux-preview-differences"></a>
## Android T9 与网页辅助栏预览

Android 当前运行契约见[辅助栏与 T9](<format.md#aux-bar>)：纵向辅助栏启用 `pin_last_key` 后，滚动区显示 T9 符号或引擎音节，底部单独显示 `aux_bar.t9.keys` 功能键。`ZzG-see-me` 当前实现仍按旧辅助栏预览语义处理该标记；在合成预览中，它把经过主键盘行数截断后的普通 `aux_bar.keys` 最后一个键固定在底部，并在上方显示固定的音节示例标签。它不读取实际音节，也没有 T9 符号、颜色和功能键的编辑界面或预览。网页所见不能验证 Android 的 T9 行为。([P13](<sources.md#p13>)、[E4](<sources.md#e4>))

网页的 `normalizeLayoutObject` 校验后返回原布局对象；辅助栏常规编辑只重写网页认识的配置字段并保留其它扩展字段。`aux_bar.t9` 因而可在网页归一化与普通辅助栏配置编辑中留在 JSON 里，但网页预览和表单不解释它。不要把字段保留推断为支持 T9 编辑或运行预览。([E4](<sources.md#e4>))

<a id="assistant-scope"></a>
## 应用内布局助手的上下文与操作范围

应用内助手每次绑定一个 profile、编辑条目和当前普通/分体目标。上下文提供当前 Rows、`entryKey`、layout/subMode、`variant`（`docked` 或 `split`）、方向、合成态、文本编辑状态、选中键、可用条目列表及高度元数据。分体目标的 `entryKey` 指向分体 Rows，`auxOwner` 则归一到与普通排列共用的 owner。辅助栏元数据只向模型提供 owner、`position`、`sizePercent`、`tabVisibleCount`、`pinLastKey`、普通 `auxKeys`，以及当前 owner 是否已有辅助栏配置（`auxConfig` 为 `null` 表示没有）；`auxKeys` 不含 T9 功能键。`auxConfig:null` 且 `auxBarDisabled:true` 表示显式禁用；否则本级无配置时可回退。`metadata.candidateFilterMode` 是本级有效筛选，`candidateFilterModeOverride` 是显式值或 null，`baseCandidateFilterMode` 是基础值。`{"type":"set_candidate_filter_mode","value":"stroke"}` 可独立修改，`pinyin` 指定拼音，操作值 null 表示删除覆盖而非写入磁盘 null。T9 内容仅参与本地指纹，不能据普通快捷键推断。([P14](<sources.md#p14>))

布局助手的其它操作是 `update_key`、`insert_key`、`delete_key`、`move_key`、`replace_row`、`insert_row`、`delete_row`、`replace_rows`、`set_height` 的横竖屏高度，以及面向辅助栏的 `set_aux_bar`、`set_aux_keys`、`insert_aux_key`、`delete_aux_key`。这四项作用在 owner 的 `aux_bar` 配置与普通 `aux_bar.keys`。`set_aux_bar` 可修改位置、尺寸、`tab_visible_count`、`pin_last_key`；`clear:true` 会连同普通键、T9 和专用配置一起移除整栏，单纯关闭 T9 用 `pinLastKey:false`。普通辅助键可整体替换、插入、删除。T9 的 `symbols`、颜色、`background_color_ref` 等引用和 `t9.keys` 功能键不在操作集内，宿主也不会从普通 `auxKeys` 推断它们；需要编辑这些内容时仍从布局编辑器打开原生辅助栏设置，先启用纵向辅助栏 T9 再使用符号、配色与功能键入口。宿主拒绝给子布局写入无配置的孤立 `aux_bar.keys`（那会改变回退语义），因此先 `set_aux_bar` 再改键。不能让布局助手写出超出当前宿主操作集的提案，也不能将模型未收到的 owner 状态当作已读取。([P14](<sources.md#p14>))

外部 AI 若获得用户提供的完整 JSON，可以按本 skill 生成标准 `aux_bar.t9` 内容；生成或修改文件本身不表示应用内助手已写入、预览、保存或启用该配置。文件是否生效仍须通过相应的编辑器/保存流程验证。
