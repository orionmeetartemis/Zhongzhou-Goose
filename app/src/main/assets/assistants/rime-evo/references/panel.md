# EVO 输入面板与官方方案迁移

先核对加载的内核、Lua 插件及前端是否支持面板。官方 librime 的示例可能把分段提示拼进预编辑。EVO 自 `35400d87` 起独立传递编辑文本、只读提示、辅助候选和主候选。即使前端没有开面板，提示也不会拼回编码。

| 需求 | 数据来源 | 处理方式 |
| --- | --- | --- |
| 取原码、确定分段跨度 | `ctx.input`、`seg.start`、`seg._end` | 使用原码 UTF-8 字节半开区间。反查前缀可能单独占段。 |
| 显示可编辑编码 | `ctx:get_preedit().text`、快照 `preedit` | 只把编辑文本交给应用。快照 `caret/sel_start/sel_end` 是该文本的 UTF-8 字节偏移，转成宿主索引后再绘制。 |
| 无效日期、模式提示 | `ctx:set_tip`、`output: tips`、末段 `prompt` | 只读，不编号、不参与选择或上屏。 |
| 可点选的简码、表情 | `ctx:set_aux_candidates`、`output: aux_menu` | 单独编号，按面板动作选择原候选。 |
| 普通候选及逐项注释 | 翻译器、`output: menu`、候选 `comment` | 沿用主菜单和学习流程。 |

删除 `cand.preedit = code .. "\t" .. hint` 一类写法。合成高亮段时只保留候选预编辑第一个 Tab 之前的内容，尾注会丢弃，内核不会自动生成提示。普通字符拼接的提示则会污染编辑文本。保留确实属于编码的转写和分隔符。

`ctx.composition:get_prompt()` 只读末段的 `prompt`。合成期间它以 `id="segment"`、`level="info"`、优先级 0 加入提示列表。反查前缀拆为独立段后，前缀段的提示不一定仍在末段。需要跨段持续显示时，在每轮有效组合用自己的提示 ID 发布。表情库打开时暂停显示提示。

## 方案复写

见[可部署示例](../assets/example/evo_example.schema.yaml)。在支持面板的会话输入 `nihao`，主候选保留「你好」，辅助栏按[数据文件](../assets/example/shortcuts.txt)顺序提供两项。只读提示可用另一个 `rewriter@名称` 配置 `mode: lookup`、`match_source: input`、`output: tips`，数据文件只写键和消息，命中时取首值。每个来源使用独立命名空间。

- `match_source: input` 查当前段原码，`candidate` 查主栏高亮正文。面板输出的 `[input, candidate]` 先查原码，未命中才随高亮查询。两组同时显示要分两个来源。
- `output` 默认 `menu`。对 `lookup` 的 `aux_menu`，`fallback_to_main` 默认关闭。开启后主栏无候选时可转入主栏，未启用面板的客户端走旧菜单插入路径。关闭时未启用面板的客户端跳过该辅助输出。`tips` 永远不降级为可选词。
- 查表结果可用 `disabled_types` 过滤第三列分类，用 `excluded_types` 排除来源候选类型。辅助列表按起点、终点和正文联合去重。需要学习时保留原词典候选，文本复写不会凭正文推导读音。

## EVO Lua

核对 `amzxyz/librime-evo-lua` 的 `src/types.cc` 中 `ContextReg`。带 `RIME_EVO_PANEL` 编译才有这些绑定。先判断 `ctx.panel_enabled`。下面的函数在翻译器拿到当前段后调用，正常产词逻辑继续执行。

```lua
local function update_date_tip(ctx, invalid)
  if not ctx.panel_enabled then return end
  local gen = ctx.panel_generation
  if invalid then
    return ctx:set_tip("example.date", "无效日期", "error", 100, gen)
  end
  return ctx:clear_tip("example.date", gen)
end

local function publish_shortcuts(ctx, seg, words)
  if not ctx.panel_enabled then return end
  local gen, items = ctx.panel_generation, {}
  for _, word in ipairs(words) do
    items[#items + 1] = Candidate("shortcut", seg.start, seg._end, word, "")
  end
  return ctx:set_aux_candidates("example.shortcuts", items, false, gen)
end
```

