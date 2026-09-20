# V6Free 免流项目工作区

本仓库是“V6Free / USTB-V6 校园免流助手”的完整工作区，包含 Android App、
Magisk 模块源码、构建产物、源码回滚点和研究资料。

当前正式版本为 `1.68`，`versionCode 73`。项目概览、目录用途、核心设计和
清理规则见 [`PROJECT-MATERIALS.md`](PROJECT-MATERIALS.md)。
按分析对象整理的技术文档见 [`docs/README.md`](docs/README.md)。

## 目录

- `v6free-apk/`：Android App、Magisk 模块和构建入口。
- `outputs/`：正式产物和历史版本记录；当前以 1.68 APK 与模块 ZIP 为基线。
- `docs/`：按系统架构、DNS、热点、稳定性、UI、构建和版本演进分类的分析文档。
- `work/checkpoints/`：关键改动前后的源码回滚点。
- `work/analysis/`、`work/debug-145/`：sing-box、MASQUE、路由和抓包分析材料。
- `work/reference/`：根目录原始研究文件、BKNetwork、Web UI、IPv6/Steam 工具等归档。

## 复现要点

- 免流核心：把校园网流量经 WARP/MASQUE 走 IPv6 隧道，使上行不产生 V4 计费流量。
- 热点 IPv6 使用 ULA 加策略路由，不使用本机内核不支持的 NAT66。
- 国内 AAAA 优先直连，国内其他查询和境外流量通过 WARP 香港出口。
- 直连域名由公开 JSON 管理，默认包含 `ustb.edu.cn` 和 `deepseek.com`。
- 历史版本、哈希和变更摘要见 [`outputs/RELEASES.md`](outputs/RELEASES.md)。
- 构建依赖：Android SDK 34 + JDK；`v6free-apk/assets/sing-box-lx.gz` 已随仓库打包。

## 构建与使用

见 [`v6free-apk/README.md`](v6free-apk/README.md)。

账号、密钥、完整代理配置、日志和临时抓包只保留在私有工作区，不写入公开记录。

## GitHub 仓库内容

GitHub 仓库保存活动源码、项目文档和当前正式产物：

- `v6free-apk/` 源码、资源和 Magisk 模块。
- `outputs/USTBV6-1.68/` 当前 APK、模块和验证记录。
- `outputs/RELEASES.md` 历史版本记录。
- `docs/` 分类分析文档。
- `PROJECT-MATERIALS.md` 项目资料总览。

以下本机工作环境不会上传：

- `work/` 中的分析、回滚存档、调试日志和参考项目。
- `AGENTS.md` 等本机协作配置。
- `v6free-apk/build/`、`dist/`、调试签名库和临时缓存。
- 账号、令牌、完整代理配置和其他本地凭据。
