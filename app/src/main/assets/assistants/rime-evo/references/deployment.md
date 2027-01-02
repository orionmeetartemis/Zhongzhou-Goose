# 部署、构建与前端接入

## 从方案到资源

部署先应用方案补丁，再解析具名资源并编译。运行程序从部署产物读配置，通过资源工厂定位文件。日志里的方案 ID、方案顶层命名空间、`$资源名` 和实际产物名分别查。方案作者写的是声明和绑定，前端通过接口获取有效选项、首选方案以及实际映射路径。

| 资源 | 检查点 |
| --- | --- |
| `dictionary` 含具名 `prism` | 词表和收录项决定 Table，转写规则决定 Prism。同一词表的多个 Prism 可共用一份 Table。 |
| `auxiliary` 的 `aux` | 两级名称分别是资源和编译组，翻译器的 `aux` 绑定到实际组。 |
| `rewrite` | 编译数据文件，运行时读取命名空间的 `data` 绑定。绑定到变量时，部署验证可选资源类型。 |
| DLM | 检查模型插件是否加载、模型目录和 `grammar/language`。从日志或预热实际路径验证装载。 |
| Lua、前端资源 | Lua 和前端配置按运行时路径读取。替换文件后确认前端重建了会话。 |

使用目标构建的 `rime_deployer --build`，或由控制台执行隔离部署，具体见[回放命令](diagnosis.md#隔离回放)。完整用户环境中启动部署会影响会话和个人数据，调试新方案用独立目录。更新 C++ 代码时分别确认 CI 应编译的插件、实际参与链接的模块、运行进程装载的内核与插件。动态模块和合并编译都要测试各自的装载入口。

定位失败时查已编译方案的最终配置。遇到 `undeclared rewrite resource: ${var}`，核对 `data` 是否解析运行时完整值，变量是否声明在本方案，当前及可选值是否绑定到有效的 `type: rewrite` 资源。故障可能来自方案、部署程序或结果加载三层，先确认第一次报错的层。

## 原生插件的部署入口

在模块初始化注册 `build/<type>`，用 `RIME_REGISTER_DEPLOYER_MODULE` 让独立部署程序也加载模块。在 `BuildCompiler::Collect` 读取当前方案声明并增加任务。通过 `CompileUnit::AddOutput` 声明实际产物，通过 `BuildPlan::AddDependency` 声明产物依赖。共享任务记录每个方案的 owner 和资源别名。任务捕获已复制的参数，`BuildRequest` 的生命周期截止于 `Collect`。编译器在 `Prepare` 准备，在 `Finish` 清理。插件自身负责校验输入和原子更新产物。

`before_deploy` 在一批方案编译前触发，`after_deploy` 在编译和清理后返回整批结果。保存订阅连接以便模块卸载时断开。把耗费资源的编译工作放到计划里，回调按自己的生命周期传递进度或处理必要准备。可运行的 C++ 接入示例在内核的 `docs/deployment.zh-CN.md`。

## 前端状态与资源持有

| 阶段 | 前端动作 |
| --- | --- |
| 启动或部署前 | 记录本轮部署与当前选择的方案。开始通知显示进度。 |
| 维护结束 | 有接口时读取 `get_deployment_result`，配对释放。当前方案明确成功、其他方案明确失败且 `deployment_has_other_failure` 为 false 时可提示部分失败。 |
| 启动或空闲预热 | `get_initial_schema` 读取内核实际选择。串行调用 `prewarm_schema`，可按预算在后台预读返回的绝对路径。用 `free_string_list` 释放路径。 |
| 进入输入状态 | 只保留需要的资源，同一引擎所有者线程串行管理会话。退出或重新部署前可调用 `release_prewarm`。 |

`prewarm_schema` 只打开可复用的只读资源，部署结果也只证明这一轮编译情况。部署和预热各自验证，最终还需实际进入方案检查首个候选和相关模块。

## 运行时 API 的边界

- [输入面板](panel.md)。按会话启用 `configure_panel`，配对使用 `get_panel_snapshot` 和 `free_panel_snapshot`。操作调用 `panel_action`，不得跨会话复用索引。
- 输入编码与选择。`get_code_choice_graph` 返回从指定原码偏移开始或其后第一个可选位置的最终选项。配对调用 `free_code_choice_graph`，跳过已退役的 `reserved_code_choice_layer`。偏移是原始 UTF-8 字节。前端维护二次筛选交互，提交最终原码和光标用 `set_input_with_caret`。候选提交预览用 `get_candidate_preview` 与 `free_candidate_preview`。
- 候选编辑和设置。使用 `edit_candidate` 查询可用动作和执行动作，输入变化、翻页或会话切换后丢弃旧索引。方案选项走 `select_switch`，普通临时状态走 `set_option`，运行时变量走 `get_settings`、`get_setting` 和 `select_setting`。
- 光标前文。使用 `set_editor_context` 提供组合区外的前文和选区状态。应用编辑、移动光标和切换窗口使旧快照失效。密码等编辑区按宿主策略跳过前文读取。未适配的宿主仍可使用内核的会话内回退。
- 扩展 ABI。以目标 `src/rime_api.h` 的特性宏编译，以 `RIME_API_AVAILABLE` 探测运行库。新增函数追加在 `RimeApi` 尾部，结果用匹配的释放接口处理。C 接口版本、内部 C++ 插件 ABI 和二进制词库格式分别检查。

当前约定见内核的 `docs/frontend-api.zh-CN.md`、`docs/code_choice.zh-CN.md` 和 `doc/logging.md`。改动接入时保留一条旧前端或接口不可用的回退用例。
