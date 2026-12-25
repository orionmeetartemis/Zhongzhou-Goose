---
name: rime-evo
description: 配置、排障和维护 librime-evo。适用于 EVO 方案、词典、转写、共键和辅助码、Lua、部署、用户词同步、候选排序、Plum 配方以及 Windows 小狼毫前端接入。
---

# librime-evo

按目标构建的实际实现维护输入法。先确定前端、加载的 librime 版本、方案 ID、有效配置和相关选项。复现时保留原始键序列、候选顺序、预编辑与提交结果。遇到现成配置，顺着源文件、用户补丁、部署产物、会话设置查到生效值再改。

| 要处理的工作 | 打开的参考 |
| --- | --- |
| 定位异常、核对日志、回放原码、比较性能 | [排查与验证](references/diagnosis.md) |
| 编写方案、字词表、补丁、原生资源与运行时变量 | [方案与词典](references/configuration.md) |
| 选择处理器、分段器、翻译器、滤镜和反查 | [引擎组件](references/gears.md) |
| 全拼、双拼、共键、声调、模糊音和编码选择 | [拼写运算](references/spelling.md) |
| 辅助码、纠错、组句、DLM、中英混输和字符集 | [词条与组句](references/translation.md) |
| 调频、造词、手排、删除、导入导出及同步 | [UserDB](references/userdb.md) |
| Lua 组件、通知回调、词库和原生资源绑定 | [EVO Lua](references/lua.md) |
| 资源编译、插件部署流程、原生构建与前端 API | [部署与接入](references/deployment.md) |
| 打包和安装方案、Plum 2 配方及隔离发布验证 | [配方与安装](references/plum.md) |
| Windows 小狼毫候选窗、配色、应用规则和部署入口 | [Windows 前端](references/weasel.md) |
| 迁移旧配置、核对 EVO 独立维护后的能力和取舍 | [EVO 演进](references/evolution.md) |

从当前层能修复的最小入口开始。公共能力用中性方案举例，具体转写和词条由方案维护。使用同版本的内核在隔离数据目录验证目标行为，并留一条应保持原样的对照。区分控制台、插件和实际前端的验证结果。

[示例方案](assets/example/)可以直接用本仓库已编译的 EVO 控制台回放，包含音节、表码、独立英文词源、具名 Prism、运行时变量和复写注释。通用主题取自 [RimeInn Agent Skills](https://github.com/rimeinn/agent-skills)，EVO 的语义按当前源码及演进记录核对。
