# V6Free 项目资料总览

更新时间：2026-09-20

本文是项目资料的长期索引。它只记录可复用的工程结论、目录用途、当前版本和
清理规则，不记录账号、密码、令牌、密钥或完整代理配置。

## 当前基线

- App：`USTB-V6 1.68`，`versionCode 73`
- Magisk 模块：`USTBV6 1.68`，`versionCode 73`
- Android 包名：`com.ustb.v6free`
- 模块 ID：`meizu18x_hotspot_keepalive`
- 测试设备：MEIZU 18X，Android 13，Magisk root
- 当前正式发布目录：`outputs/USTBV6-1.68/`
- 历史版本与哈希：`outputs/RELEASES.md`

当前产物：

```text
28736DA546B03F26A859260AD5521D4875684B53DA88A7C563D3D5DC086A59EE  USTB-V6-1.68.apk
AB2DE1CAF8D92616CDB6EC42661CB96F06C33046B4460D1C129689064C48EA3B  USTBV6-HotspotKeepalive-v1.68.zip
```

## 目录用途

| 路径 | 用途 | 是否属于当前构建 |
| --- | --- | --- |
| `v6free-apk/` | Android App、Magisk 模块、构建脚本、内置规则 | 是 |
| `outputs/USTBV6-1.68/` | 当前正式 APK、模块 ZIP、构建和真机验证记录 | 是 |
| `outputs/RELEASES.md` | 历史版本变化、哈希和产物保留策略 | 否，文档 |
| `docs/` | 按分析对象整理的系统、DNS、热点、稳定性和发布文档 | 否，文档 |
| `work/checkpoints/` | 源码级回滚点，保留关键改动前后的稳定状态 | 否，恢复资料 |
| `work/analysis/` | sing-box 1.14.0-lx 等第三方实现分析 | 否，参考资料 |
| `work/debug-145/` | 流量分析、sing-box 源码、配置和路由诊断材料 | 否，参考资料 |
| `work/audit-javac-*` | Java 编译审计和最终构建检查的临时结果 | 否，验证资料 |
| `work/verify-*`、`work/mumu-1.57/` | 真机、模拟器和版本验证记录 | 否，验证资料 |
| `work/screenshots/` | UI 演进和问题复现截图 | 否，历史资料 |
| `work/reference/` | 根目录原始研究文件、BKNetwork、Web UI、IPv6/Steam 工具等归档 | 否 |

根目录只保留项目入口、活动源码、输出目录和工作目录。独立研究材料统一归入
`work/reference/`，不再和正式构建目录混放。

## 核心设计

### 数据路径

1. 手机连接 `USTB-Student` 或其他 `USTB` 开头的校园 Wi-Fi。
2. 校园网提供原生 IPv6，模块通过 IPv6 建立 Cloudflare WARP/MASQUE 隧道。
3. 不能安全直连的流量经 `warp0` 送往当前测试出口香港 `HKG`。
4. 校园网只对 IPv4 计费，目标是让数据面和控制面都保持在全球 IPv6 路径上。

### DNS 分流

- `ustb.edu.cn`：校园 DNS，保持校内资源可解析。
- 用户直连域名：默认 `ustb.edu.cn`、`deepseek.com`，由公开 JSON 配置。
  匹配域名的 DNS 使用直连解析，连接直接走物理上行，不进入 WARP。
- `geosite-cn` 的 AAAA：阿里 IPv6 DNS，优先保留国内 IPv6 直连。
- `geosite-cn` 的其他查询：Cloudflare DNS through WARP，避免内地 IPv4
  CDN 经香港出口长期超时。
- 境外域名：Cloudflare DNS through WARP。
- 广告规则：先执行 `sniff`，再用 `hijack-dns` 把 DNS 查询交给 sing-box；
  广告域返回 `NXDOMAIN`，并对识别到的连接执行拒绝。

### 热点 IPv6

- 热点客户端使用 ULA 前缀 `fd42:7666:18a0::/64`。
- 模块发送 IPv6 RA，并在 `wlan1` 上执行策略路由。
- 这台 MEIZU 18X 内核不支持 `ip6tables -t nat` / NAT66，因此不要恢复旧的
  NAT66 设计。
- 当前已验证设计是 ULA 加 policy route、返回路由和 RA，而不是内核 NAT6。

### 稳定性策略

- 隧道未就绪或健康验证未通过时执行 fail-closed，避免热点客户端回落到 IPv4
  并产生计费流量。
- 健康检查使用多个 Cloudflare trace 端点。
- 热点、隧道和路由使用事件驱动加定时指纹兜底，避免漏掉网络切换事件。
- 校园门户会话失效时，App 使用加密保存的凭据限频自动重登。
- 广告过滤、校园认证、用户直连和国内分流有明确优先级；不再维护固定
  DeepSeek IP 例外。

## 已确认事实和常见误判

- 学校测试网络支持原生 IPv6；当前没有依赖 DNS64 才能工作的证据。
- 香港 `HKG` 是目前验证过的 WARP 出口，延迟和长连接稳定性仍有固有代价。
- `github.com`、`www.baidu.com` 当前可能没有 AAAA 记录，热点查不到 AAAA
  不等于 DNS 故障。
- 热点客户端没有收到 IPv6 DNS 地址时，仍可使用热点下发的 IPv4 DNS
  `192.168.236.101` 完成 A/AAAA 查询。
