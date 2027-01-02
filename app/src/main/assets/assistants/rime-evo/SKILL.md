---
name: rime-evo
description: 用于 librime-evo 内核开发、方案配置、插件扩展、前端接入与问题排查。涉及 EVO 与官方 librime 的差异时，以目标版本的 EVO 源码和接口为准。
---

# librime-evo 开发与维护

## 工作流程

1. **确认目标版本。** 开发时核对目标分支和提交。排查设备问题时，确认前端实际加载的内核、插件和方案版本。若与仓库版本不同，分别说明两者的行为。
2. **定位行为来源。** 配置问题按方案源文件、用户补丁、部署产物、会话设置的顺序核对生效值。输入问题用同一组按键逐步比较原码、分段、候选、前端显示和上屏结果，找出最早出现差异的位置。
3. **确定修改范围。** 区分方案约定、插件逻辑、内核通用行为和前端交互。修改产生差异的那一层。迁移官方实现前，先查 EVO 对应的接口声明、实现和测试，再核对调用方。
4. **验证改动。** 在隔离数据目录回放目标用例和一条应保持原样的对照用例。涉及插件或前端时，分别记录内核回放、插件加载和设备验证结果，标明未验证的部分。

## 专题索引

按任务选择参考文档。尚未定位问题时，从[排查与验证](references/diagnosis.md)开始。

| 任务 | 参考文档 |
| --- | --- |
| 迁移官方实现或旧版方案 | [EVO 演进与迁移](references/evolution.md) |
| 编写方案、补丁和词典 | [方案与词典](references/configuration.md) |
| 配置输入处理流程 | [引擎组件](references/gears.md) |
| 调整编码规则和音节映射 | [拼写运算](references/spelling.md) |
| 分析查词、候选排序和组句 | [词条与组句](references/translation.md) |
| 维护用户词、学习记录和同步 | [UserDB](references/userdb.md) |
| 编写脚本或核对插件绑定 | [EVO Lua](references/lua.md) |
| 构建内核、部署资源和接入前端 API | [部署与接入](references/deployment.md) |
| 处理编辑文本、提示和候选交互 | [输入面板](references/panel.md) |
| 调整 Windows 前端界面与应用规则 | [Windows 前端](references/weasel.md) |
| 分发和安装输入方案 | [配方与安装](references/plum.md) |

## 示例与来源

用[示例方案](assets/example/)建立最小复现环境。回放命令和预期结果见[隔离回放](references/diagnosis.md#隔离回放)。

通用主题参考 [RimeInn Agent Skills](https://github.com/rimeinn/agent-skills)。
