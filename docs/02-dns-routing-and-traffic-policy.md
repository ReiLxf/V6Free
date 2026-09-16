# DNS、分流与流量策略

## 设计目标

分流要同时满足两个目标：

- 国内 IPv6 可直连时保留直连，降低延迟并避免所有流量绕香港。
- 国内仅有 IPv4、且源站经香港不可达时，改为通过 WARP 获取出口可达的 CDN
  地址；整个过程仍封装在 IPv6 隧道内，不产生校园 IPv4 计费。

## DNS 服务器角色

当前配置包含四类解析路径：

| 角色 | 用途 |
| --- | --- |
| 校园 DNS | 解析 `ustb.edu.cn` 和校内资源 |
| 阿里 IPv6 DNS | 解析 `geosite-cn` 的 AAAA，保留国内 IPv6 直连 |
| WARP HTTPS DNS | 解析 DeepSeek 和一般境外域名，获得香港出口可达的 CDN |
| WARP UDP DNS | 解析国内非 AAAA 查询和默认境外查询 |

另有一组本地 hosts 规则，只用于固定 DeepSeek API 的已知可达边缘。

## DNS 规则优先级

从高到低：

1. `ustb.edu.cn`：校园 DNS。
2. `api.deepseek.com`：本地固定 hosts。
3. `deepseek.com` 其他域名：WARP HTTPS DNS。
4. 广告和追踪规则：返回 `NXDOMAIN`。
5. `geosite-cn` 的 AAAA：阿里 IPv6 DNS。
6. 其他 `geosite-cn` 查询：WARP DNS。
7. 默认：WARP DNS。

解析策略为 `prefer_ipv6`。这只表示解析器优先选择 IPv6，不表示所有域名都有
AAAA，也不表示所有 IPv6 地址都可直连。

## 连接路由优先级

连接阶段的规则顺序：

1. DNS 流量劫持到 sing-box。
2. 对 TLS/QUIC 域名和已知过期 DeepSeek 地址做 `override_address`。
3. 私有地址直连。
4. 广告域名拒绝。
5. 匹配 `geoip-cn` 且目的地址为 IPv6 时直连。
6. 其他流量走 `warp-masque`。

私有地址直连用于校园和热点本地通信。国内 IPv4 不直连，原因是直接向校园
IPv4 发送会改变免流边界。

## 国内域名为何不能全部走阿里 DNS

历史实现让所有 `geosite-cn` 查询都走国内 DNS。结果是：

- A 记录经常返回内地源站或内地 CDN。
- 内地 IPv4 经香港 WARP 连接时大量超时。
- Cloudflare trace 延迟仍然正常，形成“trace 很快但网页很慢”的误判。

修复后只在 AAAA 查询上保留国内 DNS：

- 国内 IPv6 目的地址可以直连，降低延迟。
- 国内 IPv4 域名改由 WARP DNS 返回香港出口可达的 CDN。
- 所有非直连流量仍走 IPv6 WARP 隧道。

实测对比：

- 修复前同一隧道日志累计出现 51 次 `context deadline exceeded`。
- 热点客户端在线时，修复后 60 秒采样只新增 2 次。
- 百度使用香港可达 CDN 后，TLS 约 0.18 秒，首包约 0.23 秒。

## 广告过滤

内置三套不可变规则快照：

- `geosite-category-ads-all`
- AdBlock Filters for sing-box
- anti-AD

行为：

- 先通过 `sniff` 把 UDP/TCP 53 流量识别为 DNS，再执行 `hijack-dns`，
  否则查询会绕过 sing-box DNS 规则直接送往上游。
- DNS 命中后返回 `NXDOMAIN`。
- 已识别的连接在分流前拒绝。
- 校园认证、私有网络和关键 API 例外优先于广告拒绝。
- 规则集随模块打包，启动时不依赖 GitHub 在线可用性。

规则来源、上游修订和哈希记录在 `v6free-apk/RULES-SOURCES.md`。

### 微信广告边界

现有规则快照已经覆盖 `ad.weixin.qq.com`、`adsview.qq.com` 和
`adsclick.qq.com`。1.63 另外显式拦截以下明确广告子域：

- `ads.weixin.qq.com`
- `adservice.qq.com`

不会拦截 `weixin.qq.com`、`mp.weixin.qq.com`、`res.wx.qq.com`、
`mmbiz.qpic.cn` 等正文、图片和小程序基础域名。朋友圈广告还有部分内容与正文
接口或素材同域，DNS 层只能减少广告请求，不能保证所有广告位都消失。

## DeepSeek / Codex 例外

问题原因不是简单的“DNS 失败”，而是解析结果和香港出口路径不匹配：

- 部分客户端缓存了旧的内地边缘 IP。
- 该地址真实存在，但经香港 WARP 访问容易卡住。
- 普通 UDP 解析可能返回经香港路径不稳定的 EdgeOne 节点。

处理方式：

- `api.deepseek.com` 使用本地验证过的边缘集合。
- 其他 `deepseek.com` 域名使用 WARP HTTPS DNS。
- 对已嗅探到的 API 域名和已知旧地址执行连接层地址重写。

验证结果：

- 24/24 次真实请求完成 TLS/HTTP 传输并返回 HTTP 401；401 表示身份未带或已
  失效，不代表传输失败。
- TLS 阶段约 0.12 至 0.19 秒，总请求约 0.32 至 0.44 秒。

这类例外不应扩展成任意网站固定 IP 名单。固定 IP 会失效，规则应优先使用
域名、规则集和可验证的动态路径。

## 直连与隧道矩阵

| 流量类型 | 解析 | 连接 | 原因 |
| --- | --- | --- | --- |
| 校园域名 | 校园 DNS | 直连 | 保留校内可达性 |
| 国内域名 AAAA | 阿里 IPv6 DNS | 直连 | 国内 IPv6 可达且低延迟 |
| 国内域名其他记录 | WARP DNS | WARP | 内地 IPv4 经 HKG 常不可达 |
| 境外域名 | WARP DNS | WARP | 保持控制面和数据面在 IPv6 隧道 |
| 广告域名 | NXDOMAIN | 拒绝 | 阻断广告和追踪 |
| 私有地址 | 不适用 | 直连 | 校园和热点本地通信 |
| DeepSeek API | 固定可达边缘 | WARP | 规避过期边缘和错误 CDN |

## 诊断要点

- “trace 延迟”只代表 Cloudflare 路径，不代表网页性能。
- 国内域名没有 AAAA 是正常现象，应检查 A 记录和 HTTPS 实际结果。
- 出现 `context deadline exceeded` 时先判断目标是国内 IPv4 还是境外资源。
- 不应为了消除个别超时直接开放国内 IPv4 直连。
- 修改 DNS 规则后，必须同时验证解析结果、连接出口、热点客户端和流量计量。
