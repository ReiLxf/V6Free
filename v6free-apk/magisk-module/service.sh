#!/system/bin/sh
MODDIR=${0%/*}
STATE="$MODDIR/state"

# Magisk can update a module while the old brain and watchdog are still alive.
# Stop them before starting the new version so the lock cannot keep old code
# running and the helper processes are recreated from the new module files.
old_version=$(cat "$STATE/module.version" 2>/dev/null)
new_version=$(sed -n 's/^versionCode=//p' "$MODDIR/module.prop" 2>/dev/null | head -n 1)
should_cleanup=0
[ -d "$STATE/brain.lock" ] && should_cleanup=1
case "$old_version" in
  ''|*[!0-9]*) ;;
  *) [ "$old_version" != "$new_version" ] && should_cleanup=1 ;;
esac
if [ "$should_cleanup" = "1" ]; then
  enabled=$(cat "$STATE/enabled" 2>/dev/null)
  sh "$MODDIR/v6brain.sh" --cleanup >/dev/null 2>&1
  case "$enabled" in
    0|1) echo "$enabled" > "$STATE/enabled" 2>/dev/null ;;
    *) rm -f "$STATE/enabled" 2>/dev/null ;;
  esac
fi

# 大脑：隧道/路由/看守/记账/健康/日志滚动（root 常驻）
sh "$MODDIR/v6brain.sh" >/dev/null 2>&1 &
# 独立看门狗：主循环卡死时按状态新鲜度强制重启，不影响正常隧道运行。
sh "$MODDIR/watchdog.sh" >/dev/null 2>&1 &