- 电脑显示“无 Internet”不一定代表热点数据面不可用，应以实际 DNS、TCP、
  HTTPS 和 IPv6 下载结果为准。
- 1.61 已实测：IPv6 trace 正常，10 MB IPv6 下载约 5.83 MB/s，20 次 IPv6
  ping 零丢包，平均约 5 ms。
- 1.62 已实测：热点客户端访问广告域返回 `NXDOMAIN`，`example.com`、
  `www.qq.com`、`api.deepseek.com` 仍可正常解析，热点 HTTPS 正常。
- 1.63 已实测：`ads.weixin.qq.com`、`adservice.qq.com` 返回解析失败；
  `weixin.qq.com`、`mp.weixin.qq.com` 返回 HTTP 200。CF 延迟按
  `HKG %4dms` 显示，速度统一保留一位小数，隧道、热点和 2 秒速度统计保持正常。
- 1.66 完成校园 DNS 自动发现和解析器失败切换；1.68 完成持久化、UI I/O、
  账号锁、事件监听清理和 watchdog 受控重启修复。
- 1.68 已在 MEIZU 18X 覆盖安装并冷启动，立即刷新、关闭/重启免流、直连规则
  保存和 watchdog 恢复均通过；未发现 App crash 或 ANR。
- 长时流式请求仍可能受香港出口和校园网络波动影响；出现一次超时不能直接
  判定模块失效，应结合健康状态、出口和重试结果判断。

## 版本演进摘要

| 版本 | 主要变化 |
| --- | --- |
| 1.21 / 1.23 | 多 IPv6 前缀探测、真实 HTTP 可用性检查、事件驱动路由恢复 |
| 1.31 至 1.33 | 国内域名 DNS 分路，解决国内 CDN 经香港出口超时 |
| 1.56 | IPv6 地址幂等、MSS 链修复、热点验证和可发布产物整理 |
| 1.57 | 引入热点 ULA、RA 和 NAT66 试验设计 |
| 1.58 | `sing-box` 脱离 brain 进程树，watchdog 和系统查询超时加固 |
| 1.59.1 | DeepSeek 过期内地 IP 重写和 CloudFront 边缘修复 |
| 1.59.2 | RA Hop Limit 修正，移除不可用的内核 NAT66，改用策略路由 |
| 1.60 | USTB SSID 选择、广告过滤、模块升级清理、单实例检查 |
| 1.61 | 健康恢复、启动宽限、路由指纹、热点规则修复和自动校园认证 |
| 1.62 | 调整 DNS 规则顺序，修复热点广告域名未返回 `NXDOMAIN` |
| 1.63 | 补充明确微信广告子域，速度小数格式、CF 对齐和 30 秒刷新 |
| 1.64 | 动态重启/关闭免流、公开直连 URL 配置、删除 DeepSeek 固定 IP 特例 |
| 1.65 | CF 刷新、重启过渡状态、重复重建和校园站直连回退修复 |
| 1.66 | 从当前 Wi-Fi 自动发现校园 DNS，并增加解析器失败切换 |
| 1.68 | 直连规则持久化、UI I/O、账号锁、事件监听清理和 watchdog 受控重启修复 |

详细哈希和产物状态见 `outputs/RELEASES.md`。

## 构建与验证

```powershell
powershell -NoProfile -ExecutionPolicy Bypass `
  -File .\v6free-apk\build.ps1 `
  -SdkRoot "D:\Applications\Code\Android\Sdk"
```

验证顺序：

1. 检查 APK 的包名、版本、v2/v3 签名和水印。
2. 检查模块 ZIP 的 `module.prop`、`v6brain.sh`、`watchdog.sh`、
   `sing-box`、`hotspot_helper.jar` 和规则集。
3. 核对源码、ZIP 内文件和设备安装版本的哈希。
4. 真机重启后检查网络、V6、热点、隧道、免流、门户和出口状态。
5. 热点客户端至少验证 DNS、IPv6 trace、下载和连续 ping。

## 保留与清理规则

- `outputs/` 只保留当前正式版本；旧版本信息先写入本文和
  `outputs/RELEASES.md`，再把旧 APK 和旧模块 ZIP 移出正式产物目录。
- `work/checkpoints/` 是可回滚源码状态，不按发布版清理。
- `work/analysis/`、`work/debug-145/` 是规则研究和故障分析依据，暂时保留。
- 日志、抓包、临时状态和凭据不得写入长期文档，也不得提交到公开仓库。
- 每次发布新版本时，沿用同样流程整理版本记录，避免再次堆积重复产物。

## GitHub 发布边界

仓库发布内容只包括：

- `v6free-apk/`：活动源码、资源和 Magisk 模块。
- `outputs/USTBV6-1.68/`：当前 APK、模块和验证记录。
- `docs/`：分类分析文档和索引。
- `outputs/RELEASES.md`、`PROJECT-MATERIALS.md`、`README.md`。

以下内容属于本机环境，不进入 GitHub：

- `work/` 中的分析、源码存档、验证日志、截图和参考项目。
- `AGENTS.md` 和本机 Codex/WorkRules 配置。
- `v6free-apk/build/`、`v6free-apk/dist/`、调试签名库和构建缓存。
- 账号、令牌、完整代理配置、设备日志和临时抓包。
