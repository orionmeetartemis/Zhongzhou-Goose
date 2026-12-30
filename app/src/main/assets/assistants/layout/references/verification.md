# 验证记录与复现方法

## 当前应用检查入口

- 仓库根运行 `python3 tools/sync-layout-assistant-skill.py --check` 检查清单；只验证随包文件集合与哈希，不代表示例可执行。
- `LayoutAssistantPatchTest` 检查字母槽、共键、筛选覆盖和标签；`LayoutAssistantWorkspaceTest` 检查提案审阅，并将示例经分享导入、助手行操作、导出和复读。记录本次实际 JUnit 结果，不沿用下方旧报告。
- 设备复核：ID 与名称同时存在、仅名称命中，普通／分体和合成态，显式与继承筛选，大小写切换、图标与键底、辅助键及 T9 功能键。只看预览不能证明输入行为。

## 历史上游基线（非本次运行）

- Android parser/runtime 与网页源码基线见 [来源](<sources.md#baseline>)。
- 网页定向回归：layout-parity.test.cjs、editor-parity.test.cjs、layout-ime-feedback.test.cjs、layout-swipe-workspace.test.cjs 共 21 tests，21 pass，fail/skipped/cancelled=0。
- 本 skill 的示例检查器已严格解析五个 JSON，并用真实 f5a-see-me harness 的 normalizeLayoutObject 完成 split/layer、compose/macro、grid smoke；输出为 PASS 5 examples: strict JSON, ZzG-see-me normalization, split/compose/macro/grid smoke。
- 交付前使用 skill 自带的[静态检查器](<../scripts/check-skill-links.cjs>)检查全部本地内联链接、Markdown 锚点、源码行号范围、示例 JSON 和脚本语法。来源编号已补齐显式锚点；该检查不访问远端链接，也不替代 Android/设备验收。最终输出、退出码和源码 SHA 见[收尾检查记录](<../../../.dsh-tmp/zhongzhou-skill/final-checks.json>)。
- 修正后的 Android 定向 JVM 验证已完成，不是设备验收：在 [临时验证报告](../../../.dsh-tmp/zhongzhou-skill/native/final-report.md) 中，真实 parser、createKeyDef、LayoutVariantResolver 和编辑网格 loader 共 91 tests，failures/errors/skipped 全为 0。四个 suite 为 LayoutJsonUtilsTest 58、LayoutVariantResolverTest 24、NativeHarnessSmokeTest 4、SkillExamplesNativeTest 5；五个最终示例共 98 键、12 个宏动作/12 步骤、1 个 compose override，逐例显式断言 1757，另有 smoke 断言 17（合计 1774）；包含长按“输入短语”标签及原有 Text("已复制") 动作的独立断言。
- 2026-12-16 针对 T9 辅助栏与布局助手边界，依据 [P13/P14](<sources.md#p13>) 阅读生产实现和回归源码；只运行本 skill 的链接与示例检查器，本轮没有重跑 Android JVM 测试、构建、浏览器或设备。修改运行时代码时按需运行 `AuxBarT9ConfigTest`、`AuxBarT9LayoutTest`、`AuxBarT9JsonTest`、`LayoutAuxBarOptionsRoundTripTest`、`LayoutAuxBarSharingTest`、`VerticalAuxBarPinnedKeyTest`、`AuxiliaryT9ModeTest` 与 `LayoutAssistantWorkspaceTest`。
- 2026-12-16 增量核对 ZzG-see-me `site` HEAD `606393dc70e03149694d94e0054b05723cef2f4d` 的辅助栏归一化、预览和 `layout-alignment.test.cjs` / `regressions.test.cjs`。浏览器预览仍是普通末键加固定音节示例，不验证 Android T9；本轮只运行 skill 链接与示例检查器，没有运行网页测试或真实浏览器。
- Android 验证脚手架、JUnit XML、逐例证据和日志只位于工作区临时目录 .dsh-tmp/zhongzhou-skill/native/，不是生产仓库测试或发布物；它使用固定 Java 17、Gradle 和共享缓存，未修改生产源码/已有测试/依赖，也未操作设备。需要复核时按报告的 run-native-tests.ps1 -Stage final 与检查命令重跑，不把临时报告路径当作运行时资源。
- 真实浏览器检查未完成：browser CDP http://127.0.0.1:9222 discovery 返回 HTTP 404；未启动浏览器、模拟器或安装 APK。未完成 profile 激活后的真实输入、视觉、触摸、librime 和设备宏验收。

## 内容审阅

独立审阅发现并修正了窗口高度分支、数字层 split 返回路径、编辑选择动作和 text 长按标签四类误导。源码对照及闭环状态见[修复复核](<../../../.dsh-tmp/zhongzhou-skill/final-fixes-review.md>)和[补充全量审阅](<../../../.dsh-tmp/zhongzhou-skill/final-audit.md>)。这些报告记录源码与配置语义，不新增设备验收结论。

## 推荐检查顺序

1. 在本工作区根目录 `D:/GitHub/fx2-rime` 打开 PowerShell，先运行下列命令。两个脚本以自身位置定位资源，因此也可用绝对路径从其它目录运行。示例检查依赖同工作区的网页源码与 harness。

   ```powershell
   . D:/GitHub/fx2-rime/tools-env.ps1
   node D:/GitHub/fx2-rime/.dsh/skills/scripts/check-skill-links.cjs
   node D:/GitHub/fx2-rime/.dsh/skills/scripts/validate-examples.cjs
   ```

2. 若要重做手机端定向验证，先加载 D:/GitHub/fx2-rime/tools-env.ps1，再按临时报告中的命令运行 D:/GitHub/fx2-rime/.dsh-tmp/zhongzhou-skill/native/run-native-tests.ps1 -Stage final；随后读取四份 JUnit XML，并运行仓库标准 tools/check-junit-results.py。这些命令验证 parser/runtime，不验证设备输入。
3. 用实际原生编辑器导入/保存，确认目标 profile；另在布局管理器勾选启用。网页保存目标 profile 不会自动启用它。
4. 用设备输入检查：当前方案命中、普通/分体、滑动方向、长按、合成态、辅助栏、数字键和编辑网格。

## 示例检查器的边界

[scripts/validate-examples.cjs](<../scripts/validate-examples.cjs>) 使用 f5a-see-me/tests/dom-app-harness.cjs 装载真实 app.js 函数。它：
- 严格解析所有 examples JSON；
- 将每个根对象交给 normalizeLayoutObject，检查归一化仍是对象；
- 对 02-layers-split.json 检查 __variant__:split 与层键被保留；
- 对 03-key-features.json 检查 composeOverride、MacroKey.tap、NumPadKey.sym 等关键结构；
- 对 04-editing-grid.json 检查所有网格键的 integer column/span，且没有越界/重叠；
- 不执行 Android LayoutJsonUtils.createKeyDef；键构造、宏解析和 loader 选择由上述 Android JUnit 单独验证。两者都不执行设备宏，宏在宿主上的实际效果仍未实测。

网页 harness 是源码函数回归工具，不是浏览器。它不连接网页、手机、Rime 或外部网络。

## 结果记录模板

完成一项验证时报告：命令、源码 HEAD、示例文件和通过数量；网页 parser、Android parser、编辑器保存、profile 激活、设备输入分别写通过/未测；失败时保留原始错误行和对应示例，不用“导入成功”替代运行结果。
