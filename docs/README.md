# USTB-V6 分析文档索引

本目录按“分析对象”拆分 USTB-V6 的工程资料。内容来自当前源码、关键检查点、
DNS 分路实验、历史版本差异、1.63 构建记录和真机验证结论，不包含账号、密码、
令牌、密钥、完整代理配置、设备日志或临时抓包。

## 当前基线

- App：`USTB-V6 1.63`，`versionCode 68`
- Magisk 模块：`USTBV6 1.63`，`versionCode 68`
- Android 包名：`com.ustb.v6free`
- Magisk 模块 ID：`meizu18x_hotspot_keepalive`
- 测试设备：MEIZU 18X，Android 13，Magisk root

当前产物：

```text
1C55EEDC0D5EBE5077BAA08CE1961A1AB8BD35003FA6B2B1A53C627C45C2E7CE  USTB-V6-1.63.apk
DDD47771600B921B3DA647201F315633D38638004AB9E3201E60E24F8E190B1B  USTBV6-HotspotKeepalive-v1.63.zip
4274AC5D5A9BF40A334D320E1D535A525FAB11FC69617C062714128995E20B74  v6brain.sh
```

## 文档地图

| 文档 | 分析对象 | 主要内容 |
| --- | --- | --- |
| [01-system-architecture.md](01-system-architecture.md) | 系统架构 | App、Magisk 模块、数据面、启动顺序、进程职责和不可破坏的约束 |
| [02-dns-routing-and-traffic-policy.md](02-dns-routing-and-traffic-policy.md) | DNS 与分流 | 校园 DNS、国内 IPv6 直连、WARP 回退、广告过滤和 DeepSeek 例外 |
| [03-hotspot-ipv6-and-tethering.md](03-hotspot-ipv6-and-tethering.md) | 热点与 IPv6 | ULA、RA、策略路由、转发、Android tethering 限制和历史方案取舍 |
| [04-stability-recovery-and-failure-modes.md](04-stability-recovery-and-failure-modes.md) | 稳定性 | 定时器、事件驱动、健康检查、恢复阈值、进程单实例和已消除的断流原因 |
| [05-app-ui-auth-and-status.md](05-app-ui-auth-and-status.md) | App 功能 | 状态模型、门户认证、流量统计、2 秒速率更新、UI 状态和自动重登 |
| [06-build-release-and-verification.md](06-build-release-and-verification.md) | 构建发布 | 工具链、构建内容、签名、哈希、真机检查、发布边界和清理规则 |
| [07-version-history-and-research-conclusions.md](07-version-history-and-research-conclusions.md) | 版本与研究 | 1.16 至 1.63 的演进、历史故障、网络研究和已确认结论 |

## 全局设计摘要

核心数据路径是：

```text
校园 Wi-Fi IPv6
  -> WARP / MASQUE（控制面与数据面均优先 IPv6）
  -> 香港 HKG 出口
  -> 境外资源或由香港出口可达的国内 CDN
```

设计目标有三条：

1. 数据面和控制面尽量不产生校园网 IPv4 计费流量。
2. 国内域名优先保留可用的 IPv6 直连，只有必要时才经香港出口。
3. 隧道未就绪或健康验证失败时阻断热点转发，避免客户端回落到 IPv4 计费。

阅读具体问题时应先判断它属于哪一层：校园 Wi-Fi 与认证、IPv6 地址发现、
sing-box 隧道、DNS 解析、分流路由、热点转发、App 状态显示，还是表面上的
“Cloudflare trace 延迟”。这些层次不能相互替代。

## 常见误判

- Cloudflare trace 延迟正常，不代表百度、B 站等国内网页一定流畅。
- 手机有校园 IPv6，不代表热点客户端一定拿到可路由的全局 IPv6。
- 热点客户端没有 IPv6 DNS，不代表 DNS 已失效；热点仍可能提供可用的 IPv4
  DNS，由手机上的 sing-box 完成后续分流。
- `github.com`、`www.baidu.com` 当前可能没有 AAAA 记录，查询不到 AAAA
  不等于学校或热点 DNS 故障。
- “系统显示无 Internet”不等于 `warp0` 数据面一定不可用，应以 DNS、TCP、
  HTTPS 和 IPv6 实际传输结果为准。
- 香港出口可以提供稳定的 IPv6 免流路径，但跨境 RTT、长连接和流式响应仍会
  受到校园网络与 Cloudflare 路径波动影响。
- 广告过滤同时包含 DNS 返回 `NXDOMAIN` 和连接层拒绝。DNS 部分依赖
  `sniff` 先识别协议，再执行 `hijack-dns`。

## 安全与发布边界

本目录只记录可复用结论。以下内容不进入仓库：

- 校园账号、密码、WARP 身份、私钥、令牌和完整配置。
- 设备序列号、精确设备状态、日志和临时抓包。
- 构建缓存、调试签名库、工具链路径和本机环境文件。
- 历史检查点中的重复过程记录；发布时只提炼稳定结论。
