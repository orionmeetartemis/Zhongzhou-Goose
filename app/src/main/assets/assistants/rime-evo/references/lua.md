# Lua 组件与 EVO 绑定

在用户目录 `lua/` 建模块，通过方案里的 gear 名称加载。EVO 测试所用构建需包含 Lua 插件，同时核对 LuaJIT 或实际 Lua 运行库版本。使用显式的环境和生命周期，将资源读取放到初始化，按键和候选热路径只用已准备的数据。

## 模块和挂载点

| 挂载项 | `func` 接收 | 常见用途 |
| --- | --- | --- |
| `lua_processor` | `key_event, env` | 在指定按键和状态下返回 `kRejected=0`、`kAccepted=1` 或 `kNoop=2`。 |
| `lua_segmentor` | `segmentation, env` | 按当前原码区间和 tag 划分输入，返回是否让后续分段器继续。 |
| `lua_translator` | `input, segment, env` | 确认 tag、输入范围和配置，再用 `yield` 产出候选。 |
| `lua_filter` | `translation, env` | 用 `translation:iter()` 迭代，保持透传顺序或有意地变更显示。 |

单个组件模块返回 `{init = ..., func = ..., fini = ...}`。要在一个文件中提供多个组件，可把上述表放在模块的不同字段。直接挂载例如 `lua_filter@*evo_example`。要让它从 `evo_example/` 读配置，显式写 `lua_filter@*evo_example@evo_example`。模块字段可用 `lua_filter@*module*filter@name_space`。已有 `rime.lua` 全局注册可以沿原方案加载，排查时确认当前引用形式和实际模块文件。

给 [隔离示例](../assets/example/)的音节方案新建 `evo_example.custom.yaml`，把第一层原生滤镜替换成 Lua。配置路径沿用已编译的具名资源。

```yaml
patch:
  "engine/filters/@0": lua_filter@*evo_example@evo_example
  evo_example/data: $example_note
```

以下滤镜按 `evo_example` 命名空间的 `data` 读取原生 Rewrite 注释。持有原生资源句柄。候选文本和区间沿用原候选。

```lua
local function init(env)
  local config = env.engine.schema.config
  local name = config:get_resource(env.name_space .. "/data")
  env.lookup = name and RewriteLookup(name) or nil
end

local function filter(input, env)
  local lookup = env.lookup
  for cand in input:iter() do
    local note = lookup and lookup:lookup(cand.text) or ""
    if note ~= "" then
      yield(ShadowCandidate(cand, cand.type, cand.text, note))
    else
      yield(cand)
    end
  end
end

local function fini(env)
  env.lookup = nil
end

return { init = init, func = filter, fini = fini }
```

普通候选用 `Candidate` 构造，先确认 `start`、`_end` 是原码字节区间。`ShadowCandidate` 保留底层候选，适合换注释、显示文本或候选类型。原生词库候选可涉及 `Phrase`、`DictEntry` 和学习信息。在签名里要判断具体类型，避免把所有下游候选当作 Phrase。已有 TagMatching 的 gear 按其命名空间和 tag 约束执行，Lua 可直接用 `segment:has_tag(...)` 控制处理范围。

## 状态、通知与词库

- 使用 `env.engine.context` 读取当前输入、选项、分段和候选。组合内提示、可点击词条按[输入面板绑定](panel.md)分别调用 `ctx:set_tip` 和 `ctx:set_aux_candidates`。只在前端另有明确协议时用 property 传其他状态，值有变化才写。小狼毫等前端会收到 property 通知，避免在滤镜迭代或每次 `update_notifier` 回调里重复写属性。
- `commit_notifier` 处理已提交事件，`select_notifier` 处理选择，`option_update_notifier` 处理切换。在 `init` 连接并保存连接，在 `fini` 断开。只在通知契约允许的时机读合成状态，避免回调刷新自身所依赖的上下文。
- `Memory` 连接翻译器词典及其学习路径。查词前核对目标 scheme、ticket 和命名空间。提交前的段边界从有效候选跨度和组合读取。空分段联想使用实际前端的候选、空格和提交行为验证，独立测试空输入时各处理器和滤镜的条件。
- `CommitHistory` 反映当前会话提交记录。多窗口各自的输入上下文、前端通知和同一磁盘库的句柄要分别管理。读 `LevelDb` 用只读入口，写入时核对所属模块、打开状态、学习和同步的调用点。给同一库启多个会话前，验证句柄释放、写事务和同步是否正常。
- `Projection` 可事先加载转写规则，用于运行时改注释或规范化输入。遍历候选前缓存有效表、字体或映射配置。LuaJIT 与 Lua 5.4 共同使用时验证语法和库版本，使用绑定或兼容的 UTF-8 库遍历字符。

## 原生 EVO 设置和资源接口

| 接口 | 输入和结果 |
| --- | --- |
| `ctx:get_setting_value(id)` | 恰好一个有效选择时返回字符串，其他情况返回空串。布尔设置在这里是字符串 `"true"` 或 `"false"`，判断时显式比较。 |
| `ctx:get_setting_values(id)` | 返回所选值的列表，缺失或未选时为空表。 |
| `ctx:setting_selected(id, value)` | 检查所选列表是否包含指定字符串，返回布尔值。 |
| `env.engine:select_setting(id, values)` | 传字符串数组替换选择，单选也传数组。检查布尔返回值，避免在过滤过程中切换。 |
| `config:get_resource(path)` | 返回该配置路径已解析的资源名或 `nil`。普通运行时布尔值应从使用它的 typed getter 或设置 API 获取。 |
| `RewriteLookup(name)` | 取得已编译 Rewrite 资源。`lookup(key)` 查首值，缺失为空串。`lookup_all(key)` 查全部值。 |
| `AuxiliaryLookup(group)` | 用辅助码组的实际名称获取句柄，`lookup(text)` 读取展示码。 |
| `Switcher:select_switch(name, value)` | 有真实用户选择时执行，按当前方案持久化。脚本临时状态继续用 `ctx:set_option`。 |

[LuaLS 类型补充](../assets/evo-lua-types.lua)适合放在编辑器额外的类型库路径。通用类型以所用 Lua 插件的 `contrib/librime.lua` 为准。面板绑定以 [librime-evo-lua 的 ContextReg](https://github.com/amzxyz/librime-evo-lua/blob/a763b84e73c853c65a83ba4ab715cc2dfc7f1b3c/src/types.cc#L785-L930) 为准。独立检出插件时查看其 `src/types.cc` 和 `src/types_ext.cc`。部署后用实机或控制台跑一次模块加载、切换方案、取消合成和退出。涉及学习时再覆盖同步和多会话。
