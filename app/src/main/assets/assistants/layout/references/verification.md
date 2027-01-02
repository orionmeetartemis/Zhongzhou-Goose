# 验证记录与复现方法

## 当前应用检查入口

- 在代码仓库根目录运行 `python3 tools/sync-layout-assistant-skill.py --check`，核对随包文件及其哈希。附加 `--source <技能目录>` 可同时校验工作区副本。运行 `:app:verifyAssistantAssets` 检查打包资源。
- `LayoutAssistantWorkspaceTest` 逐个验证 6 个示例的分享导入、条目校验、导出及复读。00–04 从空格键重建排列。05 按逻辑行和键索引修改跨行回车，检查几何保留，验证助手读取示例以及从普通行新建网格的限制。
- `LayoutJsonUtilsTest`、`LayoutTransferValidationTest` 覆盖 `sections` 归一化、对象行权重、非法尺寸及重叠。`BaseKeyboardGridRenderingTest` 核对跨格渲染与命中。`LayoutAssistantTextEditingPatchTest` 区分显式网格与旧文本编辑网格。
- `KeyboardGridOperationsTest`、`KeyboardGridStructureTest`、`KeyboardEditorWorkspaceTest` 覆盖网格让位与两个拖动入口。可用[内置 cc_grid_4](<configuration.md#cc-grid-4>) 在草稿里复核同排大键和小键一起移动、跨行后越界点选、移回空槽及撤销。核对键位时同时检查坐标、跨度、`keys` 数组下标和手势动作。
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

2. 在代码仓库使用 Gradle Wrapper 执行 `:app:testFxDebugUnitTest`，可用 `--tests '*LayoutAssistant*Test'` 等条件选择上列测试。执行 `python3 tools/check-junit-results.py` 核对实际报告。旧临时脚手架只覆盖历史示例。
3. 用实际原生编辑器导入和保存，确认目标 profile。需要启用时，在「键盘布局管理」页头切换布局文件。网页保存目标 profile 不会自动启用它。
4. 用设备输入检查：当前方案命中、普通/分体、滑动方向、长按、合成态、辅助栏、数字键和编辑网格。

## 示例检查器的边界

[scripts/validate-examples.cjs](<../scripts/validate-examples.cjs>) 使用 f5a-see-me/tests/dom-app-harness.cjs 装载真实 app.js 函数。它：
- 严格解析所有 examples JSON；
- 将 00–04 交给 normalizeLayoutObject，检查归一化结果和下列关键结构。05 的混排由 Android 解析器验证，网页对该格式的限制见[两端差异](<configuration.md#differences>)。
- 对 02-layers-split.json 检查 __variant__:split 与层键被保留；
- 对 03-key-features.json 检查 composeOverride、MacroKey.tap、NumPadKey.sym 等关键结构；
- 对 04-editing-grid.json 检查行数组网格中的整数坐标、跨度、越界和重叠。
- 对 05-mixed-grid.json 检查三个区段的排列、显式坐标、跨度、内部行高、独立无字宏键、空槽和末行权重。
- 网页和本地脚本检查不执行 Android 键构造或设备动作。键构造、宏解析与布局选择另由 Android 测试验证。

网页 harness 是源码函数回归工具，不是浏览器。它不连接网页、手机、Rime 或外部网络。

## 结果记录模板

完成一项验证时报告：命令、源码 HEAD、示例文件和通过数量；网页 parser、Android parser、编辑器保存、profile 激活、设备输入分别写通过/未测；失败时保留原始错误行和对应示例，不用“导入成功”替代运行结果。
