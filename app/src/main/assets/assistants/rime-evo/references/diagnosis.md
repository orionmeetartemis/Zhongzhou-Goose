# 排查与验证

## 锁定使用中的状态

记录前端和实际加载的引擎、方案 ID、原码和修饰键、光标及已确认部分、开关与 `runtime_settings` 取值。候选问题记录前几项及其消费范围、类型和顺序。启动无效时查日志中的第一个失败，而后文的 Table 或 Prism 打开失败往往由前面的资源编译失败引起。

Linux 可用 `ldd` 检查待启动程序的解析结果，再用运行进程的 `/proc/<pid>/maps` 核对实际加载的库。Windows 查看前端服务进程实际加载的 Rime DLL 和部署工具使用的版本。内核与 Lua 或模型插件分开更新时，核对构建版本和运行中已装载的模块集合。部署成功后用方案切换或重新进入合成验证会话里的结果。

| 现象 | 从哪里查 |
| --- | --- |
| 按键直接提交、数字键行为不同 | 捕获前端键事件，区分主键区字符、小键盘键码和符号面板直接写入，按 processors 的实际顺序查。 |
| 能收码但切分或点选有误 | 对照原始输入、Prism 匹配、段的 tag、音节图、选码实际替换区间。 |
| 有候选但缺目标词 | 先查同一输入范围内普通词典、用户词、直辅、字符集和纠错的构造结果，再查改写和去重。 |
| 候选存在但顺序或吞码异常 | 比较消费范围、完整匹配与补全、固定词源、同码手排和组句分值，核对选中后剩余输入。 |
| 编码少字、提示消失、辅助项点错 | 逐键对照原码、末段 tag 和跨度、候选 preedit、[面板快照](panel.md)与最终绘制。分别查 tips、aux、revision 和实际选区，区分未产出、旧快照与裁剪。 |
| 控制台正确，设备错误 | 查按键、光标前文、候选更新版本、键盘和候选窗实现，保留实际前端的日志。 |
| 切换设置或部署失败 | 查生效配置里的资源声明、绑定字段、所有可选值及产物，核对部署通知和实际加载日志。 |

候选的上屏文本、注释和预编辑可以独立变化。排查时用候选实际索引和类型追踪，避免把注释中的拼写当作真正输入或候选键。

## 部署和日志

用户目录是用户补丁、安装信息、学习数据和正常部署输出所在的作用域。共享目录供应预置配置及资源。日志以宿主的 `RimeTraits`、app name 和实际日志后端为准。内置后端首次达到某级别才创建同级别日志，最新文件通常有 `<app>.INFO` 等链接。系统可把记录接到自有日志，Linux 也要查前端自身日志，Android 用实际 tag 看 logcat。Windows 可从托盘打开日志或查看当前版本指定的日志目录。内核后端和生命周期参见 `doc/logging.md`。

在日志中先缩到当前方案和时间，检查 `undeclared`、`invalid`、`failure`、`Failed to load`，把 schema ID、命名空间、绑定字段及资源名记下来。避免用全盘删除 `build/` 或 UserDB 掩盖源配置错误，处理不兼容的二进制时让目标版本重新部署相关资源。

`rg -n -i 'error|warn|deploy|undeclared|prism|table' 日志文件` 可筛选诊断线索。只追一个方案时再按 ID 或资源名检索。兼顾出现在同一时间的另一会话，日志中的最后一条只有上下文时先反查同一部署批次的第一条。

## 隔离回放

从内核仓库根目录运行。用技能所在目录替换 `skill_dir`，用目标构建替换控制台路径。

```sh
evo_root="$PWD"
skill_dir="$evo_root/.agents/skills/rime-evo"
fixture="$(mktemp -d)"
cp -R "$skill_dir/assets/example/." "$fixture/"
(
  cd "$fixture" || exit
  printf '%s\n' 'select schema evo_example' 'nihao' 'print candidate list' \
    'select candidate 1' '{Escape}' exit |
    "$evo_root/build/bin/rime_api_console"
)
```

预期部署成功，`nihao` 首项为「你好」，选择第一项提交「你好」。`select schema ID` 切回需要测试的方案。`set option 名称` 和 `set option !名称` 控制当前会话的普通选项。连续原码行会累加，用 `{Escape}` 分开独立用例。运行时变量的主动选择用 `select_setting` 或前端实际菜单测试。控制台退出码可作为进程检查，另外断言实际候选、注释、提交或剩余编码。

普通控制台没有调用 `configure_panel`，只能验证主菜单。面板用例请在启用面板的 EVO 宿主中加载同一示例。每次只设置对应的个人补丁，重新部署后从空合成开始。

| 编码或操作 | 验证项 |
| --- | --- |
| `nihao`，然后 `set option notes` 再打 | 首项为「你好」，再次输入后注释出现「示例问候」。 |
| 把 `runtime_settings/input_method/fixed` 改为 `$compact`，打 `niho` | 当前具名 Prism 的变体出「你好」。 |
| 把 `runtime_settings/fuzzy_group/fixed` 改为 `[n_l]`，打 `lihao` | 运行时开启模糊组后出「你好」。 |
| 把 `runtime_settings/completion/fixed` 改为 `true`，打 `niha` | 不完整尾码补全「你好」。 |
| `nihaolinux`、`qq/hao`、`cyuyan`、`ilike` | 依次验证组合「你好Linux」、确认英文短码后接中文、固定混合词「C语言」和英文短语「I like」。 |
| 启用面板后输入 `nihao` | 辅助栏依次显示「你好呀」「你好啊」。选第二项只提交「你好啊」。关闭面板后两项不挤入主栏。 |
| 切到 `evo_example_table` 打 `abcd` | 表码首项「山水」。 |
| 应用 [Lua 示例补丁](lua.md#模块和挂载点)后打 `nihao` | Lua 从同一编译资源读出「示例问候」。 |

在已经部署的隔离目录中使用 `rime_bench --schema ID --shared DIR --user DIR --corpus FILE --warmup 1 --repeat 5 --json FILE` 比较逐键耗时。语料每行一串按键。默认计入 `RimeGetContext`，`--no-context` 可拆分按键处理和构造候选窗结果的开销。固定同一方案、Prism、词库、用户词模式、DLM、构建类型和输入样本，同时比较候选次序。动过音节图、查词或组句缓存时覆盖连续输入、退格、改写中间编码和切换设置。

涉及 native 改动时优先用现成回归和 `ctest --test-dir build --output-on-failure`。手工调试时只从同构建目录取工具和库，实测注明哪一层尚待到设备上验证。
