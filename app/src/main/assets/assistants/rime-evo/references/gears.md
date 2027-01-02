# 引擎组件

输入先经过 processors，然后依据原码运行 segmentors。分段器给每段设置 tag，翻译器按 tag 产生带区间和质量的候选。候选流合并后应用 filters，选词和上屏再经内核上下文。组件配置采用 `组件@命名空间`，以当前注册表和当前方案的顺序判断。改 filter 对组句早期搜索没有直接作用。

## 处理器

| 组件 | 作用与排查入口 |
| --- | --- |
| `ascii_composer` | 中英文直通与切换。确定 `ascii_mode`、`switch_key`、当前应用选项，测试未组合和组合中两种情况。 |
| `recognizer` 与 `matcher` | 配对识别邮箱、反查等 pattern。看模式名使用的 tag 和整串匹配边界。 |
| `key_binder` | 按 `when`、`accept` 匹配，按实际需要 `send`、`send_sequence`、`toggle`、`set_option`、`unset_option` 或 `select`。检查重绑定后的键是否再次进入组合，以及前置组件是否已接收原按键。 |
| `keypad_processor` | 有效模式 `auto`、`compose`、`select`。auto 在组合中把普通小键盘数字纳入原码，否则沿选字路径。compose 主动收数字，select 放行。先让 recognizer 识别需要的数字，再核对和 key_binder 的顺序。主键区数字走自身路径。 |
| `contextual_code` | 在 recognizer 和键绑定之后、speller 和 punctuator 之前，按组合原码及光标前文转换指定键，可配置后缀直输。规则写在同名 `rules`，`before` 列表为无视 ASCII 大小写的字面后缀，标量为正则，依顺序取首个命中。 |
| `partial_commit` | 控制数字提交当前候选前几个字，`control_digits`、`first_key`、`last_key` 控制行为。需要可切分候选及原码区间。验证已确认段、当前字和剩余编码。 |
| `speller` | 接受 `alphabet`、`initials`、`delimiter` 等约束内的键。转写修改后同步检查接收范围。 |
| `punctuator` | 选用半角、全角表及 `symbols`，可处理单值、配对、候选列表及直接提交。先核实 ascii_punct、full_shape，再查键是否被前置组件接收。 |
| `selector`、`navigator` | 选字、分页、候选高亮及组合光标。横排、竖排和前端手势需要分别验证。 |
| `express_editor`、`fluid_editor` | 上屏、退格、取消及手排等默认动作。空格、回车和收码行为跟随所用 Editor。旧别名采用 [EVO 演进](evolution.md) 中的迁移表。 |
| `chord_composer`、`streaming_chord_processor`、`shape_processor` | 并击、连续和弦及形码按键行为。布局、压键与释放事件均需实测。键序、双功能键和输出配置见 `doc/chording_configuration.md`、`doc/chording.md` 和所用组件实现。 |

```yaml
key_binder:
  bindings:
    - {when: has_menu, accept: Control+j, send: Down}
```

同时有原生和 Lua 按键器时，按方案顺序检查谁先接受事件。前端的物理键映射、触区和界面导航由前端验证。

## 分段器

- `ascii_segmentor` 标记直通段，`matcher` 利用 recognizer 的 patterns，`abc_segmentor` 建立普通音节输入段。
- `auxiliary_suffix_segmentor` 取 `trigger` 之后的后置辅助编码，通常在 abc 之前。触发符、反查前缀、speller 接收范围和其他 processor 的职责要一致。
- `affix_segmentor@名称` 给前后缀模式设置 tag，只有末段的 `prompt` 进入[提示列表](panel.md)，翻译器与滤镜在同一 tag 工作。
- `punct_segmentor` 将标点送给 `punct_translator`。`fallback_segmentor` 放到末尾处理仍待匹配的原码。
- Lua segmentor 直接影响段边界及候选覆盖范围，详见 [EVO Lua](lua.md)。

## 翻译器和反查

| 组件 | 使用场景 |
| --- | --- |
| `script_translator` | 音节图、词典查词、辅助码、纠错及组句。 |
| `table_translator` | 固定编码词条、补全、形码组句和 encoder。实际启用由同一命名空间的绑定和选项决定。 |
| `english_translator` | 独立英文整词、补全和组句，使用声明英文编码类型的词典。 |
| `echo_translator`、`history_translator` | 用于原码回显测试，或用 `tag`、`input`、`size` 控制历史回取。 |
| `punct_translator` | 把 `punct_segmentor` 标注的段按标点表翻译成符号。 |
| `reverse_lookup_translator` | 用独立词典和 tag 对拆字等编码产生候选。使用 `prefix`、`suffix`、`tips`、`target`、`syllable_lookup` 时核对当前源码。 |
| `schema_list_translator`、`switch_translator` | 方案菜单和选项展示。设置列表由方案定义，可结合主体前端的内核 API 查看。 |

反查接法按「触发正则 → 匹配/affix 段 → 反查词典 → 注释」逐段检查。以 `reverse_lookup_translator@lookup` 和 `affix_segmentor@lookup` 为例，同一 `lookup` 下声明词典绑定、tag 和前后缀。配置中的 pattern 名与分段 tag 对上，同一命名空间的 `syllable_lookup` 决定相应音节路径。选第二段时确认前缀或辅助后缀仍按方案约定保留或消耗。

## 滤镜和复写

- `reverse_lookup_filter` 根据候选回查并格式化注释。核对所查字词、命名空间的 `tags`、`append_comment`、`overwrite_comment`、`comment_format`。
- `single_char_filter` 是候选层的单字工具。单字是否进入查词和组句用 [原生字集准入](translation.md)。
- `rewriter` 处理替换、派生、注释和多值查表。用 `mode: lookup` 分别配置匹配来源及[输出区域](panel.md)。它读取编译后的 Rewrite 资源，检查 `data`、`option`、`tags`、模式与类型限制后，再决定是否该放在去重前。
- `uniquifier` 折叠同文候选。一般在文字变体生成以后。遇到同文吞后缀时要对比候选输入范围和源，调整全局去重的位置前先定位产生顺序。
- 注释、简码插入和自定义选项也可由 Lua filter 做。上屏和学习归属取决于 genuine candidate 的类型与来源。

候选页由 `menu/page_size` 控制。`menu/alternative_select_keys` 会改变选项键，需与数字输入和分段提交互测。`engine/formatters` 的 `shape_formatter` 根据 `full_shape` 转换上屏的 ASCII 字符，`shape_processor` 在收键阶段处理。

形码候选的 `dictionary_exclude` 在翻译器命名空间提供明确的排除列表。启用 `encoder` 时检查 `enable_encoder` 及其学习记录归属。

注册名见 `src/rime/gear/gears_module.cc`，配置从相应构造函数和 `src/rime/gear/translator_commons.cc` 核对。Stock Rime 的同名组件配置只能作为初始线索。
