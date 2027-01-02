# 方案与词典

## 文件和补丁的作用域

- `default.custom.yaml` 的 `schema_list` 决定可部署和切换的方案。源文件 `<id>.schema.yaml`、顶层 `schema/schema_id` 和菜单登记使用同一个 ID。
- 个人修改写在用户目录 `<id>.custom.yaml` 的 `patch` 下。方案仓库维护公共默认值。`__include` 可引用另一个配置文件或节点，`__patch` 合并补丁。核对实际包含链及合并顺序。
- 路径形式如 `menu/page_size` 修改叶节点，列表的 `/+` 可追加，`/@before 0` 用于插在列表首项之前。替换整段列表时列齐原本仍需要的项。带索引的补丁先检查目标位置当前是谁。
- `build/<id>.schema.yaml` 用来查看编译后的配置。运行时变量在部署产物中可继续写作 `${name}`。会话中的读取结果还取决于固定值、用户保存值和默认值。
- `engine` 控制组件及顺序，`speller` 控制原码接收，`menu` 控制取候选页，`switches` 给普通选项定义状态与显示名称。组件形如 `table_translator@custom_terms` 时从 `custom_terms` 读取专用配置。

```yaml
patch:
  menu/page_size: 7
  "engine/filters/@before 0": rewriter@word_note
```

这个追加项要求 `word_note` 已配置。组合多套模板时先检查每个组件的 tag、名字和资源引用。

## 词典和翻译器

音节方案用 `script_translator`，词条编码的空格表示音节序列。形码用 `table_translator`，固定编码通常连续写，形码组词可用 `encoder` 及拼接规则。直接回显测试可用 `echo_translator`。独立英文用 `english_translator`，与中文共用组句时用 [独立词源](translation.md)。

字词表使用 UTF-8、YAML 文件头和正文分隔行 `...`。常见正文列依次是 `text`、`code`、`weight`、可选 `stem`，用实际制表符分列。自定义 `columns` 时与实际列数和顺序对齐。词典的 `name` 对应文件名，`sort: by_weight` 使用词频排序。`import_tables` 用于引入内嵌词典数据，导入的文件也声明正确名字。检查同字异码、同码多词、单字编码和归一化。词频、词图和手排分别影响不同阶段。

EVO 在方案顶层编译词典与相关 Prism。运行时翻译器消费这些绑定。旧配置迁移时，将编译规则及依赖落到实际使用的资源上，同时检查所有辅助翻译器和反查。补充包放在词典资源的 `packs` 下，按该版本要求给词条编码，主表与补充表独立编译，共享足以识别两者的 Prism。修改补充词库后检查 `.packs.table.bin` 和相关 Prism 的有效性。

```yaml
build:
  $example:
    type: dictionary
    packs: [extra_terms]
    prism:
      $standard:
        - derive/^hao$/haox/
      $compact:
        - derive/^hao$/ho/
translator:
  dictionary: $example
  prism: $standard
```

这里 `example.dict.yaml` 是主词典，`extra_terms.dict.yaml` 是可选示例包，实际部署时须存在。若只需要一组拼写，可直接把 `prism` 写成规则列表。查看 `src/rime/dict/dict_compiler.cc` 和 `src/rime/dict/prism_config.cc` 判断源文件、组名、产物和绑定关系。

## 资源声明和变量

`build/$name` 是具名编译单元。内置资源类型有 `dictionary`、`auxiliary`、`rewrite`，插件也可注册类型。`$name` 是资源符号。`${name}` 从运行时变量取完整 YAML 值，拼接字符串时另用显式资源名。Prism 由所属词典解释，辅助码、复写在方案范围内解释。

```yaml
runtime_settings:
  input_method:
    label: 输入方式
    type: prism
    mode: single
    default: $standard
    values:
      - {value: $standard, label: 标准}
      - {value: $compact, label: 紧凑}
  correction:
    label: 邻键纠错
    mode: boolean
    default: false
translator:
  dictionary: $example
  prism: ${input_method}
  enable_correction: ${correction}
```

`boolean` 用 YAML 布尔值，`single` 取一个值，`multiple` 取值列表。选择顺序为有效 `fixed`、合法用户选择、`default`。可在个人补丁写 `runtime_settings/input_method/fixed: $compact`。固定值暂停用户切换，解除固定后可恢复保存的选择。变量名由方案定义，值用稳定 ID，显示名只用于 UI。部署检查每个可选资源及兼容组合，运行时切换保留原码和已确认部分。

子设置可声明 `visible_if: {direct_aux_mode: char}`，例如将布尔项 `enable_aux_yield` 绑定到主翻译器的 `enable_aux_yield: ${enable_aux_yield}`。条件键必须是父设置 ID。单选和布尔比较取值，多选检查包含关系。父项隐藏会连带隐藏子项，切换后重新调用 `get_settings`。隐藏保留原选择，生效条件由组件另行检查。

普通 `switches` 使用 `get_option`、`set_option`、`select_switch`。有 `reset` 时初始化用它，无 `reset` 的主动选择按方案保存。`set_option` 是会话内改变。`runtime_settings` 使用 `get_settings`、`get_setting`、`select_setting`。具体绑定和刷新契约见 `docs/frontend-api.zh-CN.md`。

## 常见迁移与验证

1. 普通格式、拼写、词典、学习和窗口设置按各自作用域检查。方案从上游迁移时优先展开引用，核对当前分支注册的组件，再检查词典依赖和复写数据。
2. `speller/alphabet` 允许的原码、`delimiter` 与实际词典拼写要成套检查。显示格式位于 `preedit_format`、`comment_format`，可把它们临时关闭来观察实际编码和注释。
3. 分段器生成的 tag 要被目标翻译器和滤镜接受。地址、反查、标点等特殊模式检查 recognizer 与 matcher 的配对。
4. 词典、补充包或算法文件改动后，检查生效 YAML 及 Table、Prism、Reverse、Aux、Rewrite 实际存在和可加载。单独改变菜单位数等显示配置时验证目标方案的效果。
5. 可从 [完整音节及表码示例](../assets/example/) 复制到临时目录试验。配置和说明可分别参考 `docs/deployment.zh-CN.md`、`docs/frontend-api.zh-CN.md`。
