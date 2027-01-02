# EVO 独立维护以来的演进

当前面板与设置说明核对至 EVO `bfab14dd` 和 librime-evo-lua `a763b84e`。移植官方方案时按实际加载的版本检查接口及行为。[EVO 开发分支](https://github.com/amzxyz/librime-evo/commits/dev/)

| 变更线索 | 当前行为与审查入口 |
| --- | --- |
| `032224a1`、`3d98bf39`、`6ee3031e`、`6586a930` | 直辅和后置辅助码使用独立资源。确认当前段消耗后置筛选，弱辅码遇到可独立解码的后缀要比较普通读法及消费范围。 |
| `701e7907`、`78c8cdf9`、`9954b7e7` | 原生 Rewrite 用同一个编译资源支持滤镜和 Lua 精确查找。具名资源下的 Prism、Aux、Rewrite 各自编译，变量绑定也参与资源校验。 |
| `0f155fec`、`5da9ba9a`、`c74cde42` | 部署可报告各方案结果并预热只读资源。方案可声明任意受支持值类型的运行时设置。普通开关、设置菜单和值读取各有入口。 |
| `a13db5e1`、`3c2b1e41`、`4de162e6`、`fc28d8a4` | Prism 严格收录可用拼写，音节可独立反查。共键由原码区间及细分图支持，前端维护交互。简拼兜底和整词缩略分别用 `weak`、`abbrev`。 |
| `070712e2`、`566f05a8`、`30c799b0`、`94d68b62`、`eb8ed729` | 字符集过滤系统单字入口，剪枝约束共键分支，表库使用紧凑布局。长句复用多条路径和已有评分，后续输入仍可改变前文路径。 |
| `898ec5c9`、`66a96983` | 自动学习和手排分别存储。同步合并保留删除和手排修订，兼顾多会话写入。词源内的手排首选进入普通模型路径搜索。 |
| `e1504fb9`、`79ea4268` | 数字小键盘与已有 recognizer 模式按处理器顺序路由。光标前文可辅助标点、字母、数字规则。 |
| `24b119b7`、`cd7fb929`、`6b641c05`、`f704ba0d`、`b9ebe6cb` | 独立英文和混合词由词典类型和 `word_sources` 接入，英文词源检查确认记号、补全、学习与空格。原码跨度与预编辑、上屏文本分别处理。 |
| `35400d87`、`494552b1`、`eab6b401` | [面板](panel.md)分离编码、提示和候选，支持多值复写、三行展开与独立表情库。 |
| `de4aaf91`、`bfab14dd` | [设置](configuration.md)按 `visible_if` 联动，逐字辅可启用出简让全。 |
| `905bf1d1`、`caa6a39` | 组件采用当前注册名。常规内核的语言模型按当前 DLM 插件接口工作。临时神经组句实验已回退，维护资料以常规内核为准。 |

## RimeInn 工作流入口

Rime 维护与日志归入[排查](diagnosis.md)，组件归入[引擎](gears.md)，方案和词典归入[配置](configuration.md)，转写归入[拼写](spelling.md)，Lua 归入[绑定与生命周期](lua.md)，Plum 和小狼毫分别归入[安装](plum.md)及[Windows](weasel.md)。涉及 EVO 词源排序、同步与部署扩展时，依照当前实现和下表迁移。

## 迁移时先定位改动层

| 旧方案或旧讨论中的写法 | 当前入口 |
| --- | --- |
| `r10n_translator`、`fluency_editor` | `script_translator`、`fluid_editor`。查 `src/rime/gear/gears_module.cc`。 |
| 顶层补充包和分散的 Prism、Aux 定义 | 使用方案中的 `build/$名称`、所属词典的 `prism` 和辅助资源的 `aux`。核对每个翻译器及反查绑定。 |
| 旧文档的 `weak`、`abbrev` | 以 `src/rime/algo/calculus.cc` 的当前映射为准。详见[拼写](spelling.md)。 |
| 旧 `learning_mode` 或 `user_manual_order` | `user_dict_mode` 和 Editor 原生候选编辑。同步使用当前五字段快照。 |
| 旧 `switcher/save_options` | 普通开关按方案记忆，主动选择用 `select_switch`，另有独立的 `runtime_settings`。 |
| 提示拼到预编辑、用候选模拟只读消息 | 改用[面板](panel.md)的 `set_tip` 或原生 `output: tips`。可选词使用 `aux_menu` 或 `set_aux_candidates`。 |
| `simplifier`、Lua 批量字面替换 | 可用原生 `rewriter` 配置并编译数据，Lua 需要查询时共享 `RewriteLookup`。 |
| `punctuator/contextual_punctuation` | 在符号处理之前插入 `contextual_code`，规则写在独立命名空间。 |
| `mixed_english` 内嵌词源、持久开启的英文 Lua | 新方案用 `translator/word_sources` 与顶层词源配置，独立方案用 `english_translator`。 |
| 五音节固定窗口、前端推导 Prism 产物 | 组句复用仍有竞争的路径。资源解析、设置和编码选择都用内核的当前结果。 |

改动会影响候选时，各保留一个正例和反例，回放普通完整词、同码手排、纠错和只消费部分输入的选词。共享键盘看原码区间、是否支持二次筛选、退格和回改。性能结论同时保留真实候选及逐键延迟。
