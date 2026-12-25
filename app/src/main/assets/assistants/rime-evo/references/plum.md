# Plum 配方与方案发布

Plum 安装方案来源和运行资产，EVO 编译和解释方案。发布前为目标前端声明所需内核及插件版本。安装标准包得到的普通 librime 会按自己的部署规则工作，EVO 的具名资源和原生组件需要对应的部署程序。可继续提供方案压缩包，用同一份源便于验证两种交付入口。

## 确认版本和使用的目录

```sh
rime --version
rime env
rime list -l
```

Plum 2 的命令是 `rime`。用 `rime env` 看解释后的目录和宿主。隔离配置可用全局 `--workspace` 或 `--profile`，检查 `pkg/` 下载缓存、`src/` 配置与编译输入、`stage/` 运行资产、`target/` 发布结果。命令行覆盖环境变量、工作区 profile 和内置默认值。选 `--frontend auto` 时，先确认其发现的实际用户目录和部署工具。自定义的万象前端可用明确路径，按照前端自己的部署方式完成最后一步。

安装接受名录短名、仓库 `owner/repo@ref`、子配方 `owner/repo:extra` 和本地路径。包从 `recipe.toml` 读取依赖和资产规则，子配方可另放 `extra.recipe.toml`。通过命令行尾随 `schema=方案ID` 传入已声明参数，模板用 `{schema}` 展开。用 `rime list -l` 核对可选参数和值。旧 Plum 的入口是 `rime-install`，旧式配方及参数表达要按实际工具版本处理。

## 显式列出 EVO 的资产

默认分流包含根目录方案 YAML 和常见字表，以及普通 Lua、OpenCC 和 `.gram` 资产。有 `[install]` 的配方会以自定义清单覆盖默认分流。EVO 项目通常还有 `dicts/`、`data/`、Rewrite 源文本、分离的英文词典和模型，完整核对其声明路径。辅助码和 Rewrite 的编译输入从源侧提供，用户自定义短语、运行时 Lua 和模型按资产方式进入 staging。模型压缩包先按发布约定解出真实文件，部署日志能定位 `grammar/language` 对应的模型才算装载。

```toml
[recipe]
id = "evo-example"
name = "EVO 示例方案"

[install]
source = ["*.schema.yaml", "*.dict.yaml", "dicts/**", "data/**", "notes.txt"]
assets = ["lua/**", "*.dlm"]

[[steps]]
add = "evo_example"
```

用 `dependencies` 声明依赖方案的配方，以 `[[steps]]` 有序执行 `add`、`select`、`patch` 或子配方。上一例用 `add` 加入方案菜单。面向用户安装时避免选入无关样例、维护目录、用户数据库和设备同步快照，个人 `*.custom.yaml` 仅在个人配方中显式放行。

名录可给仓库提供可读短名，并索引 `provides = ["schema:evo_example"]` 等资产。依赖缺失或有多份候选时先核对生效名录，再给配方写明确依赖。团队可在 `catalog.toml` 的 `[recipes.<id>]` 中固定来源，私有工作区的目录及宿主选择写在 `config.toml` 的 `[profile.<name>]`。工作区的 `installed.toml` 用于工具记录安装状态，方案版本通过配方或发布 tag 指定。

## 隔离和交付验证

先在新工作区执行下载和安装，可用 `rime download` 与 `rime install --no-download` 分开验证缓存。再使用目标 EVO 部署程序编译、回放原码，并核对用户实际应获得的方案、插件和资产。已有用户配置的覆盖行为应在第二份隔离配置中重试。有相同资源的两个方案同时安装时，检查是否共享同一个源文件和兼容的声明。发布前保留配方 tag、方案和内核版本、部署结果以及最小回放。

工具能力与字段参见 [Plum 官方入门](https://rime.im/blog/rime-recipe-manager/) 和 [rime-cli 配方格式](https://github.com/lotem/rime-cli/blob/master/docs/formats.md)。
