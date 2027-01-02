# librime-evo 完整资料索引

本索引常驻，涵盖 24 份逐字节保留的知识资源。所有链接、出处、示例和 Lua 类型资源均保留在原文。

根技能入口 `SKILL.md` 和 `references/configuration.md` 随系统提示常驻。下表列出 12 份参考和 11 份示例及类型资源，均可通过 `read_knowledge` 按页读取。

读取示例：{"type":"read_knowledge","path":"references/panel.md","offset":0,"limit":16384}。

offset/limit/totalCharacters 为 UTF-16 code units，offset 从 0 起。使用返回的 nextOffset 连续读取，complete=true 才是文末；sha256 标识原字节。跨页不得漏读或声称已读全文。未指定 limit 时为 4096，上限 16384；单轮 read 总项 ≤8、其中资料项 ≤4、与用户文件共享 65536 字符。最多 4 轮。预算不足时保留已知/未知界线，缩小问题，不能简写或截掉剩余知识后声称完整。

## 主题与全文成本

| 主题 | read_knowledge 精确 path | 字节 | UTF-16 | 页数 4096 / 16384 |
| --- | --- | ---: | ---: | ---: |
| 方案与词典、补丁、runtime_settings、词典编译与 Prism | `references/configuration.md` | 6063 | 3433 | 1 / 1 |
| 资源编译、插件部署流程、原生构建与前端 API | `references/deployment.md` | 5339 | 2657 | 1 / 1 |
| 排查与验证、日志、回放原码、性能比较 | `references/diagnosis.md` | 6288 | 3122 | 1 / 1 |
| EVO 演进、迁移旧配置、独立维护后的能力与取舍 | `references/evolution.md` | 4728 | 2582 | 1 / 1 |
| 引擎组件、处理器、分段器、翻译器、滤镜与反查 | `references/gears.md` | 6588 | 3688 | 1 / 1 |
| EVO Lua 组件、通知回调、词库和原生资源绑定 | `references/lua.md` | 6191 | 3679 | 1 / 1 |
| EVO 输入面板、预编辑、只读提示、辅助候选与方案迁移 | `references/panel.md` | 7559 | 4401 | 2 / 1 |
| Plum 2 配方、打包和安装方案、隔离发布验证 | `references/plum.md` | 3681 | 1935 | 1 / 1 |
| 拼写运算、全拼双拼、共键、声调、模糊音与编码选择 | `references/spelling.md` | 4821 | 2349 | 1 / 1 |
| 辅助码、纠错、组句、DLM、中英混输和字符集 | `references/translation.md` | 6926 | 3584 | 1 / 1 |
| 调频、造词、手排、删除、导入导出及同步 | `references/userdb.md` | 4502 | 2154 | 1 / 1 |
| Windows 小狼毫前端、候选窗、配色、应用规则和部署入口 | `references/weasel.md` | 3781 | 2087 | 1 / 1 |

## 示例与类型资源

| 资源 | read_knowledge 精确 path | 字节 | UTF-16 | 页数 4096 / 16384 |
| --- | --- | ---: | ---: | ---: |
| assets/evo-lua-types.lua | `assets/evo-lua-types.lua` | 1805 | 1805 | 1 / 1 |
| assets/example/default.yaml | `assets/example/default.yaml` | 144 | 144 | 1 / 1 |
| assets/example/evo_example.dict.yaml | `assets/example/evo_example.dict.yaml` | 109 | 99 | 1 / 1 |
| assets/example/evo_example.schema.yaml | `assets/example/evo_example.schema.yaml` | 2052 | 2000 | 1 / 1 |
| assets/example/evo_example_english.dict.yaml | `assets/example/evo_example_english.dict.yaml` | 126 | 126 | 1 / 1 |
| assets/example/evo_example_fixed.dict.yaml | `assets/example/evo_example_fixed.dict.yaml` | 98 | 92 | 1 / 1 |
| assets/example/evo_example_table.dict.yaml | `assets/example/evo_example_table.dict.yaml` | 101 | 93 | 1 / 1 |
| assets/example/evo_example_table.schema.yaml | `assets/example/evo_example_table.schema.yaml` | 464 | 456 | 1 / 1 |
| assets/example/lua/evo_example.lua | `assets/example/lua/evo_example.lua` | 568 | 568 | 1 / 1 |
| assets/example/notes.txt | `assets/example/notes.txt` | 20 | 8 | 1 / 1 |
| assets/example/shortcuts.txt | `assets/example/shortcuts.txt` | 46 | 26 | 1 / 1 |

## 宿主差异与出处

原文中的 search/read/context、suite/tester、workspaceRevision/files、删除与桌面命令描述为原平台资料，不授予本宿主工具。这里使用外层 system 的 read_file/read_knowledge/operations；真实用户文件的全文读取、原 hash、确认后 owner 事务仍是写入前提。EVO 方案、拼写、引擎、工作流与测试语义均可完整解释；没有工具执行能力时给出人工验证点，不删知识或编造通过。

原文中的相对链接按所在资料目录解析，再取本索引白名单的精确路径；未随包链接不得猜造。外部网址全部保留，本工具不联网抓取。
