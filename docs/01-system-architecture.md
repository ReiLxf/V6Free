# 系统架构与数据路径

## 目标

USTB-V6 把手机连接到的校园 Wi-Fi 转成两类能力：

1. 手机自己通过 WARP/MASQUE over IPv6 访问外部网络。
2. 其他设备连接手机热点后，共享同一条智能分流和免流路径。

项目不是普通 VPN 客户端。它同时处理校园 IPv6 地址发现、TUN 路由、DNS
分流、热点 RA、Android tethering 防火墙、门户认证、流量计量和故障恢复。

## 组件

### Android App

主要职责：

- 渲染状态、控制开关和流量面板。
- 读取模块发布的状态文件，不直接修改系统路由。
- 发现校园 Wi-Fi 和真实 IPv6 可用性。
- 生成 WARP/MASQUE 配置并管理本机 WARP 账号生命周期。
- 调用校园门户认证客户端，并使用 Android Keystore 加密保存最近一次凭据。
- 通过模块控制文件发送开关、刷新、重注册和认证恢复请求。

主要源码：

- `MainActivity.java`：UI、横竖屏布局、认证弹窗、按钮状态和显示格式。
- `MonitorService.java`：前台状态服务、网络回调、状态文件监听和自动认证。
- `NetworkProbe.java`：Wi-Fi、门户、IPv6、Cloudflare trace、校园流量探测。
- `WarpMasque.java`：WARP 账号注册、刷新、sing-box 配置生成。
- `CampusAuthClient.java`：校园门户登录与状态确认。
- `CampusAuthStore.java`、`AccountConfigManager.java`：加密存储和账号刷新。
- `ModuleBridge.java`、`ShellUtil.java`：与 Magisk 模块交换文件和控制命令。

### Magisk 模块

主要职责：

- 管理 `v6brain.sh` 单实例和 watchdog。
- 发现校园 IPv6 前缀并生成 EUI-64 全局地址。
- 启动和守护 `sing-box`。
- 安装表 2022 的 IPv4/IPv6 路由和策略规则。
- 维护热点转发、DNS、MSS、fail-closed 和热点 RA。
- 计算流量计数、持久化开机时间和发布 `status.json`。

主要文件：

- `service.sh`：模块启动入口和升级清理。
- `watchdog.sh`：独立守护，确保控制器存在且不会被 sleep 或热重载卡死。
- `v6brain.sh`：核心控制器。
- `src/HotspotRaDaemon.java`：热点 IPv6 RA 守护。
- `src/HotspotStarter.java`：请求 Android 重新启动 tethering。
- `bin/sing-box`：数据面二进制。
- `etc/rules/*.srs`：geoip、geosite 和广告过滤快照。

## 数据面

```mermaid
flowchart LR
    A[校园 Wi-Fi IPv6] --> B[sing-box MASQUE]
    B --> C[WARP]
    C --> D[HKG 出口]
    D --> E[境外资源]
    D --> F[对 HKG 可达的国内 CDN]

    G[手机应用] --> H[warp0]
    I[热点客户端] --> J[手机 tethering]
    J --> H
    H --> B
```

关键设计：

- MASQUE 入口绑定物理 Wi-Fi 网卡，并使用 direct mark，避免隧道端点再次被
  `warp0` 捕获形成自路由。
- `warp0` 使用 `auto_route: false`，由模块显式安装路由和策略规则，避免
  Android 各网络命名空间下的自动路由失败。
- 默认流量导入 `warp-masque`；只有已验证的国内 IPv6 目的地址才直连。
- 私有地址直连，不走 WARP 公共出口。
- 隧道未通过健康验证时，热点客户端流量被阻断，而不是允许 IPv4 漏出。

## 控制面

App 与模块通过共享目录交换状态：

- `config.json`：App 生成、模块读取的 sing-box 配置。
- `status.json`：模块生成、App 展示的运行状态和计数。
- `ctl`：App 写入控制命令，例如开关、刷新和账号刷新请求。

控制面采用“文件状态 + 事件通知 + 定时兜底”的组合：

- App 监听状态文件，变化后立即渲染。
- 模块监听网络和文件事件，事件合并后重建需要恢复的状态。
- 低频轮询只作为事件丢失时的兜底，而不是唯一刷新机制。

## 启动顺序

正常冷启动顺序：

1. Magisk 启动 `service.sh`，必要时清理旧版本运行时状态。
2. `watchdog.sh` 建立唯一控制器监督关系。
3. `v6brain.sh` 获取单实例锁，读取启用状态和持久化基线。
4. 等待校园 Wi-Fi、IPv6 默认路由和物理上行就绪。
5. 枚举可用 IPv6 `/64` 前缀，为每个候选前缀生成 EUI-64 地址，并通过真实
   IPv6 探测挑选有效源地址。
6. 启动 `sing-box`，建立 `warp0` 和 MASQUE 隧道。
7. 安装表 2022 的默认路由、策略规则、MSS 和热点转发规则。
8. 异步验证 Cloudflare trace、WARP 状态和出口 colo。
9. 健康验证通过后放行热点转发；失败达到阈值时执行 fail-closed 并恢复。

冷启动时 `v6brain.sh` 会持续刷新状态，防止独立 watchdog 把较慢的初始化误判
为控制器卡死。

## 进程模型

- 只允许一个活动 `v6brain.sh`。
- `watchdog.sh` 负责拉起控制器，不直接承担全部路由逻辑。
- watchdog 受控重启时写入临时所有者标记，使旧控制器清理自身数据面但保留
  watchdog；替代控制器启动后再恢复已启用状态。
- `sing-box` 由控制器启动，并脱离控制器进程树，避免控制器热重载时无故终止
  数据面。
- 启动和生产新 `sing-box` 时会记录 tunnel generation，防止旧 worker 的结果
  覆盖新隧道。
- worker 使用带所有者信息的锁，旧任务不能删除新任务的临时目录。

## 不变量

后续修改应保持以下不变量：

1. 不以国内 IPv4 直连换取低延迟，除非明确改变计费边界。
2. 不在不支持 `CONFIG_NF_NAT_IPV6` 的内核上恢复 NAT66。
3. 不让 MASQUE 端点重新进入 `warp0`。
4. 不在隧道不健康时无条件放行热点转发。
5. 不让多个控制器同时清理或重建路由。
6. 不用单次 Cloudflare trace 成功代替真实网页和长连接验证。
7. 不把 App 的高频 UI 轮询重新变成网络慢探测。
