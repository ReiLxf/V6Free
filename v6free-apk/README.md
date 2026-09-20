# USTB-V6

Android + Magisk 项目：把校园网流量经 WARP/MASQUE 走 IPv6 隧道，在计费规则上实现免流；同时把手机当作无线热点转发，做到“手机连校园 WiFi，再把 WiFi 以热点形式分享”。

## 原理

- 校园 IPv6 免计费：数据面走 WARP（MASQUE over IPv6），控制面回连 Cloudflare 也走 IPv6，因此上行不产生 V4 计费流量。
- 兼容仅下发 on-link 前缀、不提供 SLAAC 的校园 RA：模块自动发现 IPv6 前缀并生成 EUI-64 全局地址。
- 国内可达性优先：geosite-cn 域名的 AAAA 查询走阿里 IPv6 DNS；解析到中国 IPv6 的目的地址走校园原生 IPv6 直连。仅有 A 记录的国内域名改用隧道内 Cloudflare DNS，取得香港出口可访问的 CDN 地址后仍走 WARP，避免国内源站 IP 经香港长期超时，同时不漏出 V4 计费流量。
- 热点中继：Magisk 模块把已认证的校园网 WiFi 通过热点转发，其他设备接入后流量同样走 IPv6 隧道。
- 广告过滤：内置 geosite、AdBlock Filters 与 anti-AD 三套广告域名规则集，DNS 查询返回 NXDOMAIN，并在分流阶段拒绝已识别的广告/追踪域名连接。
- 默认阻断：热点只有在隧道就绪且 WARP 健康验证通过后才放行；故障时自动阻断转发，避免回落 V4 产生计费。
- DNS 分流：热点 DNS 经 sing-box 劫持，USTB 域名走校园解析，国内 AAAA 走阿里解析，国内其他查询与境外域名走 WARP。
- 免流出口状态：显示 Cloudflare trace 返回的三字码（例如 `HKG`），`---` 表示未生效。

## 功能

- 动态“重启免流/关闭免流”按钮；全部正常时显示关闭，异常时显示重启。
- “直连URL”按钮：添加、查看和删除不走 WARP 的域名。
- 公开直连配置：`Download/USTBV6/direct-rules.json`；说明见同目录
  `README.md`。
- 状态面板：网络、V6、热点、出口（2x2）。
- 免流流量统计：各方向（v4/v6 上/下行）当前速度与累计。
- 实时速率：模块每 2 秒写一次计数差值，App 每 2 秒只读本地状态，速度统一保留一位小数，避免刷新被校园网/探测请求拖住。
- Cloudflare 延迟：优先显示模块健康检查的平均 HTTPS 往返和出口三字码，格式为 `HKG %4dms`，例如 `HKG  100ms`、`HKG 1000ms`；正常显示值每 30 秒更新，点击该行会同时刷新状态、速度并触发一次手动探测。
- 校园网认证：控制区“认证”按钮打开统一风格的账号/密码弹窗；成功后加密保存最近一次凭据并在认证格显示“认证成功”，失败显示“认证失败”，状态保持 60 秒。
- 广告过滤：随模块规则集启用，无需额外配置；校内认证和国内分流规则优先于过滤规则执行。规则来源与快照哈希见 `RULES-SOURCES.md`。
- WARP 账号自检：App 定期检查账号有效性并刷新动态入口；模块连续恢复失败时会请求 App 重新注册。
- V6 状态：只有当前网络的真实外部 IPv6 探测成功才显示绿色；仅有地址或没有出口时分别显示“V6 本地”“V6 未通”。
- 网络认证状态：校园门户实时重定向联网请求时，显示橙色“网络未认证”。
- 校园网本月流量读取。
- 后台服务、日志写入本地文件。
- 横屏优化（居中布局、自动隐藏系统栏）。

## 目录

- `src/` Android 源码（无 root，通过模块交互）。
- `magisk-module/` Magisk 模块：`v6brain.sh` 为常驻入口，负责路由、计数、热点保活和 fail-closed；`src/HotspotStarter.java` 在构建时生成热点辅助 DEX。
- `assets/` sing-box 二进制与路由集。
- `res/` Android 资源。
- `build.ps1` 一键构建（javac + aapt2 + d8 + apksigner）。

## 构建

需要 Android SDK 34、JDK 17+。脚本默认使用 `D:\Applications\Code\Android\Sdk`，可用 `-SdkRoot` 覆盖。

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
```

产物：

- `dist/USTB-V6-1.68.apk` — 安装包
- `dist/USTBV6-HotspotKeepalive-v1.68.zip` — Magisk 模块

## 使用

1. 手机已 root（Magisk）。
2. 安装 APK，在 Magisk 中刷入模块 zip 并重启。
3. 打开 App，连上校园网 WiFi，点“重启免流”。
4. 状态面板显示有效的 Cloudflare 出口三字码即免流生效，可开热点分享。
5. 需要让某个域名绕过免流时，点“直连URL”编辑配置，再点“立即刷新”。

> 说明：WARP 账号在首次运行时会尝试自动注册；`masque_account.json` 保存本地账号。免流是否生效取决于校园网的 IPv6 与计费策略。
