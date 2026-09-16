# 构建、发布与验证

## 构建环境

- Android SDK 34。
- JDK 17 或更高版本。
- PowerShell。
- 项目构建入口：`v6free-apk/build.ps1`。

默认 SDK 路径可以覆盖。构建脚本先验证版本一致性：

- `AndroidManifest.xml`
- `BuildInfo.java`
- `magisk-module/module.prop`

三者不一致时直接终止构建。

## 构建流程

1. 解析并校验 App 和模块版本。
2. 使用 `javac` 编译 Android Java 源码。
3. 使用 D8 生成 App DEX。
4. 使用 `aapt2` 编译和链接资源。
5. 将 DEX 和资源打入基础 APK。
6. 使用 `zipalign` 对齐。
7. 使用 `apksigner` 生成 v2/v3 签名 APK。
8. 编译热点辅助 Java 源码并生成 `hotspot_helper.jar`。
9. 复制 sing-box、规则集、脚本和模块元数据。
10. 生成 Magisk 模块 ZIP。

## 产物

```text
USTB-V6-1.63.apk
USTBV6-HotspotKeepalive-v1.63.zip
```

APK：

- 包名：`com.ustb.v6free`
- 版本：`1.63`
- versionCode：`68`
- 使用 v2/v3 签名验证。

模块：

- 名称：`USTBV6`
- ID：`meizu18x_hotspot_keepalive`
- 版本：`1.63`
- versionCode：`68`
- 包含 `module.prop`、`v6brain.sh`、`watchdog.sh`、`sing-box`、
  `hotspot_helper.jar`、五套规则和规则来源说明。

内置 `sing-box` 约 57 MB，低于 Git 单文件 100 MB 硬限制，但高于 GitHub
建议的 50 MB。不要在仓库其他路径复制同一二进制。

## 当前哈希

```text
1C55EEDC0D5EBE5077BAA08CE1961A1AB8BD35003FA6B2B1A53C627C45C2E7CE  USTB-V6-1.63.apk
DDD47771600B921B3DA647201F315633D38638004AB9E3201E60E24F8E190B1B  USTBV6-HotspotKeepalive-v1.63.zip
4274AC5D5A9BF40A334D320E1D535A525FAB11FC69617C062714128995E20B74  v6brain.sh
```

## 静态验证

发布前至少执行：

1. Shell 脚本 `bash -n` 或 `sh -n`。
2. APK 包名、版本、v2/v3 签名验证。
3. 模块 `module.prop` 与 App 版本核对。
4. ZIP 必需文件清单核对。
5. 源码、打包 ZIP 内脚本和设备安装脚本哈希核对。
6. 敏感信息扫描。
7. Git 状态检查，确认未提交日志、账号、密钥和构建缓存。

## 真机验证

1. 覆盖安装 APK，确认版本号和签名。
2. 在 Magisk 中刷入模块，完成重启和 `modules_update` 切换。
3. 确认 `v6brain.sh`、`watchdog.sh` 和 `sing-box` 运行且为单实例。
4. 检查校园 Wi-Fi、门户状态、IPv6、热点、隧道、免流和 HKG。
5. 检查表 2022 的 IPv4/IPv6 默认路由和策略规则。
6. 连接至少一个热点客户端，验证 DNS、IPv6 trace、双栈 HTTPS。
7. 做 10 MB 下载和连续 ping。
8. 观察至少 60 秒状态稳定性。
9. 验证关闭、重开、网络切换和门户恢复。

1.63 的验证样本：

- APK 覆盖安装后版本为 `1.63 / versionCode 68`。
- 运行配置包含明确的微信广告子域 `NXDOMAIN` 和连接拒绝规则。
- `ads.weixin.qq.com`、`adservice.qq.com` 解析失败。
- `weixin.qq.com`、`mp.weixin.qq.com` 返回 HTTPS `200`。
- CF 延迟使用 `HKG %4dms` 格式，速度统一保留一位小数，热点和隧道状态保持正常。

1.61 的历史性能样本：

- 一个热点客户端。
- 状态连续 60 秒保持健康。
- Cloudflare 延迟 139 至 167 ms。
- 出口 HKG。
- 10 MB IPv6 下载约 5.83 MB/s。
- 20 次 IPv6 ping 零丢包，平均约 5 ms。

自动门户重登没有通过主动破坏当前校园会话来测试，以避免中断在线连接。它只
在真实会话失效和用户后续验证中形成运行证据。

## 发布目录

仓库只保留当前正式版本：

- `outputs/USTBV6-1.63/`
- 当前 APK 和模块 ZIP
- 构建记录
- 真机验证记录
- `outputs/RELEASES.md`

历史版本只保留：

- 版本变化。
- 产物哈希。
- 必要源码检查点。

## 不进入仓库

- `work/` 中的日志、抓包、截图、参考项目和恢复材料。
- `build/`、`dist/`、缓存和调试签名库。
- 账号、密码、令牌、WARP 身份和完整配置。
- 本机 Codex、WorkRules 和设备状态文件。

发布规则是“源码 + 当前产物 + 可复用结论”，不是把整个工作区复制到 Git。
