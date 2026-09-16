#!/system/bin/sh
# Magisk 安装期回调：保证脑脚本 / sing-box 有执行位（zip 不保留 unix 权限）。
MODDIR=${0%/*}
chmod 0755 "$MODDIR/service.sh" 2>/dev/null
chmod 0755 "$MODDIR/v6brain.sh" 2>/dev/null
chmod 0755 "$MODDIR/watchdog.sh" 2>/dev/null
chmod 0755 "$MODDIR/uninstall.sh" 2>/dev/null
chmod 0755 "$MODDIR/bin/sing-box" 2>/dev/null
chmod 0755 "$MODDIR/bin/hotspot_helper.jar" 2>/dev/null
chmod 0644 "$MODDIR/etc/rules/"*.srs 2>/dev/null
# 模块运行期日志/状态目录
mkdir -p "$MODDIR/log" "$MODDIR/state" "$MODDIR/etc/rules" 2>/dev/null
exit 0
