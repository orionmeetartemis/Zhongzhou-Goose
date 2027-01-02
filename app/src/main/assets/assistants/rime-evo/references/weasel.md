# Windows 小狼毫与万象前端

确认实际运行的产品。官方小狼毫默认使用 `%APPDATA%\Rime`，可通过托盘打开用户文件夹。万象 Windows 前端默认使用 `%APPDATA%\wanxiang-ime`，运行 `WanxiangServer.exe` 和已注册的 `wanxiang.dll`。迁移时从迁移工具或托盘打开实际目录，核对共享目录、用户补丁和通用的 `weasel.yaml` 文件名。切换发行版后，旧服务仍运行或路径指向旧数据时，重启与配置编辑可能作用于不同进程。 [万象 Windows 迁移指南](https://github.com/amzxyz/wanxiang-ime/blob/wanxiang/docs/windows/migration.md)

万象使用 EVO [面板快照](panel.md)。行内预编辑只影响应用中的编辑文本，提示和辅助项由前端另行绘制。移植到官方小狼毫时先探测接口，不能假设支持 EVO 面板。

## 调整候选窗

在用户数据目录的 `weasel.custom.yaml` 写 `patch`，再用该前端重新部署。

```yaml
patch:
  "style/horizontal": true
  "style/inline_preedit": true
  "style/font_face": "Microsoft YaHei UI"
  "style/font_point": 14
  "style/layout/candidate_spacing": 10
  "style/color_scheme": reading_light
  "preset_color_schemes/reading_light":
    name: 阅读
    color_format: argb
    back_color: 0xFFF7F7F7
    text_color: 0xFF202124
    candidate_text_color: 0xFF202124
    hilited_candidate_back_color: 0xFFE3EEFF
    hilited_candidate_text_color: 0xFF0B3470
```

`layout` 调整边距、间距和边框，高亮字色和背景色使用各自字段。颜色在 `argb` 为 `0xAARRGGBB`，默认 `abgr` 为 `0xAABBGGRR`，`rgba` 为 `0xRRGGBBAA`。`style/color_scheme_dark` 可选第二套预设。候选、注释和编号可以有各自字体，按实际前端版本核对字段，在不同 DPI 和包含罕见字的候选上检查字体回退。单方案样式通过该方案补丁中的 `style` 覆盖相应配置。每页候选数来自方案 `menu/page_size`。 [小狼毫定制文档](https://github.com/rime/weasel/wiki/Weasel-%E5%AE%9A%E5%88%B6%E5%8C%96)

应用规则写入 `weasel.custom.yaml`，以实际进程文件名测试。例如：

```yaml
patch:
  "app_options/notepad.exe/ascii_mode": true
```

按应用控制内嵌预编辑时使用前端支持的选项，如 `inline_preedit`。测试浏览器输入框、终端、系统文本编辑器等目标应用时，分别看组合串所在位置、候选窗位置和通知。应用只给内嵌编辑范围时，先将光标移出选区再验证前文。

## EVO 接入检查

- 输入与候选。从已加载 DLL 读取扩展接口可用性。候选编辑先问内核，确认不可编辑的滤镜候选、混合词、纠错和补全不会因右键操作改变高亮。履历中的快捷键以目标编辑器和当前选项为准。
- 光标前文。获取组合区以外的上下文，带上可用性和选区信息。异步结果须匹配当前会话和光标。旧服务的会话状态可在切换窗口或重新合成时清除。内核用前文决定英文空格和 `contextual_code`，候选窗不需要自行解释词库规则。
- 部署与通知。托盘的部署动作应调用该发行版的部署入口。把开始、结束及失败提示绑到相应维护批次，查询内核的部署和预热接口时检查版本。进程可能装载前一次部署的文件，验收时用一个当前运行的会话试打。
- 发布。核对 Windows 架构、SDK 的内核提交及插件构建。基础方案返回正确仍需要 Windows 宿主验证，候选 UI、TSF 光标、热键及多会话可在设备上逐项回放。

通用字段的基准是 [官方 weasel.yaml](https://github.com/rime/weasel/blob/master/output/data/weasel.yaml)。内核侧与前端的详细分工见[部署与接入](deployment.md#运行时-api-的边界)。
