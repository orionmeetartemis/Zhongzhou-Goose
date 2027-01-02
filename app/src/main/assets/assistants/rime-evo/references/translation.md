# 词条与组句

## 直接查词、辅助码和反查

直接匹配、补全、用户词和组句可能并存，先比较消费范围，再比较类型和证据。词库原码、输入转写和显示注释可以不同。表码注释从当前 `table_translator/comment_type` 与 `comment_format` 检查，拼音注释再看 `spelling_hints`、`always_show_comments` 和后置滤镜。

EVO 通过 `build/$name` 的 `type: auxiliary` 构建独立辅助资源，`aux` 子组可由 `type: auxiliary` 的单选设置选中。翻译器用 `aux: $name` 或引用该变量。编译及查询遵循当前词库词条附带的编码和组转写。用 `aux/.../.../abbrev` 声明弱辅助码，用 `display` 区分显示码。实际方案中直接辅助和后置辅助要分别核对。

- `direct_aux_mode` 有 `off`、`char`、`word` 三态。真辅码、弱辅码和完整自然音节同码时，回放选词之后是否还保留应该继续翻译的音节。
- 主翻译器 `enable_aux_yield` 默认关闭。仅逐字辅在末尾追加一个辅助码字母且首选文字不变时，若新列表前两项是不同的完整匹配字词，则交换新列表前两项。移动光标、组句、预测和前缀匹配不触发。此功能与面板辅助栏独立。
- 后置辅助由 `auxiliary_suffix_segmentor/trigger` 界定，确认一段后测试辅助后缀消费及后续原码。反查前缀相同的方案按 processor 顺序和 tag 分流。
- 读音反查、辅助显示以及反查注释分别查 Reverse 字典、辅助资源和 filter。Lua 中使用对应资源和组，绑定细节见 [EVO Lua](lua.md)。
- `charset` 策略从 Rewrite 数据读取单字的属性。独立翻译器均可声明 `charset: policy_name`。规则可随普通 option 开关，启用的 base 与 addlist 合并，blacklist 优先排除。只处理系统单汉字，正常词组和用户词沿自身路径。组句在同音词取舍前应用准入。配置见 `docs/charset.zh-CN.md`。

## 原生复写

用 `type: rewrite` 声明数据，`rewriter@注释名` 消费同名空间的 `data`。源 TSV 用 Tab 分隔键和值。`lookup` 候选可加第三列分类注释，重复键可按顺序提供多项。普通文件按列表顺序加载。需要预设转换时，在同一资源选择 `files` 或 `preset` 之一。预设的阶段、源路径等由 `src/rime/lever/rewrite_preset.cc` 解释。英文大小写查找可显式设置 `ascii_lowercase_fallback`。

| 模式 | 用法 |
| --- | --- |
| `replace` | 替换输出，例如字形转换。 |
| `derive` | 生成派生候选，例如正文到表情。 |
| `comment` | 附加注释，例如固定翻译和拆分。 |
| `lookup` | 新方案显式指定 `match_source` 和 `output`。普通候选用 `menu`，可点击简码用 `aux_menu`，只读消息用 `tips`。见[面板与回退](panel.md)。 |
| `abbrev` | 旧简码模式默认匹配输入。迁移时保留必要的 `candidate_type: abbrev` 和旧菜单的 `insert_position`、`insert_count`。 |

`option: true` 总是启用，字符串为普通选项名，列表表示其中任一启用。用 `tags`、`excluded_types`、`promote_on_types` 和 `candidate_type` 限定范围。需要词组级替换时检查 `enable_sentence`、词边界和读音。按原码插入的词条需单独验证真实字词学习和前端可移动能力。

## DLM、组句与纠错

`script_translator` 通过合法拼读与词典构造候选词图，`Poet` 组合并排序。Octagram/EVO 模型给词与词之间及连续搭配提供评分和次选依据。词图可连接的路径先成立，再看模型匹配的串和评分。查错时记录词是否直接来自词典、构成句子的词边界、模型键和候选排序，避免只靠存在于模型文本中的完整句子解释结果。

- 常规 EVO 的分区 DLM 由 `librime-evo-octagram` 提供，`grammar/language` 是模型名，省略 `.dlm`。用 `build_grammar --inspect 文件.dlm` 确定分区名和权重。格式 `Rime::EvoGrammar/2` 与上游 Octagram `.gram` 用对应的构建器和加载插件。
- `grammar/contextual_sections` 选出用于已提交或已确认前文建议的模型分区，翻译器启用 `contextual_suggestions` 后使用这些证据。组句内部评分可使用全部模型分区。无效分区名查加载日志。
- 输入数据用「词条、TAB、正整数频次」。分区公共频次通过相邻的 `-t 文件 -w 权重` 指定，文件无统一权重时提供逐词频次。使用 `--section`、`--name`、`--language` 生成小模型，并检查重复键与文件顺序。构建与加载路径见 EVO Octagram 插件的 README。
- 用同一原码分别测试普通词条、组句、邻键纠错、模型开关与用户词影响。`enable_correction` 可用布尔变量控制。普通合法解法、弱拼写、末端补全和误触路径可能覆盖不同区间。只有修改过的词区间应该承担纠错证据，完整普通匹配和原码其余部分按当前策略比较。
- 性能问题同时查看 `script_syllabifier.cc`、`script_sentence.cc`、`script_correction.cc`、`poet.cc` 与 `dict/dictionary.cc`。当前组句可复用竞争路径及其评分，测试连续输入、退格和后文改写前文。记录按键的实际耗时和结果，沿同一批样本对照。

## 英文与固定混合词

独立英文词典在文件头使用 `code_type: english`，按整词保存原始英文编码和权重。编译器按英文编码类型生成相应的索引。固定混合词可以用连续的整词编码绑定一个词边界。主脚本翻译器将独立词源的命名空间写进 `word_sources`，每个命名空间有自己的 `dictionary` 和需要的 Prism、选项、权重。英文词源和固定词源的类型由词典决定。

```yaml
translator:
  dictionary: $example
  word_sources: [english_words, fixed_terms]
english_words:
  dictionary: $example_english
  user_dict: example_en
  option: english
fixed_terms:
  dictionary: $example_fixed
  user_dict_mode: off
```

将这些名称写入同一方案的 `build`，同时准备词典文件。英文独立输入可用自己的 `english_translator`。混输方案的斜杠确认由实际 Prism 派生决定，独立英文和中文附挂下的转写可以各自选择。独立英文的 `raw_fallback` 可在查不到英文时回显原码。中文附挂的 `allow_ambiguous` 控制同码时是否保留小写英文整词备选。补全、`first_chinese_word_margin` 和 `initial_quality` 分别按目标词源的排序条件配置。实测短同码、完整英文、词内短语、与中文组句冲突，以及输入没有英文词条时。

`english_spacing` 有 `off`、`before`、`after`、`smart`，`spacing_timeout` 控制连续状态。光标前文、选区、网址路径和窗口变化一起决定空格。前端需按 [编辑器上下文接口](deployment.md) 提供有效快照。候选编辑和用户词学习的来源规则见 [UserDB](userdb.md)。
