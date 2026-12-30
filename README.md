# 中州鹅

<img src="artwork/zhongzhou-goose.svg" alt="中州鹅：展翅伸颈、咬住㞢的白鹅" width="96" height="96">

中州鹅是一款直接调用 [Rime 中州韵](https://github.com/rime) 引擎的 Android 输入法。**Rime 方案**决定怎么打字、打出什么，**键盘布局**决定屏幕上有哪些键和手势，两者分开设置。

[下载安装](https://github.com/SandyYuR/Zhongzhou-Goose/releases) · [用户手册](https://sandyyur.github.io/Zhongzhou-Goose/manual/DIRECT_RIME_USER_GUIDE_zh-CN) · [功能说明](https://sandyyur.github.io/Zhongzhou-Goose/features/overview) · [网页布局编辑器](https://sandyyur.github.io/ZzG-see-me/) · [反馈问题](https://github.com/SandyYuR/Zhongzhou-Goose/issues)

## 三步开始使用

1. **安装**：在 [Releases](https://github.com/SandyYuR/Zhongzhou-Goose/releases) 下载与设备 ABI 一致的 `zhongzhoue-<版本>-<abi>.apk`，多数手机选 `arm64-v8a`。安装后在系统设置中启用并切换到「中州鹅」。
2. **导入方案**：安装包**不含**中文方案和词典。打开「中州鹅 → 中州韵引擎 → 中州韵引擎设置」，导入完整的 Rime 方案（或指向已有的用户目录）并部署；万象方案用户也可以在「中州韵引擎 → 中州韵方案更新 → 万象更新」里下载和更新。跳过这一步只能打英文。
3. **开始打字**：短按语言键切换中英文，长按打开方案选单。布局、主题和字体在「键盘」「外观」里调整，设置页可以按名称或拼音搜索。

详细步骤见[第一次中文输入](https://sandyyur.github.io/Zhongzhou-Goose/guide/quick-start)。

## 主要功能

| | |
| --- | --- |
| [键盘](https://sandyyur.github.io/Zhongzhou-Goose/features/overview) | 分体、浮动、单手键盘；滑动与长按手势；[布局编辑器](https://sandyyur.github.io/Zhongzhou-Goose/features/editor/layout-editor)可在手机上编辑，也可用[电脑或局域网网页](https://sandyyur.github.io/Zhongzhou-Goose/features/online-editor)编辑 |
| [候选](https://sandyyur.github.io/Zhongzhou-Goose/features/candidate-window) | 工具栏候选栏、展开面板与浮动候选窗（可跟随光标）；万象方案可手动调整候选顺序 |
| [外观](https://sandyyur.github.io/Zhongzhou-Goose/features/theme/theme-editor) | 自定义、图片、随机与 Monet 主题，[图标主题](https://sandyyur.github.io/Zhongzhou-Goose/features/theme/icon-themes)，「水彩」「普蓝」成套主题，按键、候选、注释字体分别设置 |
| [语音与 AI](https://sandyyur.github.io/Zhongzhou-Goose/features/voice-input-js) | 外部语音应用与 JS 语音插件（内置通义千问、豆包、腾讯云）；[AI 文本助手](https://sandyyur.github.io/Zhongzhou-Goose/features/ai-assistant)；有道、哔哩哔哩翻译工具。云服务账号与密钥需自备 |
| [剪贴板](https://sandyyur.github.io/Zhongzhou-Goose/features/clipboard-sync) | 分组历史、搜索与编辑，可选远端同步 |
| [数据](https://sandyyur.github.io/Zhongzhou-Goose/features/backup-restore) | 完整备份与恢复（默认加密）；[Rime 方案更新](https://sandyyur.github.io/Zhongzhou-Goose/features/rime-enhancements#万象方案更新与高级设置)；可选的[输入统计](https://sandyyur.github.io/Zhongzhou-Goose/features/input-statistics)（默认关闭） |

### 万象 EVO 输入与更新

在「万象更新」选择 EVO 后，可组合勾选方案与资源、主词库和 DLM 模型，也可单独添加扩展词库。方案包包含 Lua 和 `data/` 下的转换数据。一次任务暂存所有选中资源，再按当前工作目录的保护规则安装和部署。

使用万象九键或 14 键方案时，在布局管理选择「万象IME」，或在输入方案卡片为对应方案绑定该键盘套装。左／右辅助栏启用 T9 模式后，空闲时显示独立符号列表，组字时按引擎能力显示音节选项；普通辅助栏按键不作为 T9 符号列表。候选窗口设置可以切换可读标签和二次筛选。编辑共键时按顺序填入字母，两个成员可分别左划、右划，长按可滑选成员。

在「启用的输入方案」点开方案行可读取该方案的选项。引擎暂不可用时可在列表重试；设置读取失败时可点该行重试。若提示「输入方案配置已改变」，重新打开列表后再修改。键盘上发起切换时，空格键显示「方案切换中」，完成后显示当前键面标签。

## 安装须知

- 正式版包名为 `io.github.sandyyur.zhongzhougoose`；Debug 版带 `.debug` 后缀，可与正式版共存，数据互相独立。
- 如果装过旧包 `org.fcitx.fcitx5.android.fx.rime`，新包会独立安装，不会覆盖旧包或自动迁移数据。请先在旧版[导出备份](https://sandyyur.github.io/Zhongzhou-Goose/features/backup-restore)并保存到应用目录之外，再在新版手动恢复。重新启用并选中新输入法，确认方案和数据正常后再决定是否卸载旧版。
- Rime 引擎已内置，不需要另装插件 APK；需要时可在「中州韵引擎 → 中州韵引擎设置 → 引擎变体」接入外部引擎。
- 与其他 Rime 输入法同时使用时，各自用独立的工作目录，通过同步目录交换词典。
- 隐私：输入统计默认关闭，密码、PIN 等敏感输入不计入；语音和 AI 的密钥加密保存，联网按插件逐个授权。

本项目沿用 [Fcitx5 for Android](https://github.com/fcitx5-android/fcitx5-android) 的键盘与设置界面，但引擎直连 Rime、不含 Fcitx 后端。包名、安装包、文档和反馈渠道都与上游不同，上游的发行版和群组不适用。

## 参与开发

代码默认分支为 `Zhongzhou-Goose`。开发前先读 [AGENTS.md](AGENTS.md)，改界面再读 [DESIGN.md](DESIGN.md)。手册、协议与验证记录在 `docs` 分支，入口是[维护手册](https://sandyyur.github.io/Zhongzhou-Goose/maintainer/DIRECT_RIME_MAINTAINER_GUIDE_zh-CN)。

代码 PR 和堆叠 PR 由 **PR CI** 按改动选择检查。应用 JVM 测试改动运行单测，界面改动增加 ARM64 Debug、lint 和前端设备回归，共享引擎或构建输入改动运行全套。`Select checks and test tools` 的日志列出本轮选择。提交 PR 前可在 Actions 手动运行 **PR CI**，引擎专项可在 **Direct Rime CI** 选择 `all` 或 `engine-smoke`。具体路径见[检查选择规则](tools/ci_pr_checks.py)。

默认分支的 Commit CI 验证代码并保留构建产物，不创建标签或 Release。维护者要发布时，在 [Actions → Commit CI](https://github.com/SandyYuR/Zhongzhou-Goose/actions/workflows/ci.yml) 选择 **Run workflow**，选默认分支并勾选 `publish_release`；`arm64-v8a`、`x86_64` 两个签名构建和 JVM 测试全部通过后才创建 Nightly 预发布版。

工具链为 Java 17、Android SDK 37、NDK `28.0.13004108`、CMake `3.31.6`，以 [Versions.kt](build-logic/convention/src/main/kotlin/Versions.kt) 为准。在仓库根目录构建 ARM64 Debug：

```sh
./prepare_personal_build.sh
./gradlew -PbuildABI=arm64-v8a :app:assembleFxDebug
python3 tools/verify-direct-rime-apk.py app/build/outputs/apk/fx/debug/*.apk
python3 tools/audit-direct-rime-link.py app/build/outputs/apk/fx/debug/*.apk
```

- JVM 测试：`:app:testFxDebugUnitTest`。非空的 `BUILD_ABI` 环境变量优先于 `-PbuildABI`，可用逗号分隔多个 ABI。
- Windows 使用 `gradlew.bat`。先执行 `git submodule update --init --depth 1 native/rime-prelude`，再执行 `gradlew.bat prepareRimeSdk` 下载并校验锁定的 Rime SDK。构建步骤和来源校验见 [native/README.md](native/README.md)。
- 在线开发：GitHub **Code → Codespaces**（建议 4 核 8 GB），首次启动会装好工具链并下载锁定的 Rime SDK；构建和测试分别对应 `bash .devcontainer/verify-build.sh` 与 `bash .devcontainer/test.sh`。
- 内置引擎为 [librime-evo](https://github.com/amzxyz/librime-evo)。在线源码构建自动获取 EVO 核心、Lua 和 Octagram 的最新 `main` 提交，同一轮的各 ABI 共用一份源码清单。指定版本复建与离线用法见[原生依赖说明](native/README.md)。
- 使用万象 EVO 时，在「方案更新 → 万象更新」选择「万象 EVO」。已部署方案的输入方式、辅助码和模糊音等选项位于「启用的输入方案」的对应方案行。候选长按可前移、后移或分别重置手动排序和自动调频。
- 维护者选项：`-PinputDiagnostics=true` 生成逐键性能诊断包，`-PdirectRimePrototype=true` 额外构建 `.lab` 引擎诊断包（`io.github.sandyyur.zhongzhougoose.lab`）；日常构建不需要。

## 致谢与许可

项目继承 [Fcitx5 for Android](https://github.com/fcitx5-android/fcitx5-android) 与 [fxliang 的 fx 分支](https://github.com/fxliang/fcitx5-android) 的前端成果。旧的 Fcitx 版本固定在标签 `v0-archive-fcitx-before-direct-20261019`，资料保留在[历史文档](https://sandyyur.github.io/Zhongzhou-Goose/legacy/)。

感谢 Fcitx5 for Android、fxliang、Rime、OpenCC 与所有贡献者。许可证见 [LICENSE](LICENSE)，第三方库清单见应用内说明。