| 接口 | 契约 |
| --- | --- |
| `ctx.panel_generation` | 本轮生产者的代号。新一轮组合清空旧来源，延迟结果必须带计算开始时的值。 |
| `ctx.panel_revision` | 当前可操作视图版本。高亮、焦点或翻页可改变版本，点击时使用渲染时保存的值。 |
| `ctx:set_tip(id, text, level, priority, generation)` | 返回布尔值。同 ID 更新，空文本撤销。后三项依次默认 `"info"`、0、当前代号。 |
| `ctx:clear_tip(id, generation)` | 仅撤销自己的提示，代号缺省为当前值。过期写入返回 false。 |
| `ctx:get_tips()` | 返回含 `id/text/level/priority` 的数组。先按 error、warning、其他排序，同等级按优先级降序，同分保持原顺序。 |
| `ctx:set_aux_candidates(source, items, fallback, generation)` | 四个参数均需提供。同来源整组替换，用空表撤销。候选正文非空，起点等于当前末段起点，终点大于起点且不越过段尾。 |
| `ctx:get_aux_candidates()` | 返回可见候选对象数组，从 1 开始。 |
| `ctx:select_aux_candidate(index, revision)` | 选择第一个传 0。只在用户操作时调用，失败时刷新，禁止拿新版本重试旧索引。 |

原生组件对应 `context->panel()` 的 `SetTip`、`Publish`、`Tips`、`aux`。随主栏高亮变化用 `OnHighlight`，回调只持有所需资源。菜单准备期间不要递归取快照或选词。

## 前端 C API

1. 编译时检查 `RIME_EVO_PANEL`，运行时逐项检查 `RIME_API_AVAILABLE(api, 函数名)`。每个会话调用 `configure_panel(id, RIME_PANEL_ENABLED)`，切换方案后重新核对配置。可靠区分左右修饰键的前端可加 `RIME_PANEL_SHORTCUTS`，单行表情宿主加 `RIME_PANEL_EMOJI_SINGLE_ROW`。传 0 关闭。接口不可用时保留普通 Context 和 Menu 路径。
2. `get_panel_snapshot(id)` 可能返回空。分别读取 `tips/num_tips`、`aux/num_aux`、`candidates/num_candidates`。区分嵌入与非嵌入只影响编码画在哪里。复制所需字符串、数组内容与操作参数后，对非空快照调用一次 `free_panel_snapshot(snapshot)`。
3. 对可选项保存同一快照的 `session_id`、`revision` 和该项的 `action`、`index`。检查会话和 `capabilities`，再调用 `panel_action(session_id, revision, action, index)`。主栏用绝对索引，辅助栏独立计数。失败就丢弃旧操作并刷新。成功后走正常提交接口，避免自行插入展示文本或重复上屏。
4. `RIME_PANEL_FOCUS_AUX`、`RIME_PANEL_FOCUS_MAIN` 切换焦点，`RIME_PANEL_EXPAND`、`RIME_PANEL_COLLAPSE` 控制展开，`RIME_PANEL_NEXT`、`RIME_PANEL_PREVIOUS` 翻页。展开时数字选择高亮所在行。失焦发送 `RIME_PANEL_RESET`。辅助焦点期间列表冻结，不编辑主栏排序。
5. `RIME_PANEL_EMOJI` 打开独立表情库，数据来自 `punctuator/emoji`。此时只绘制 `candidates` 中当前分类的表情页，每行八项。用 `RIME_PANEL_EMOJI_GROUP` 和从零开始的分类索引跳转。取消恢复原组合，确认只提交表情并清空整个组合。高亮词关联的表情仍走辅助候选。

## 验证

用 `test/panel_test.cc` 的 `PanelTest.*` 覆盖提示隔离、过期点击、失焦、表情和快照所有权。用 `test/deployment_tasks_test.cc` 的 `RimeWorkspacePrismTest.IndependentPanelSourcesAndSelection` 和 `RimeWorkspacePrismTest.ExpandedSelectionUsesTheActiveRowOnce` 验证实际资源和选择。对照开启与关闭面板时的编辑文本。候选预编辑为「你a」再接 Tab 和尾注时，编辑文本应为「你a」，末尾字节偏移为 4，尾注不会进入提示列表。再以实际前端验证嵌入、非嵌入、切换会话和点击一次只提交一次。
