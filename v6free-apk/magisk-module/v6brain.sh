#!/system/bin/sh
# USTB-V6 免流大脑：开机常驻 root，负责隧道/路由/看守/记账/健康/日志滚动。
# App 只负责：注册 WARP + 生成 sing-box 配置 + 写指令/读状态（无 root）。
MODDIR=${0%/*}

# Magisk may prepend BusyBox to PATH. BusyBox ip has different table syntax,
# so keep every route/rule operation on the Android system binary.
IP_BIN=/system/bin/ip
ip() { "$IP_BIN" "$@"; }

SHARE=/storage/emulated/0/Android/data/com.ustb.v6free/files
CONFIG="$SHARE/config.json"
STATUS="$SHARE/status.json"
CTL="$SHARE/ctl"

BIN="$MODDIR/bin/sing-box"
CFG=/data/local/tmp/sing-box.json
TUNLOG=/data/local/tmp/v6free-tunnel.log
DIRECT_MARK=1791
TABLE=2022
TUN=warp0

LOGDIR="$MODDIR/log"
LOG="$LOGDIR/main.log"
SUMMARY="$LOGDIR/summary.txt"
STATE="$MODDIR/state"          # persistence dir (flow baseline, tunnel ts, etc.)
FLOWBASE="$STATE/flowbase.txt"
TUNSTART_TS="$STATE/tunstart.ts"
HOT_TRY="$STATE/hotspot_try"
CONFIG_HASH_FILE="$STATE/config.hash"
TUN_GENERATION_FILE="$STATE/tunnel.generation"
MODULE_VERSION_FILE="$STATE/module.version"
LAST_BOOT_TS="$STATE/last_boot.ts"
PREV_BOOT_TS="$STATE/prev_boot.ts"
ENABLED="$STATE/enabled"
PIDFILE="$STATE/singbox.pid"
BRAIN_LOCKDIR="$STATE/brain.lock"
EVENT_DIR="$STATE/events"
RA_PREFIX_FILE="$STATE/ra.prefix"
EVENT_NET_PID="$STATE/events/net.pid"
EVENT_IP6_PID="$STATE/events/ip6.pid"
EVENT_RA_PID="$STATE/events/ra.pid"
EVENT_FS_PID="$STATE/events/fs.pid"
FLOWRAW="$STATE/flow_raw"
ROUTE_FP_FILE="$STATE/route.fingerprint"
IPV6_PREFIX_BASE="$STATE/ipv6_prefix"
IPV6_SCAN_PID_BASE="$STATE/ipv6_scan.pid"
IPV6_SCAN_AT_BASE="$STATE/ipv6_scan.at"
IPV6_MANAGED_BASE="$STATE/ipv6_managed"
IPV6_PREFIX_FILE="$IPV6_PREFIX_BASE"
IPV6_SCAN_PID="$IPV6_SCAN_PID_BASE"
IPV6_SCAN_AT="$IPV6_SCAN_AT_BASE"
IPV6_MANAGED="$IPV6_MANAGED_BASE"
IPV6_MANAGED_SSID="$STATE/ipv6_managed_ssid"
ACCOUNT_REFRESH_REQ="$STATE/account_refresh.req"
FAILCLOSED_CHAIN="V6F_FAILCLOSED"
HOTSPOT_NAT_CHAIN="V6F_NAT4"
HOTSPOT_NAT6_CHAIN="V6F_NAT6"
HOTSPOT_IPV6_PREFIX="fd42:7666:18a0::/64"
HOTSPOT_IPV6_ADDR="fd42:7666:18a0::1"
RA_DAEMON_PID="$STATE/hotspot_ra.pid"
RA_DAEMON_PREFIX="$STATE/hotspot_ra.prefix"
WATCHDOG_RESTART_FILE="$STATE/watchdog.restart"

# Event-driven loop: expensive snapshots run on changes, with low-frequency
# fallback checks in case a vendor netlink event is missed.
DETAIL_INTERVAL=15
IPV6_INTERVAL=15
HEALTH_INTERVAL=15
HEALTH_FAIL_LIMIT=6
HEALTH_UI_FAIL_LIMIT=2
IPV6_UPLINK_CACHE_TTL=45
IPV6_UPLINK_STICKY_TTL=90
FORWARD_INTERVAL=10
ROUTE_FP_INTERVAL=5
COUNTER_INTERVAL=60
EVENT_COALESCE_SECONDS=10
HOTSPOT_RECHECK_INTERVAL_SECONDS=1
HOTSPOT_RECHECK_WINDOW_SECONDS=8
HEALTH_GRACE_SECONDS=20
DETAIL_AT=0
IPV6_AT=0
COUNTER_AT=0
HEALTH_AT=0
FORWARD_AT=0
ROUTE_FP_AT=0
TUNLOG_CAP_AT=0
SSID_CACHE="unknown"
V4_CACHE=""
V6_CACHE=""
HS_CACHE="down"
HSIF_CACHE="wlan1"
HS_NET_CACHE=""
NET_EVENT_AT=0
HOTSPOT_EVENT_AT=0
HS_RECHECK_AT=0
HS_RECHECK_UNTIL=0
TUNNEL_EVENT_AT=0
CONFIG_EVENT_AT=0
HEALTH_EVENT_AT=0
HS_CHANGED=0
NCL_CACHE=0
TUN_CACHE="off"
FF_CACHE="off"
WARP_EXIT=$(cat "$STATE/warp_exit" 2>/dev/null || echo "---")
HSDEV="wlan1"
HEALTH_FAILS=0
HEALTH_RULES_REPAIRED=0
HEALTH_VERIFIED=0
HEALTH_GRACE_UNTIL=0
FAILCLOSED_ACTIVE=0
CLEANUP_DONE=0
NORMAL_CLEAN_DONE=0
STRICT_HEALTH_GATE=0
NEXT_RECOVER_AT=0
RECOVERY_VERIFY_AT=0
START_FAILS=0
NEXT_START_AT=0
TUN_READY_FAIL_AT=0
IPV6_DISCOVER_AT=0
IPV6_WARN_AT=0
IPV6_UPLINK_WARN_AT=0
IPV6_UPLINK_CHECK_AT=0
IPV6_UPLINK_OK=0
HEALTH_SEEN=0
HEALTH_TS_FILE="$STATE/health.ts"
HEALTH_FF_FILE="$STATE/health.ff"
HEALTH_SEEN_FILE="$STATE/health.seen"
HEALTH_LOCK="$STATE/health.lock"
HEALTH_PID_FILE="$HEALTH_LOCK/pid"
HEALTH_OWNER_FILE="$HEALTH_LOCK/owner"
HEALTH_WORK_SEQ=0
HEALTH_LATENCY_FILE="$STATE/health.latency"
HEALTH_EXIT_FILE="$STATE/health.exit"
HEALTH_PORTAL_FILE="$STATE/health.portal"
HEALTH_CAMPUS_FILE="$STATE/health.campus"
HEALTH_GENERATION_FILE="$STATE/health.generation"
HEALTH_NETWORK_FILE="$STATE/health.network"
IPV6_UPLINK_TS_FILE="$STATE/ipv6_uplink.ts"
IPV6_UPLINK_RESULT_FILE="$STATE/ipv6_uplink.result"
IPV6_UPLINK_LOCK="$STATE/ipv6_uplink.lock"
IPV6_UPLINK_PID_FILE="$IPV6_UPLINK_LOCK/pid"
IPV6_UPLINK_KEY_FILE="$STATE/ipv6_uplink.key"
IPV6_UPLINK_SOURCE_FILE="$STATE/ipv6_uplink.source"
PORTAL_STATUS_URL="http://202.204.48.66:801/eportal/portal/online_list"
# Root shells do not always have a usable resolver, so health checks use literals.
IPV6_TEST_URLS="http://[2400:3200::1]/ http://[2606:4700:4700::1001]/"
HEALTH_TRACE_URLS="https://1.1.1.1/cdn-cgi/trace https://1.0.0.1/cdn-cgi/trace https://[2606:4700:4700::1111]/cdn-cgi/trace"
CAMPUS_DIRECT_IPS="202.204.52.94 202.204.52.89 114.114.114.114 202.204.48.66 202.204.60.14 202.204.60.15 123.125.102.75 111.206.191.161"

mkdir -p "$SHARE" "$LOGDIR" "$STATE" "$EVENT_DIR" 2>/dev/null
chmod 777 "$SHARE" 2>/dev/null
[ -s "$ENABLED" ] || echo 1 > "$ENABLED" 2>/dev/null

enforce_singleton() {
  local p ppid cmd
  for p in $(pgrep -f "$MODDIR/v6brain.sh" 2>/dev/null); do
    [ "$p" = "$$" ] && continue
    case "$p" in
      ''|*[!0-9]*) continue ;;
    esac
    ppid=$(awk '{print $4}' "/proc/$p/stat" 2>/dev/null)
    [ "$ppid" = "1" ] || continue
    cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
    case "$cmd" in
      "sh $MODDIR/v6brain.sh"*)
        logw "terminating orphan brain pid $p"
        kill -9 "$p" 2>/dev/null || true
        ;;
    esac
  done
}

# 保证核心二进制/脚本可执行（zip 打包不保留 unix 权限位）。
chmod 0755 "$MODDIR/bin/sing-box" 2>/dev/null
chmod 0755 "$MODDIR/bin/hotspot_helper.jar" 2>/dev/null
chmod 0755 "$MODDIR/bin/event_notify.sh" 2>/dev/null
TUN_GENERATION=$(cat "$TUN_GENERATION_FILE" 2>/dev/null)
case "$TUN_GENERATION" in ''|*[!0-9]*) TUN_GENERATION=0 ;; esac
# 调试镜像：brain 日志同时写到 /data/local/tmp，便于读取（模块日志在 /data/adb 被 SELinux 隔离）。
DBGLOG=/data/local/tmp/v6brain.log

# ---- 日志（D：3h 内 info 明细，超 3h 折叠；error/warn 原样；15 天全删） ----
# 每行格式: EPOCH|LEVEL|message
log()    { echo "$(date +%s)|I|$*" >> "$LOG"; echo "$(date +%s)|I|$*" >> "$DBGLOG"; }
logw()   { echo "$(date +%s)|W|$*" >> "$LOG"; echo "$(date +%s)|W|$*" >> "$DBGLOG"; }
loge()   { echo "$(date +%s)|E|$*" >> "$LOG"; echo "$(date +%s)|E|$*" >> "$DBGLOG"; }

enforce_singleton

rotate_logs() {
  local now cutoff3 newf
  now=$(date +%s)
  cutoff3=$(( now - 3*3600 ))
  [ -f "$LOG" ] || return 0
  newf="$LOGDIR/main.next.log"
  awk -F'|' -v c3="$cutoff3" -v now="$now" '
    $1 <= c3 && $2=="E" { print $0; next }
    $2=="I" && $1>c3 { print $0; next }
    $2=="W" && $1>c3 { print $0; next }
    $2=="I" { si++ }
    $2=="W" { sw++ }
    $2=="E" { se++ }
    END { printf "%d|S|summarized old info=%d warn=%d err=%d\n", now, si, sw, se }
  ' "$LOG" > "$newf"
  mv "$newf" "$LOG"
  # 15 天前的日志/摘要全删
  find "$LOGDIR" -type f \( -name '*.log' -o -name '*.txt' \) -mtime +15 -delete 2>/dev/null
  # 行军规模上限，防极端膨胀
  if [ "$(wc -l < "$LOG" 2>/dev/null)" -gt 6000 ]; then
    tail -n 3000 "$LOG" > "$newf"; mv "$newf" "$LOG"
  fi
  cap_tunlog
  cap_debug_log
}

cap_tunlog() {
  # sing-box warn 日志通常很小；仍保留上限，避免异常刷新撑爆 /data。
  [ -f "$TUNLOG" ] || return 0
  if [ "$(wc -c < "$TUNLOG" 2>/dev/null)" -gt 1048576 ]; then
    tail -n 1500 "$TUNLOG" > "$TUNLOG.tmp" 2>/dev/null &&
      cat "$TUNLOG.tmp" > "$TUNLOG" 2>/dev/null &&
      rm -f "$TUNLOG.tmp"
  fi
}

cap_debug_log() {
  [ -f "$DBGLOG" ] || return 0
  if [ "$(wc -c < "$DBGLOG" 2>/dev/null)" -gt 1048576 ]; then
    tail -n 1500 "$DBGLOG" > "$DBGLOG.tmp" 2>/dev/null &&
      cat "$DBGLOG.tmp" > "$DBGLOG" 2>/dev/null &&
      rm -f "$DBGLOG.tmp"
  fi
}

# ---- Event bridge / coalescing ----
mark_event() {
  mkdir -p "$EVENT_DIR" 2>/dev/null
  : > "$EVENT_DIR/$1" 2>/dev/null
}

claim_event() {
  [ -f "$EVENT_DIR/$1" ] || return 1
  rm -f "$EVENT_DIR/$1" 2>/dev/null
  return 0
}

spawn_listener() {
  local pidfile=$1
  shift
  local pid
  pid=$(cat "$pidfile" 2>/dev/null)
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null; then
    return 0
  fi
  rm -f "$pidfile" 2>/dev/null
  "$@" >/dev/null 2>&1 &
  echo $! > "$pidfile" 2>/dev/null
}

stop_event_listeners() {
  local f pid
  for f in "$EVENT_NET_PID" "$EVENT_IP6_PID" "$EVENT_RA_PID" "$EVENT_FS_PID"; do
    pid=$(cat "$f" 2>/dev/null)
    case "$pid" in
      ''|*[!0-9]*) ;;
      *) terminate_process_tree "$pid" ;;
    esac
  done
  for pid in $(pgrep -f "$MODDIR/bin/event_notify.sh" 2>/dev/null); do
    [ "$pid" = "$$" ] || terminate_process_tree "$pid"
  done
  sleep 0.5
  for f in "$EVENT_NET_PID" "$EVENT_IP6_PID" "$EVENT_RA_PID" "$EVENT_FS_PID"; do
    pid=$(cat "$f" 2>/dev/null)
    case "$pid" in
      ''|*[!0-9]*) ;;
      *) kill -0 "$pid" 2>/dev/null && force_process_tree "$pid" ;;
    esac
    rm -f "$f" 2>/dev/null
  done
  for pid in $(pgrep -f "$MODDIR/bin/event_notify.sh" 2>/dev/null); do
    [ "$pid" = "$$" ] || force_process_tree "$pid"
  done
}

start_event_listeners() {
  local helper="$MODDIR/bin/event_notify.sh"
  [ -x "$helper" ] || return 0
  stop_event_listeners
  spawn_listener "$EVENT_NET_PID" "$helper" watch-net
  spawn_listener "$EVENT_IP6_PID" "$helper" watch-ip6
  if command -v tcpdump >/dev/null 2>&1; then
    spawn_listener "$EVENT_RA_PID" "$helper" watch-ra wlan0
  fi
  spawn_listener "$EVENT_FS_PID" inotifyd "$helper" "$SHARE:cmn"
}

# 记录当前开机起点，并保留上一次开机时间供 App 显示。
LAST_BOOT_FMT=""
record_boot() {
  local prev prev_boot cur up now
  now=$(date +%s)
  up=$(awk '{printf "%d", $1}' /proc/uptime 2>/dev/null); up=${up:-0}
  cur=$((now - up))
  prev=$(cat "$LAST_BOOT_TS" 2>/dev/null)
  case "$prev" in ''|*[!0-9]*) prev=0 ;; esac
  prev_boot=$(cat "$PREV_BOOT_TS" 2>/dev/null)
  case "$prev_boot" in ''|*[!0-9]*) prev_boot=0 ;; esac
  if [ "$prev" -gt 0 ] && [ "$prev" -ne "$cur" ]; then
    prev_boot=$prev
    echo "$prev_boot" > "$PREV_BOOT_TS"
  fi
  if [ "$prev_boot" -gt 0 ]; then
    LAST_BOOT_FMT=$(date -d "@$prev_boot" '+%F %T' 2>/dev/null)
  else
    LAST_BOOT_FMT=""
  fi
  echo "$cur" > "$LAST_BOOT_TS"
}

# ---- 校园 v6 EUI-64 补地址（支持无 SLAAC 的 onlink-only RA） ----
ipv6_prefix_normalize() {
  local p
  p=$(printf '%s\n' "$1" | tr 'A-F' 'a-f')
  p=${p%%/64}
  case "$p" in
    *::) p=${p%::} ;;
    *:) p=${p%:} ;;
    *) return 1 ;;
  esac
  case "$p" in
    fe80*|::1) return 1 ;;
    *:*) printf '%s:\n' "$p" ;;
    *) return 1 ;;
  esac
}

kernel_ipv6_prefix() {
  local p
  p=$(ip -6 route show dev "$IF" 2>/dev/null | awk '
    $1 ~ /^[0-9a-fA-F:]+::\/64$/ && $1 !~ /^fe80:/ {
      print $1
      exit
    }')
  if [ -z "$p" ]; then
    p=$(ip -6 route show table "$IF" 2>/dev/null | awk '
      $1 ~ /^[0-9a-fA-F:]+::\/64$/ && $1 !~ /^fe80:/ {
        print $1
        exit
      }')
  fi
  printf '%s\n' "$p"
}

dumpsys_ipv6_prefix() {
  /system/bin/timeout 5 dumpsys network_stack 2>/dev/null |
    grep -E 'Routes:.*wlan0' |
    grep -oE '[0-9a-fA-F:]+::/64' |
    grep -v '^fe80:' |
    head -n 1
}

ipv6_candidate_prefixes() {
  local saved
  saved=$(head -n 1 "$IPV6_PREFIX_FILE" 2>/dev/null)
  saved=$(ipv6_prefix_normalize "$saved" 2>/dev/null)
  {
    ip -6 route show table "$IF" 2>/dev/null
    ip -6 route show dev "$IF" 2>/dev/null
    [ -n "$saved" ] && echo "${saved}:/64"
  } | awk '$1 ~ /^[0-9a-fA-F:]+::\/64$/ && $1 !~ /^fe80:/ {
      sub(/\/64$/, "", $1)
      print $1
    }' | sort -u | head -n 8
}

ipv6_live_prefixes() {
  local saved
  saved=$(head -n 1 "$RA_PREFIX_FILE" 2>/dev/null)
  saved=$(ipv6_prefix_normalize "$saved" 2>/dev/null)
  {
    [ -n "$saved" ] && echo "${saved}:/64"
    ip -6 route show table "$IF" 2>/dev/null
    ip -6 route show dev "$IF" 2>/dev/null
  } | awk '$1 ~ /^[0-9a-fA-F:]+::\/64$/ && $1 !~ /^fe80:/ {
      sub(/\/64$/, "", $1)
      print $1
    }' | sort -u | head -n 8
}

prune_managed_ipv6() {
  local live prefix addr candidate keep tmp
  live=$(ipv6_live_prefixes)
  [ -n "$live" ] || return 0
  [ -s "$IPV6_MANAGED" ] || return 0
  tmp="$IPV6_MANAGED.tmp"
  : > "$tmp" 2>/dev/null || return 0
  while IFS= read -r addr; do
    keep=0
    for prefix in $live; do
      candidate=$(ipv6_eui64_addr "$prefix" 2>/dev/null) || continue
      [ "$candidate" = "$addr" ] && { keep=1; break; }
    done
    if [ "$keep" = "1" ]; then
      printf '%s\n' "$addr" >> "$tmp"
    else
      ip -6 addr del "$addr/64" dev "$IF" 2>/dev/null || true
      log "ipv6 stale managed address removed $addr"
    fi
  done < "$IPV6_MANAGED"
  mv -f "$tmp" "$IPV6_MANAGED" 2>/dev/null || true
}

ipv6_eui64_addr() {
  local prefix mac p1 p2 p3 p4 p5 p6 f1 eui h1 h2 h3 h4
  prefix=$(ipv6_prefix_normalize "$1") || return 1
  mac=$(cat "/sys/class/net/$IF/address" 2>/dev/null)
  [ -n "$mac" ] || return 1
  p1=$(echo "$mac" | cut -d: -f1); p2=$(echo "$mac" | cut -d: -f2)
  p3=$(echo "$mac" | cut -d: -f3); p4=$(echo "$mac" | cut -d: -f4)
  p5=$(echo "$mac" | cut -d: -f5); p6=$(echo "$mac" | cut -d: -f6)
  f1=$(printf '%02x' $((0x$p1 ^ 0x02)))
  eui="${f1}${p2}${p3}fffe${p4}${p5}${p6}"
  h1=$(echo "$eui" | cut -c1-4); h2=$(echo "$eui" | cut -c5-8)
  h3=$(echo "$eui" | cut -c9-12); h4=$(echo "$eui" | cut -c13-16)
  printf '%s%s:%s:%s:%s\n' "$prefix" "$h1" "$h2" "$h3" "$h4"
}

ipv6_address_present() {
  # Let the kernel compare canonical IPv6 forms; text matching treats
  # 0203 and 203 as different and repeatedly tries to add the same address.
  ip -6 addr show dev "$IF" to "$1" 2>/dev/null | grep -q 'inet6 '
}

network_state_key() {
  printf '%s' "${SSID_CACHE:-unknown}" | cksum | awk '{print $1}'
}

network_route_fingerprint() {
  local dev addr4 addr6 cv4 cv6
  dev=${UP:-wlan0}
  addr4=$(ip -4 addr show dev "$dev" 2>/dev/null |
    awk '$1 == "inet" {print $2; exit}')
  addr6=$(ip -6 addr show dev "$dev" scope global 2>/dev/null |
    awk '$1 == "inet6" {print $2; exit}')
  cv4=$(ip route show 2>/dev/null |
    awk -v d="$dev" '/proto kernel scope link/ && $0 ~ ("dev " d " ") {print $1; exit}')
  cv6=$(ip -6 route show 2>/dev/null |
    awk -v d="$dev" '/proto kernel scope link/ && $0 ~ ("dev " d " ") {print $1; exit}')
  printf '%s|%s|%s|%s|%s|%s\n' \
    "${SSID_CACHE:-unknown}" "${addr4:-}" "${addr6:-}" \
    "${HS_CACHE:-down}:${HSDEV:-wlan1}" "${cv4:-}" "${cv6:-}"
}

sync_route_fingerprint() {
  network_route_fingerprint > "$ROUTE_FP_FILE" 2>/dev/null || true
  ROUTE_FP_AT=$(date +%s)
}

select_ipv6_state_paths() {
  local key
  key=$(network_state_key)
  IPV6_PREFIX_FILE="$IPV6_PREFIX_BASE.$key"
  IPV6_SCAN_PID="$IPV6_SCAN_PID_BASE.$key"
  IPV6_SCAN_AT="$IPV6_SCAN_AT_BASE.$key"
  IPV6_MANAGED="$IPV6_MANAGED_BASE.$key"
}

remove_managed_ipv6_file() {
  local file=$1 addr
  [ -n "$file" ] && [ -f "$file" ] || return 0
  while IFS= read -r addr; do
    case "$addr" in
      2*|3*|fd*|fc*) ip -6 addr del "$addr/64" dev "$IF" 2>/dev/null || true ;;
    esac
  done < "$file"
  rm -f "$file"
}

remove_managed_ipv6() {
  remove_managed_ipv6_file "$IPV6_MANAGED"
}

add_managed_ipv6() {
  local addr
  addr=$1
  ipv6_address_present "$addr" && return 2
  ip -6 addr add "$addr/64" dev "$IF" 2>>"$LOG" || return 1
  grep -qxF "$addr" "$IPV6_MANAGED" 2>/dev/null ||
    echo "$addr" >> "$IPV6_MANAGED"
  return 0
}

start_ipv6_prefix_scan() {
  local now last pid prefix scan_at scan_pid scan_file
  now=$(date +%s)
  scan_at="$IPV6_SCAN_AT"
  scan_pid="$IPV6_SCAN_PID"
  scan_file="$IPV6_PREFIX_FILE"
  last=$(cat "$IPV6_SCAN_AT" 2>/dev/null || echo 0)
  pid=$(cat "$IPV6_SCAN_PID" 2>/dev/null || echo 0)
  [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null && return 0
  [ $((now - last)) -ge 15 ] || return 0
  command -v tcpdump >/dev/null 2>&1 || return 0
  echo "$now" > "$scan_at"
  (
    prefix=$(timeout 10 /system/bin/tcpdump -i "$IF" -n -vvv -s 0 \
      "icmp6 and ip6[40] == 134" 2>/dev/null \
      | sed -n 's/.*prefix info option.*: \([0-9A-Fa-f:]*\)\/64,.*/\1/p' \
      | head -n 1)
    if [ -n "$prefix" ]; then
      prefix=$(ipv6_prefix_normalize "$prefix") &&
        echo "$prefix" > "$scan_file.tmp" &&
        mv -f "$scan_file.tmp" "$scan_file"
    fi
    rm -f "$scan_pid"
  ) &
  echo $! > "$scan_pid"
}

ensure_ipv6() {
  local prefix now addr count managed_key current_key old_prefix old_managed
  IF=wlan0
  [ -f /sys/class/net/$IF/address ] || return 0

  current_key=$(network_state_key)
  managed_key=$(cat "$IPV6_MANAGED_SSID" 2>/dev/null)
  if [ -n "$managed_key" ] && [ "$managed_key" != "$current_key" ]; then
    old_managed="$IPV6_MANAGED_BASE.$managed_key"
    old_prefix="$IPV6_PREFIX_BASE.$managed_key"
    remove_managed_ipv6_file "$old_managed"
    rm -f "$old_prefix" 2>/dev/null
  fi
  echo "$current_key" > "$IPV6_MANAGED_SSID" 2>/dev/null
  select_ipv6_state_paths

  prefix=$(head -n 1 "$RA_PREFIX_FILE" 2>/dev/null)
  [ -n "$prefix" ] || prefix=$(head -n 1 "$IPV6_PREFIX_FILE" 2>/dev/null)
  [ -n "$prefix" ] || prefix=$(kernel_ipv6_prefix)

  now=$(date +%s)
  if [ -z "$prefix" ] && [ $((now - IPV6_DISCOVER_AT)) -ge 15 ]; then
    IPV6_DISCOVER_AT=$now
    prefix=$(dumpsys_ipv6_prefix)
    [ -n "$prefix" ] || start_ipv6_prefix_scan
  fi

  if [ -z "$prefix" ]; then
    if [ $((now - IPV6_WARN_AT)) -ge 30 ]; then
      logw "ipv6 prefix not found, waiting for RA"
      IPV6_WARN_AT=$now
    fi
  else
    prefix=$(ipv6_prefix_normalize "$prefix") || {
      logw "invalid ipv6 prefix: $prefix"
      prefix=""
    }
  fi

  if [ -n "$prefix" ]; then
    echo "$prefix" > "$IPV6_PREFIX_FILE" 2>/dev/null
    addr=$(ipv6_eui64_addr "$prefix") || addr=""
    if [ -n "$addr" ] && add_managed_ipv6 "$addr"; then
      log "ipv6 addr added from onlink prefix $addr"
    fi
  fi

  # 校园网可能同时通告多个 /64，但只有部分前缀被上游路由。
  # 为本接口看到的其它 /64 补 EUI-64 地址，App 再按源地址逐一实探。
  count=0
  for prefix in $(ipv6_candidate_prefixes); do
    addr=$(ipv6_eui64_addr "$prefix") || continue
    ipv6_address_present "$addr" && continue
    if add_managed_ipv6 "$addr"; then
      log "ipv6 candidate addr added $addr"
      count=$((count + 1))
      [ "$count" -ge 4 ] && break
    fi
  done
  prune_managed_ipv6
}

# ---- 热点接口 / 保活 ----
ap_iface() {
  for i in wlan1 softap0 ap0 ap_br_wlan0 ap_br_softap0; do
    if [ -f /sys/class/net/$i/operstate ] && [ "$(cat /sys/class/net/$i/operstate 2>/dev/null)" = "up" ]; then
      echo "$i"; return 0
    fi
  done
  return 1
}
hotspot_on() { ap_iface >/dev/null 2>&1; }

sync_hsdev() {
  local iface
  iface=$(ap_iface 2>/dev/null)
  [ -n "$iface" ] || iface="$HSIF_CACHE"
  case "$iface" in
    wlan1|softap0|ap0|ap_br_wlan0|ap_br_softap0) HSDEV="$iface" ;;
    *) HSDEV=wlan1 ;;
  esac
}

stop_hotspot_ra() {
  local pid cmd
  pid=$(cat "$RA_DAEMON_PID" 2>/dev/null)
  case "$pid" in
    ''|*[!0-9]*) ;;
    *)
      cmd=$(tr '\0' ' ' < "/proc/$pid/cmdline" 2>/dev/null)
      case "$cmd" in
        *HotspotRaDaemon*) kill "$pid" 2>/dev/null || true ;;
      esac
      ;;
  esac
  rm -f "$RA_DAEMON_PID" "$RA_DAEMON_PREFIX" 2>/dev/null
}

start_hotspot_ra() {
  local ap pid old_prefix
  sync_hsdev
  ap=${HSDEV:-wlan1}
  [ -d "/sys/class/net/$ap" ] || return 1

  pid=$(cat "$RA_DAEMON_PID" 2>/dev/null)
  old_prefix=$(cat "$RA_DAEMON_PREFIX" 2>/dev/null)
  if [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null &&
     [ "$old_prefix" = "$HOTSPOT_IPV6_PREFIX" ]; then
    return 0
  fi
  stop_hotspot_ra

  printf '%s\n' "$HOTSPOT_IPV6_PREFIX" > "$RA_DAEMON_PREFIX.tmp" 2>/dev/null &&
    mv -f "$RA_DAEMON_PREFIX.tmp" "$RA_DAEMON_PREFIX" 2>/dev/null
  nohup app_process \
    -Djava.class.path="$MODDIR/bin/hotspot_helper.jar:/apex/com.android.tethering/javalib/framework-tethering.jar" \
    /system/bin HotspotRaDaemon "$ap" "$HOTSPOT_IPV6_PREFIX" >> "$DBGLOG" 2>&1 &
  echo $! > "$RA_DAEMON_PID" 2>/dev/null
  sleep 0.2
  pid=$(cat "$RA_DAEMON_PID" 2>/dev/null)
  if [ -z "$pid" ] || ! kill -0 "$pid" 2>/dev/null; then
    rm -f "$RA_DAEMON_PID" "$RA_DAEMON_PREFIX" 2>/dev/null
    return 1
  fi
}

remove_hotspot_ipv6_rules() {
  local ap up
  sync_hsdev
  ap=${HSDEV:-wlan1}
  up=${UP:-wlan0}
  stop_hotspot_ra

  while ip -6 rule del pref 135 from all iif "$ap" lookup "$up" 2>/dev/null; do :; done
  while ip -6 rule del pref 135 from all iif "$ap" lookup "$TABLE" 2>/dev/null; do :; done
  ip -6 route del "$HOTSPOT_IPV6_PREFIX" dev "$ap" table "$TABLE" 2>/dev/null || true
  ip -6 addr del "$HOTSPOT_IPV6_ADDR/64" dev "$ap" 2>/dev/null || true
  while ip -6 route del "$HOTSPOT_IPV6_PREFIX" dev "$ap" metric 1024 2>/dev/null; do :; done
  while ip -6 route del "$HOTSPOT_IPV6_PREFIX" dev "$ap" 2>/dev/null; do :; done

  while ip6tables -w 2 -D FORWARD -i "$ap" -o "$up" -j ACCEPT 2>/dev/null; do :; done
  while ip6tables -w 2 -D FORWARD -i "$up" -o "$ap" -j ACCEPT 2>/dev/null; do :; done
  while ip6tables -w 2 -t nat -D POSTROUTING -s "$HOTSPOT_IPV6_PREFIX" -o "$up" \
    -j "$HOTSPOT_NAT6_CHAIN" 2>/dev/null; do :; done
  ip6tables -w 2 -t nat -F "$HOTSPOT_NAT6_CHAIN" 2>/dev/null || true
  ip6tables -w 2 -t nat -X "$HOTSPOT_NAT6_CHAIN" 2>/dev/null || true
}

ensure_hotspot_ipv6_rules() {
  local ap up v6
  sync_hsdev
  ap=${HSDEV:-wlan1}
  up=${UP:-wlan0}

  if [ "$HS_CACHE" != "up" ] || [ ! -d "/sys/class/net/$ap" ]; then
    remove_hotspot_ipv6_rules
    return 0
  fi

  v6=$(ip -6 addr show dev "$up" scope global 2>/dev/null |
    awk '$1 == "inet6" {split($2, a, "/"); print a[1]; exit}')
  if [ -z "$v6" ]; then
    remove_hotspot_ipv6_rules
    return 1
  fi

  sysctl -w "net.ipv6.conf.$ap.disable_ipv6=0" >/dev/null 2>&1
  sysctl -w "net.ipv6.conf.$ap.forwarding=1" >/dev/null 2>&1
  sysctl -w "net.ipv6.conf.$ap.accept_ra=0" >/dev/null 2>&1
  sysctl -w "net.ipv6.conf.$ap.accept_ra_defrtr=0" >/dev/null 2>&1

  if ! ip -6 addr show dev "$ap" to "$HOTSPOT_IPV6_ADDR/64" 2>/dev/null |
       grep -q 'inet6 '; then
    ip -6 addr add "$HOTSPOT_IPV6_ADDR/64" dev "$ap" 2>>"$LOG" || {
      logw "hotspot IPv6 address add failed on $ap"
      remove_hotspot_ipv6_rules
      return 1
    }
  fi
  ip -6 route replace "$HOTSPOT_IPV6_PREFIX" dev "$ap" metric 1024 2>/dev/null || true
  # The downstream ULA must resolve back to wlan1 inside table $TABLE.
  # Android's tethering rpfilter consults this table before accepting a
  # non-link-local source from the hotspot interface.
  ip -6 route replace "$HOTSPOT_IPV6_PREFIX" dev "$ap" table "$TABLE" metric 1024 \
    2>/dev/null || true

  while ip -6 rule del pref 135 from all iif "$ap" lookup "$up" 2>/dev/null; do :; done
  while ip -6 rule del pref 135 from all iif "$ap" lookup "$TABLE" 2>/dev/null; do :; done
  ip -6 rule add pref 135 from all iif "$ap" lookup "$TABLE" 2>/dev/null || true

  start_hotspot_ra
}

remove_hotspot_forward_rules() {
  local ap d
  sync_hsdev
  ap=${HSDEV:-wlan1}
  remove_hotspot_ipv6_rules
  for d in "$ap" wlan1 softap0 ap0 ap_br_wlan0 ap_br_softap0; do
    [ -n "$d" ] || continue
    while iptables -w 2 -D FORWARD -i "$d" -o "$TUN" -j ACCEPT 2>/dev/null; do :; done
    while iptables -w 2 -D FORWARD -i "$TUN" -o "$d" -j ACCEPT 2>/dev/null; do :; done
    while ip6tables -w 2 -D FORWARD -i "$d" -o "$TUN" -j ACCEPT 2>/dev/null; do :; done
    while ip6tables -w 2 -D FORWARD -i "$TUN" -o "$d" -j ACCEPT 2>/dev/null; do :; done
    while iptables -w 2 -t nat -D PREROUTING -i "$d" -p udp --dport 53 \
      -j DNAT --to-destination 1.1.1.1:53 2>/dev/null; do :; done
    while iptables -w 2 -t nat -D PREROUTING -i "$d" -p tcp --dport 53 \
      -j DNAT --to-destination 1.1.1.1:53 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$d" -o "$TUN" -j V6F_MSS 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$TUN" -o "$d" -j V6F_MSS 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$d" -o "$TUN" -j V6F_MSS6 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$TUN" -o "$d" -j V6F_MSS6 2>/dev/null; do :; done
  done
  while iptables -w 2 -t nat -D POSTROUTING -o "$TUN" -j "$HOTSPOT_NAT_CHAIN" 2>/dev/null; do :; done
  iptables -w 2 -t nat -F "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
  iptables -w 2 -t nat -X "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
}

apply_fail_closed() {
  local ap
  sync_hsdev
  ap=${HSDEV:-wlan1}
  iptables -w 2 -N "$FAILCLOSED_CHAIN" 2>/dev/null || true
  iptables -w 2 -F "$FAILCLOSED_CHAIN" 2>/dev/null || true
  iptables -w 2 -A "$FAILCLOSED_CHAIN" -i "$ap" -j DROP 2>/dev/null || true
  iptables -w 2 -A "$FAILCLOSED_CHAIN" -o "$ap" -j DROP 2>/dev/null || true
  iptables -w 2 -C FORWARD -j "$FAILCLOSED_CHAIN" 2>/dev/null || \
    iptables -w 2 -I FORWARD 1 -j "$FAILCLOSED_CHAIN" 2>/dev/null || true
  ip6tables -w 2 -N "$FAILCLOSED_CHAIN" 2>/dev/null || true
  ip6tables -w 2 -F "$FAILCLOSED_CHAIN" 2>/dev/null || true
  ip6tables -w 2 -A "$FAILCLOSED_CHAIN" -i "$ap" -j DROP 2>/dev/null || true
  ip6tables -w 2 -A "$FAILCLOSED_CHAIN" -o "$ap" -j DROP 2>/dev/null || true
  ip6tables -w 2 -C FORWARD -j "$FAILCLOSED_CHAIN" 2>/dev/null || \
    ip6tables -w 2 -I FORWARD 1 -j "$FAILCLOSED_CHAIN" 2>/dev/null || true
  if [ "$FAILCLOSED_ACTIVE" != "1" ]; then
    logw "hotspot forward policy fail-closed on $ap"
  fi
  FAILCLOSED_ACTIVE=1
}

clear_fail_closed() {
  while iptables -w 2 -D FORWARD -j "$FAILCLOSED_CHAIN" 2>/dev/null; do :; done
  while ip6tables -w 2 -D FORWARD -j "$FAILCLOSED_CHAIN" 2>/dev/null; do :; done
  iptables -w 2 -F "$FAILCLOSED_CHAIN" 2>/dev/null || true
  iptables -w 2 -X "$FAILCLOSED_CHAIN" 2>/dev/null || true
  ip6tables -w 2 -F "$FAILCLOSED_CHAIN" 2>/dev/null || true
  ip6tables -w 2 -X "$FAILCLOSED_CHAIN" 2>/dev/null || true
  if [ "$FAILCLOSED_ACTIVE" = "1" ]; then
    log "hotspot forward policy restored"
  fi
  FAILCLOSED_ACTIVE=0
}

forward_policy_allowed() {
  local now
  case "$(cat "$ENABLED" 2>/dev/null || echo 1)" in 0) return 1 ;; esac
  if [ "$HEALTH_VERIFIED" != "1" ]; then
    now=$(date +%s)
    if [ "$HEALTH_GRACE_UNTIL" -le 0 ] || [ "$now" -gt "$HEALTH_GRACE_UNTIL" ]; then
      return 1
    fi
  fi
  tunnel_ready || return 1
  uplink_ipv6_usable || return 1
  return 0
}

# Android tethering can rebuild its firewall after a client joins. Re-assert the
# forwarding path only while the tunnel and WARP health are both verified.
ensure_forward_rules() {
  local ap hs_local hs_net up
  sync_hsdev
  ap=${HSDEV:-wlan1}
  up=${UP:-wlan0}

  if ! forward_policy_allowed; then
    remove_hotspot_forward_rules
    apply_fail_closed
    return 0
  fi
  clear_fail_closed

  # Android tethering only masquerades traffic leaving wlan0. Hotspot traffic
  # is policy-routed through warp0, so it needs its own source NAT before the
  # WARP tunnel or clients leak private source addresses and receive no replies.
  hs_net=$HS_NET_CACHE
  if [ -z "$hs_net" ] && [ "$HS_CACHE" = "up" ]; then
    hs_net=$(ip -o -4 route show dev "$ap" scope link 2>/dev/null |
      awk '$1 ~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+\/[0-9]+$/ {print $1; exit}')
    [ -n "$hs_net" ] && HS_NET_CACHE=$hs_net
  fi
  iptables -w 2 -t nat -N "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
  if [ -n "$hs_net" ]; then
    if ! iptables -w 2 -t nat -C "$HOTSPOT_NAT_CHAIN" -s "$hs_net" -j MASQUERADE 2>/dev/null; then
      iptables -w 2 -t nat -F "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
      iptables -w 2 -t nat -A "$HOTSPOT_NAT_CHAIN" -s "$hs_net" -j MASQUERADE 2>/dev/null || true
    fi
  else
    iptables -w 2 -t nat -F "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
  fi
  iptables -w 2 -t nat -C POSTROUTING -o "$TUN" -j "$HOTSPOT_NAT_CHAIN" 2>/dev/null || \
    iptables -w 2 -t nat -I POSTROUTING 1 -o "$TUN" -j "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true

  # Keep our accepts ahead of tetherctrl's final DROP after netd recreates rules.
  while iptables -w 2 -D FORWARD -i "$ap" -o "$TUN" -j ACCEPT 2>/dev/null; do :; done
  while iptables -w 2 -D FORWARD -i "$TUN" -o "$ap" -j ACCEPT 2>/dev/null; do :; done
  while ip6tables -w 2 -D FORWARD -i "$ap" -o "$TUN" -j ACCEPT 2>/dev/null; do :; done
  while ip6tables -w 2 -D FORWARD -i "$TUN" -o "$ap" -j ACCEPT 2>/dev/null; do :; done
  iptables -w 2 -I FORWARD 1 -i "$ap" -o "$TUN" -j ACCEPT 2>/dev/null || true
  iptables -w 2 -I FORWARD 1 -i "$TUN" -o "$ap" -j ACCEPT 2>/dev/null || true
  ip6tables -w 2 -I FORWARD 1 -i "$ap" -o "$TUN" -j ACCEPT 2>/dev/null || true
  ip6tables -w 2 -I FORWARD 1 -i "$TUN" -o "$ap" -j ACCEPT 2>/dev/null || true

  # Packets are DNATed to the sing-box DNS hijack, which then applies USTB /
  # domestic / WARP DNS routing instead of forcing every query to Cloudflare.
  iptables -w 2 -t nat -C PREROUTING -i "$ap" -p udp --dport 53 \
    -j DNAT --to-destination 1.1.1.1:53 2>/dev/null || \
    iptables -w 2 -t nat -I PREROUTING 1 -i "$ap" -p udp --dport 53 \
      -j DNAT --to-destination 1.1.1.1:53 2>/dev/null || true
  iptables -w 2 -t nat -C PREROUTING -i "$ap" -p tcp --dport 53 \
    -j DNAT --to-destination 1.1.1.1:53 2>/dev/null || \
    iptables -w 2 -t nat -I PREROUTING 1 -i "$ap" -p tcp --dport 53 \
      -j DNAT --to-destination 1.1.1.1:53 2>/dev/null || true

  iptables -t mangle -N V6F_MSS 2>/dev/null || true
  iptables -t mangle -C V6F_MSS -p tcp --tcp-flags SYN,RST SYN \
    -j TCPMSS --set-mss 1240 2>/dev/null || \
    iptables -t mangle -A V6F_MSS -p tcp --tcp-flags SYN,RST SYN \
      -j TCPMSS --set-mss 1240 2>/dev/null || true
  iptables -t mangle -C FORWARD -i "$ap" -o "$TUN" -j V6F_MSS 2>/dev/null || \
    iptables -t mangle -I FORWARD 1 -i "$ap" -o "$TUN" -j V6F_MSS 2>/dev/null || true
  iptables -t mangle -C FORWARD -i "$TUN" -o "$ap" -j V6F_MSS 2>/dev/null || \
    iptables -t mangle -I FORWARD 1 -i "$TUN" -o "$ap" -j V6F_MSS 2>/dev/null || true

  ip6tables -t mangle -N V6F_MSS6 2>/dev/null || true
  ip6tables -t mangle -C V6F_MSS6 -p tcp --tcp-flags SYN,RST SYN \
    -j TCPMSS --set-mss 1220 2>/dev/null || \
    ip6tables -t mangle -A V6F_MSS6 -p tcp --tcp-flags SYN,RST SYN \
      -j TCPMSS --set-mss 1220 2>/dev/null || true
  ip6tables -t mangle -C FORWARD -i "$ap" -o "$TUN" -j V6F_MSS6 2>/dev/null || \
    ip6tables -t mangle -I FORWARD 1 -i "$ap" -o "$TUN" -j V6F_MSS6 2>/dev/null || true
  ip6tables -t mangle -C FORWARD -i "$TUN" -o "$ap" -j V6F_MSS6 2>/dev/null || \
    ip6tables -t mangle -I FORWARD 1 -i "$TUN" -o "$ap" -j V6F_MSS6 2>/dev/null || true

  ensure_hotspot_ipv6_rules

  ip rule show 2>/dev/null | grep -Eq "^135:.*iif $ap lookup $TABLE$" || \
    ip rule add pref 135 from all iif "$ap" lookup "$TABLE" 2>/dev/null || true

  hs_local=$(ip -o route show table local_network 2>/dev/null |
    awk -v d="$ap" '$0 ~ ("dev " d) {print $1}' | head -1)
  if [ -n "$hs_local" ]; then
    ip rule show 2>/dev/null | grep -Eq "^134:.*to $hs_local lookup local_network$" || {
      while ip rule del pref 134 lookup local_network 2>/dev/null; do :; done
      ip rule add pref 134 from all to "$hs_local" lookup local_network 2>/dev/null || true
    }
  fi
}

# 轻量查询系统 tethering，确保写 status.json 前不会先发布旧热点状态。
refresh_hotspot_state() {
  local td ts iface
  td=${1:-}
  [ -n "$td" ] || td=$(/system/bin/timeout 2 dumpsys tethering 2>/dev/null)
  ts=$(printf '%s\n' "$td" | grep -E '(wlan[0-9]+|ap[0-9]+|ap_br_(wlan|softap)[0-9]+) - TetheredState' | head -1)
  if [ -n "$ts" ]; then
    iface=$(echo "$ts" | awk '{print $1}')
    HS_CACHE=up
    HSIF_CACHE="${iface:-wlan1}"
  else
    iface=$(ap_iface 2>/dev/null)
    if [ -n "$iface" ]; then
      HS_CACHE=up; HSIF_CACHE="$iface"
    else
      HS_CACHE=down; HSIF_CACHE=wlan1
    fi
  fi
}

# 以系统 tethering 状态为准，避免接口 operstate 还显示 up、热点实际已掉的误判。
refresh_detail() {
  local td tw addr uplink_key old_uplink_key hs_net old_ssid
  old_ssid=$SSID_CACHE
  td=$(/system/bin/timeout 5 dumpsys tethering 2>/dev/null)
  refresh_hotspot_state "$td"
  tw=$(/system/bin/timeout 5 dumpsys wifi 2>/dev/null |
    grep -m2 -E 'mWifiInfo SSID|getConnectedClientList\(\)\.size\(\):')
  SSID_CACHE=$(printf '%s\n' "$tw" | grep -m1 'mWifiInfo SSID' |
    sed -E 's/.*SSID: "([^"]*)".*/\1/')
  [ -n "$SSID_CACHE" ] || SSID_CACHE="unknown"
  if [ "$SSID_CACHE" != "$old_ssid" ]; then
    rm -f "$RA_PREFIX_FILE" 2>/dev/null
  fi
  addr=$(ip addr show dev wlan0 2>/dev/null)
  V4_CACHE=$(printf '%s\n' "$addr" | grep -m1 'inet ' | awk '{print $2}')
  V6_CACHE=$(printf '%s\n' "$addr" | grep -m1 'inet6.*scope global' | awk '{print $2}')
  uplink_key="$SSID_CACHE|$V6_CACHE"
  old_uplink_key=$(cat "$IPV6_UPLINK_KEY_FILE" 2>/dev/null)
  if [ "$uplink_key" != "$old_uplink_key" ]; then
    rm -f "$IPV6_UPLINK_TS_FILE" "$IPV6_UPLINK_RESULT_FILE" \
      "$IPV6_UPLINK_SOURCE_FILE" "$IPV6_UPLINK_TS_FILE.tmp" \
      "$IPV6_UPLINK_RESULT_FILE.tmp" "$IPV6_UPLINK_SOURCE_FILE.tmp" 2>/dev/null
    echo "$uplink_key" > "$IPV6_UPLINK_KEY_FILE"
    IPV6_UPLINK_OK=0
    invalidate_health_cache
  fi
  NCL_CACHE=$(printf '%s\n' "$tw" | grep -m1 'getConnectedClientList().size():' \
    | sed 's/.*size(): //' | tr -dc '0-9')
  [ -n "$NCL_CACHE" ] || NCL_CACHE=$(printf '%s\n' "$td" | grep -c ' - Connected')
  NCL_CACHE=${NCL_CACHE:-0}
  # UI 的“隧道开”必须代表数据面已经可用，不能只看 sing-box 进程。
  TUN_CACHE=$(tunnel_ready >/dev/null 2>&1 && echo on || echo off)
  sync_hsdev
  if [ "$HS_CACHE" = "up" ]; then
    hs_net=$(ip -o -4 route show dev "$HSIF_CACHE" scope link 2>/dev/null |
      awk '$1 ~ /^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+\/[0-9]+$/ {print $1; exit}')
    [ -n "$hs_net" ] && HS_NET_CACHE=$hs_net
  else
    HS_NET_CACHE=""
  fi
}

start_hotspot() {
  # 缓存里是 down 或 sysfs 已掉才需要拉；5 秒内最多补一次，避免 app_process 反复堆积。
  if [ "$HS_CACHE" = "up" ] && hotspot_on; then return 0; fi
  local now last
  now=$(date +%s)
  last=$(cat "$HOT_TRY" 2>/dev/null || echo 0)
  if [ "$1" != "force" ] && [ -n "$last" ] && [ $((now - last)) -lt 10 ]; then
    return 0
  fi
  log "hotspot down, requesting tethering on ${HSIF_CACHE:-wlan1}"
  nohup app_process -Djava.class.path="$MODDIR/bin/hotspot_helper.jar:/apex/com.android.tethering/javalib/framework-tethering.jar" \
    /system/bin HotspotStarter >> "$LOG" 2>&1 &
  echo "$now" > "$HOT_TRY"
}

# ---- 物理网口 v4/v6 计数链（沿 App 版；幂等） ----
ensure_counters() {
  UP=wlan0
  # 只清理旧版遗留命名链，绝不在循环里重置当前计数链（否则累计字节数每轮清零）。
  for c in V6F_V4UP V6F_V4DN V6F_V6UP V6F_V6DN; do
    iptables -w 2 -F $c 2>/dev/null; iptables -w 2 -X $c 2>/dev/null
    ip6tables -w 2 -F $c 2>/dev/null; ip6tables -w 2 -X $c 2>/dev/null
  done
  # 当前四个计数链：仅在不存在时创建，仅在 hook 缺失时插入（保留既有字节计数）。
  iptables -w 2 -N V6F_UP4 2>/dev/null || true
  iptables -w 2 -C V6F_UP4 -j RETURN 2>/dev/null || iptables -w 2 -A V6F_UP4 -j RETURN
  iptables -w 2 -C OUTPUT -o $UP -j V6F_UP4 2>/dev/null || iptables -w 2 -I OUTPUT 1 -o $UP -j V6F_UP4
  iptables -w 2 -N V6F_DN4 2>/dev/null || true
  iptables -w 2 -C V6F_DN4 -j RETURN 2>/dev/null || iptables -w 2 -A V6F_DN4 -j RETURN
  iptables -w 2 -C INPUT -i $UP -j V6F_DN4 2>/dev/null || iptables -w 2 -I INPUT 1 -i $UP -j V6F_DN4
  ip6tables -w 2 -N V6F_UP6 2>/dev/null || true
  ip6tables -w 2 -C V6F_UP6 -j RETURN 2>/dev/null || ip6tables -w 2 -A V6F_UP6 -j RETURN
  ip6tables -w 2 -C OUTPUT -o $UP -j V6F_UP6 2>/dev/null || ip6tables -w 2 -I OUTPUT 1 -o $UP -j V6F_UP6
  ip6tables -w 2 -N V6F_DN6 2>/dev/null || true
  ip6tables -w 2 -C V6F_DN6 -j RETURN 2>/dev/null || ip6tables -w 2 -A V6F_DN6 -j RETURN
  ip6tables -w 2 -C INPUT -i $UP -j V6F_DN6 2>/dev/null || ip6tables -w 2 -I INPUT 1 -i $UP -j V6F_DN6
}
read_flow() {
  local raw lu4 ld4 lu6 ld6 save4 save6 counted
  raw=$(cat "$FLOWRAW" 2>/dev/null)
  set -- $raw
  lu4=${1:-0}; ld4=${2:-0}; lu6=${3:-0}; ld6=${4:-0}
  lu4=${lu4:-0}; ld4=${ld4:-0}; lu6=${lu6:-0}; ld6=${ld6:-0}
  # One snapshot per family avoids four lock waits in the 2-second status loop.
  # If the snapshot is unavailable, keep the previous published counters.
  save4=$(timeout 1 iptables-save -c 2>/dev/null)
  save6=$(timeout 1 ip6tables-save -c 2>/dev/null)
  if [ -n "$save4" ] && [ -n "$save6" ]; then
    counted=$(printf '%s\n@@@\n%s\n' "$save4" "$save6" | awk '
      $0 == "@@@" { family++; next }
      family == 0 && /^\[[0-9]+:[0-9]+\] -A V6F_UP4 -j RETURN/ { n=$1; gsub(/[\[\]]/, "", n); split(n, a, ":"); u4=a[2] + 0; next }
      family == 0 && /^\[[0-9]+:[0-9]+\] -A V6F_DN4 -j RETURN/ { n=$1; gsub(/[\[\]]/, "", n); split(n, a, ":"); d4=a[2] + 0; next }
      family == 1 && /^\[[0-9]+:[0-9]+\] -A V6F_UP6 -j RETURN/ { n=$1; gsub(/[\[\]]/, "", n); split(n, a, ":"); u6=a[2] + 0; next }
      family == 1 && /^\[[0-9]+:[0-9]+\] -A V6F_DN6 -j RETURN/ { n=$1; gsub(/[\[\]]/, "", n); split(n, a, ":"); d6=a[2] + 0; next }
      END { print u4 + 0, d4 + 0, u6 + 0, d6 + 0 }
    ')
    set -- $counted
    u4=${1:-$lu4}; d4=${2:-$ld4}; u6=${3:-$lu6}; d6=${4:-$ld6}
  else
    u4=$lu4; d4=$ld4; u6=$lu6; d6=$ld6
  fi
  echo "$u4 $d4 $u6 $d6" > "$FLOWRAW"
}

# ---- 隧道/路由（沿 App 的 startTunnel + tunSetup） ----
is_module_singbox() {
  local p=$1 exe cmd
  [ -n "$p" ] || return 1
  exe=$(readlink "/proc/$p/exe" 2>/dev/null)
  case "$exe" in
    "$BIN"|"$BIN (deleted)"|"$MODDIR/bin/sing-box"*|*"/data/adb/modules/"*"/bin/sing-box"*)
      return 0
      ;;
  esac
  cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
  case "$cmd" in
    *"$BIN"*) return 0 ;;
  esac
  return 1
}

tunnel_pid() {
  local p found=0
  # Android may expose argv[0] as "sing-box" even though the module launched
  # the binary by its full path. Match the process name instead of cmdline.
  for p in $(pidof sing-box 2>/dev/null) $(pgrep -x sing-box 2>/dev/null); do
    case "$p" in
      ''|*[!0-9]*) continue ;;
    esac
    if kill -0 "$p" 2>/dev/null && is_module_singbox "$p"; then
      found=1
      break
    fi
  done
  if [ "$found" != "1" ]; then
    p=$(cat "$PIDFILE" 2>/dev/null)
    case "$p" in
      ''|*[!0-9]*) p="" ;;
    esac
    if [ -n "$p" ] && kill -0 "$p" 2>/dev/null; then
      case "$(cat "/proc/$p/comm" 2>/dev/null)" in
        sing-box) is_module_singbox "$p" && found=1 ;;
      esac
    fi
  fi
  if [ "$found" = "1" ]; then
    echo "$p" > "$PIDFILE"
    echo "$p"
    return 0
  fi
  rm -f "$PIDFILE" 2>/dev/null
  return 1
}

tunnel_proc() { tunnel_pid >/dev/null 2>&1; }

bump_tunnel_generation() {
  case "$TUN_GENERATION" in ''|*[!0-9]*) TUN_GENERATION=0 ;; esac
  TUN_GENERATION=$((TUN_GENERATION + 1))
  echo "$TUN_GENERATION" > "$TUN_GENERATION_FILE" 2>/dev/null
}

tunnel_ready_fail() {
  local now
  now=$(date +%s)
  if [ $((now - TUN_READY_FAIL_AT)) -ge 5 ]; then
    logw "tunnel readiness failed: $1"
    TUN_READY_FAIL_AT=$now
  fi
  return 1
}

tunnel_ready() {
  tunnel_proc || { tunnel_ready_fail "process"; return 1; }
  ip link show warp0 >/dev/null 2>&1 ||
    { tunnel_ready_fail "warp0 link"; return 1; }
  ip route show table "$TABLE" 2>/dev/null |
    grep -q '^default dev warp0' ||
    { tunnel_ready_fail "IPv4 default route"; return 1; }
  ip -6 route show table "$TABLE" 2>/dev/null |
    grep -q '^default dev warp0' ||
    { tunnel_ready_fail "IPv6 default route"; return 1; }
  return 0
}

uplink_ipv6_ready() {
  local dev=${UP:-wlan0}
  ip -6 route show table "$dev" 2>/dev/null |
    grep -q "^default .* dev $dev "
}

worker_lock_running() {
  local dir=$1 pid state
  [ -d "$dir" ] || return 1
  pid=$(cat "$dir/pid" 2>/dev/null)
  case "$pid" in
    ''|*[!0-9]*) return 1 ;;
  esac
  kill -0 "$pid" 2>/dev/null || return 1
  state=$(awk '{print $3}' "/proc/$pid/stat" 2>/dev/null)
  [ "$state" != "Z" ]
}

clean_worker_lock() {
  local dir=$1
  rm -f "$dir/pid" "$dir/owner" 2>/dev/null
  rmdir "$dir" 2>/dev/null || true
}

uplink_ipv6_probe() {
  local dev=${UP:-wlan0} addr url rule_added ok preferred rest sources
  preferred=""
  rest=""
  sources=$(cat "$IPV6_UPLINK_SOURCE_FILE" 2>/dev/null || true)
  for addr in $(ip -6 addr show dev "$dev" 2>/dev/null |
    awk '$0 ~ /scope global/ {split($2, a, "/"); print a[1]}'); do
    case "$addr" in
      fe80:*|fd*|fc*) continue ;;
    esac
    if [ "$addr" = "$sources" ]; then
      preferred=$addr
    else
      rest="$rest $addr"
    fi
  done
  sources="${preferred}${rest}"
  for addr in $sources; do
    rule_added=0
    ip -6 rule add pref 129 from "$addr" lookup "$dev" 2>/dev/null && rule_added=1
    ok=0
    for url in $IPV6_TEST_URLS; do
      if [ "$rule_added" = "1" ]; then
        curl -6 --interface "$addr" --noproxy '*' -sS -o /dev/null \
          --connect-timeout 2 --max-time 4 "$url" 2>/dev/null && ok=1
      else
        curl -6 --interface "$dev" --noproxy '*' -sS -o /dev/null \
          --connect-timeout 2 --max-time 4 "$url" 2>/dev/null && ok=1
      fi
      [ "$ok" = "1" ] && break
    done
    [ "$rule_added" = "1" ] &&
      ip -6 rule del pref 129 from "$addr" lookup "$dev" 2>/dev/null || true
    if [ "$ok" = "1" ]; then
      printf '%s\n' "$addr" > "$IPV6_UPLINK_SOURCE_FILE.tmp" 2>/dev/null &&
        mv -f "$IPV6_UPLINK_SOURCE_FILE.tmp" "$IPV6_UPLINK_SOURCE_FILE" 2>/dev/null
      return 0
    fi
  done
  return 1
}

start_uplink_ipv6_worker() {
  if worker_lock_running "$IPV6_UPLINK_LOCK"; then
    return 0
  fi
  clean_worker_lock "$IPV6_UPLINK_LOCK"
  mkdir "$IPV6_UPLINK_LOCK" 2>/dev/null || return 1
  (
    trap 'rm -f "$IPV6_UPLINK_PID_FILE" 2>/dev/null; rmdir "$IPV6_UPLINK_LOCK" 2>/dev/null' 0 1 2 15
    if uplink_ipv6_probe; then result=1; else result=0; fi
    ts=$(date +%s)
    echo "$result" > "$IPV6_UPLINK_RESULT_FILE.tmp"
    echo "$ts" > "$IPV6_UPLINK_TS_FILE.tmp"
    mv -f "$IPV6_UPLINK_RESULT_FILE.tmp" "$IPV6_UPLINK_RESULT_FILE" 2>/dev/null
    mv -f "$IPV6_UPLINK_TS_FILE.tmp" "$IPV6_UPLINK_TS_FILE" 2>/dev/null
  ) >> "$DBGLOG" 2>&1 &
  echo $! > "$IPV6_UPLINK_PID_FILE" 2>/dev/null
}

# Never block the 2-second status loop on IPv6 HTTP probes. Unknown or stale
# values fail closed; a background worker publishes the next verdict atomically.
uplink_ipv6_usable() {
  local now ts result age
  now=$(date +%s)
  ts=$(cat "$IPV6_UPLINK_TS_FILE" 2>/dev/null)
  result=$(cat "$IPV6_UPLINK_RESULT_FILE" 2>/dev/null)
  case "$ts" in ''|*[!0-9]*) ts=0 ;; esac
  case "$result" in 0|1) ;; *) result=0 ;; esac
  age=$((now - ts))
  if [ "$ts" -gt 0 ] && [ "$age" -ge 0 ] && [ "$age" -le "$IPV6_UPLINK_CACHE_TTL" ]; then
    IPV6_UPLINK_CHECK_AT=$ts
    IPV6_UPLINK_OK=$result
    [ "$result" = "1" ]
    return
  fi
  # A previously verified path remains usable while its refresh completes,
  # but the sticky window is bounded so a dead uplink still fails closed.
  if [ "$ts" -gt 0 ] && [ "$result" = "1" ] &&
     [ "$age" -gt "$IPV6_UPLINK_CACHE_TTL" ] &&
     [ "$age" -le "$IPV6_UPLINK_STICKY_TTL" ]; then
    start_uplink_ipv6_worker
    IPV6_UPLINK_CHECK_AT=$now
    IPV6_UPLINK_OK=1
    return 0
  fi
  start_uplink_ipv6_worker
  IPV6_UPLINK_CHECK_AT=$now
  IPV6_UPLINK_OK=0
  return 1
}

stop_tunnel_proc() {
  local p i
  bump_tunnel_generation
  p=$(tunnel_pid 2>/dev/null)
  if [ -n "$p" ]; then
    logw "stopping tunnel pid $p"
    kill "$p" 2>/dev/null || true
    i=0
    while [ "$i" -lt 3 ] && kill -0 "$p" 2>/dev/null; do
      sleep 0.1
      i=$((i + 1))
    done
    kill -0 "$p" 2>/dev/null && kill -9 "$p" 2>/dev/null || true
  fi
  rm -f "$PIDFILE" 2>/dev/null
}

control_endpoint() {
  [ -f "$CONFIG" ] || return 1
  awk '
    /"type"[[:space:]]*:[[:space:]]*"masque"/ { in_masque=1 }
    in_masque && /"server"[[:space:]]*:/ {
      line=$0
      sub(/^.*"server"[[:space:]]*:[[:space:]]*"/, "", line)
      sub(/".*$/, "", line)
      if (line != "") { print line; exit }
    }
  ' "$CONFIG" 2>/dev/null
}

config_hash() {
  [ -f "$CONFIG" ] || return 1
  cksum "$CONFIG" 2>/dev/null | awk '{print $1 ":" $2}'
}

health_network_key() {
  printf '%s|%s' "${SSID_CACHE:-unknown}" "${V6_CACHE:-}"
}

start_tunnel() {
  [ -f "$CONFIG" ] || { loge "config missing, skip tunnel"; return 1; }
  [ -x "$BIN" ] || { loge "sing-box missing: $BIN"; return 1; }
  RULE_DIR="$MODDIR/etc/rules"
  [ -d "$RULE_DIR" ] || { loge "rules dir missing: $RULE_DIR"; return 1; }
  for r in geoip-cn.srs geosite-cn.srs geosite-category-ads-all.srs adblockfilters.srs anti-ad.srs; do
    if [ ! -f "$RULE_DIR/$r" ]; then
      loge "rule file missing: $RULE_DIR/$r"
      return 1
    fi
    cp -f "$RULE_DIR/$r" "/data/local/tmp/$r" 2>/dev/null || { loge "rule copy failed: $r"; return 1; }
    chmod 644 "/data/local/tmp/$r" 2>/dev/null
  done
  cp "$CONFIG" "$CFG" 2>/dev/null || { loge "config copy failed"; return 1; }
  config_hash > "$CONFIG_HASH_FILE" 2>/dev/null
  stop_tunnel_proc
  : > "$TUNLOG" 2>/dev/null || { loge "log open failed: $TUNLOG"; return 1; }
  # Start sing-box in a detached session and let the launcher exit immediately.
  # The process is then reparented to init, so restarting v6brain from the
  # watchdog cannot tear down an otherwise healthy tunnel.
  if [ -x /system/bin/setsid ]; then
    /system/bin/setsid sh -c '
      "$1" run -c "$2" >> "$3" 2>&1 < /dev/null &
      echo $! > "$4"
    ' sh "$BIN" "$CFG" "$TUNLOG" "$PIDFILE" >/dev/null 2>&1
  else
    sh -c '
      "$1" run -c "$2" >> "$3" 2>&1 < /dev/null &
      echo $! > "$4"
    ' sh "$BIN" "$CFG" "$TUNLOG" "$PIDFILE" >/dev/null 2>&1
  fi || { loge "sing-box launcher failed"; return 1; }
  i=0
  while [ "$i" -lt 20 ] && ! tunnel_proc; do
    sleep 0.1
    i=$((i + 1))
  done
  tunnel_proc || { loge "sing-box did not start"; rm -f "$PIDFILE"; return 1; }
  log "tunnel started"
  return 0
}

clean_routes() {
  local d cc cv4 cv6 hs_local
  HSDEV=${HSDEV:-wlan1}
  UP=${UP:-wlan0}
  TUN=warp0
  remove_hotspot_ipv6_rules
  # Older prototypes could leave this at any priority. If it survives, the
  # MASQUE endpoint is routed back into warp0 and the tunnel self-loops.
  while ip rule del oif "$TUN" lookup "$TABLE" 2>/dev/null; do :; done
  while ip -6 rule del oif "$TUN" lookup "$TABLE" 2>/dev/null; do :; done
  for d in $CAMPUS_DIRECT_IPS; do
    while ip rule del pref 130 to "$d/32" lookup "$UP" 2>/dev/null; do :; done
  done
  while ip rule del pref 132 fwmark "$DIRECT_MARK" lookup "$UP" 2>/dev/null; do :; done
  while ip -6 rule del pref 132 fwmark "$DIRECT_MARK" lookup "$UP" 2>/dev/null; do :; done
  while ip rule del pref 200 lookup "$TABLE" 2>/dev/null; do :; done
  while ip -6 rule del pref 200 lookup "$TABLE" 2>/dev/null; do :; done
  for d in "$HSDEV" wlan1 softap0 ap0 ap_br_wlan0 ap_br_softap0; do
    [ -n "$d" ] || continue
    while ip rule del pref 135 iif "$d" lookup "$TABLE" 2>/dev/null; do :; done
    while ip -6 rule del pref 135 iif "$d" lookup "$UP" 2>/dev/null; do :; done
    while ip -6 rule del pref 135 iif "$d" lookup "$TABLE" 2>/dev/null; do :; done
    hs_local=$(ip -o route show table local_network 2>/dev/null |
      awk -v x="$d" '$0 ~ ("dev " x) {print $1; exit}')
    [ -n "$hs_local" ] &&
      ip rule del pref 134 to "$hs_local" lookup local_network 2>/dev/null || true
  done
  cc=$(control_endpoint 2>/dev/null || true)
  case "$cc" in
    *:*) while ip -6 rule del pref 140 to "$cc/128" lookup "$UP" 2>/dev/null; do :; done ;;
  esac
  cv4=$(ip route show 2>/dev/null |
    awk -v d="$UP" '/proto kernel scope link/ && $0 ~ ("dev " d " ") {print $1; exit}')
  cv6=$(ip -6 route show 2>/dev/null |
    awk -v d="$UP" '/proto kernel scope link/ && $0 ~ ("dev " d " ") {print $1; exit}')
  [ -n "$cv4" ] && ip rule del pref 134 to "$cv4" lookup "$UP" 2>/dev/null || true
  [ -n "$cv6" ] && ip -6 rule del pref 134 to "$cv6" lookup "$UP" 2>/dev/null || true
  # 清理所有可能用过的热点接口，避免系统切换 AP 接口名后留下旧规则。
  for D in "$HSDEV" wlan1 softap0 ap0 ap_br_wlan0 ap_br_softap0; do
    [ -n "$D" ] || continue
    while iptables -D FORWARD -i "$D" -o "$TUN" -j ACCEPT 2>/dev/null; do :; done
    while iptables -D FORWARD -i "$TUN" -o "$D" -j ACCEPT 2>/dev/null; do :; done
    while ip6tables -D FORWARD -i "$D" -o "$TUN" -j ACCEPT 2>/dev/null; do :; done
    while ip6tables -D FORWARD -i "$TUN" -o "$D" -j ACCEPT 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$D" -o "$TUN" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$TUN" -o "$D" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$D" -o "$TUN" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$TUN" -o "$D" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --clamp-mss-to-pmtu 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$D" -o "$TUN" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1240 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$TUN" -o "$D" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1240 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$D" -o "$TUN" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1220 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$TUN" -o "$D" -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1220 2>/dev/null; do :; done
    while iptables -w 2 -t nat -D PREROUTING -i "$D" -p udp --dport 53 -j DNAT --to-destination 1.1.1.1:53 2>/dev/null; do :; done
    while iptables -w 2 -t nat -D PREROUTING -i "$D" -p tcp --dport 53 -j DNAT --to-destination 1.1.1.1:53 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$D" -o "$TUN" -j V6F_MSS 2>/dev/null; do :; done
    while iptables -t mangle -D FORWARD -i "$TUN" -o "$D" -j V6F_MSS 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$D" -o "$TUN" -j V6F_MSS6 2>/dev/null; do :; done
    while ip6tables -t mangle -D FORWARD -i "$TUN" -o "$D" -j V6F_MSS6 2>/dev/null; do :; done
  done
  ip route flush table $TABLE 2>/dev/null || true
  ip -6 route flush table $TABLE 2>/dev/null || true
  while iptables -t nat -D POSTROUTING -o "$TUN" -j "$HOTSPOT_NAT_CHAIN" 2>/dev/null; do :; done
  iptables -t nat -F "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
  iptables -t nat -X "$HOTSPOT_NAT_CHAIN" 2>/dev/null || true
  iptables -t mangle -F V6F_MSS 2>/dev/null || true
  iptables -t mangle -X V6F_MSS 2>/dev/null || true
  ip6tables -t mangle -F V6F_MSS6 2>/dev/null || true
  ip6tables -t mangle -X V6F_MSS6 2>/dev/null || true
}

tun_teardown() {
  HEALTH_VERIFIED=0
  HEALTH_GRACE_UNTIL=0
  stop_tunnel_proc
  clean_routes
  apply_fail_closed
}

start_and_setup() {
  # Address changes made here are included in the fingerprint written by
  # tun_setup(), so the main loop does not rebuild the tunnel immediately.
  ensure_ipv6
  start_tunnel || return 1
  if ! tun_setup; then
    loge "tun setup failed, rolling back"
    tun_teardown
    return 1
  fi
  return 0
}

tun_setup() {
  UP=${UP:-wlan0}; HSDEV=${HSDEV:-wlan1}
  HEALTH_VERIFIED=0
  CC=$(control_endpoint 2>/dev/null)
  [ -n "$CC" ] || logw "masque endpoint not parsed; bind_interface remains the control route"
  TUN=warp0
  sync_hsdev
  clean_routes
  ip route flush table $TABLE 2>/dev/null || true
  ip -6 route flush table $TABLE 2>/dev/null || true
  i=0
  while [ "$i" -lt 60 ]; do
    # Long TUN initialization must not look like a stalled brain to watchdog.
    touch "$STATUS" 2>/dev/null || true
    tunnel_proc || { loge "sing-box exited before tun $TUN was ready"; return 1; }
    link_ready=0
    v4_ready=0
    v6_ready=0
    ip link show "$TUN" >/dev/null 2>&1 && link_ready=1
    ip -4 addr show dev "$TUN" 2>/dev/null | grep -q 'inet ' && v4_ready=1
    ip -6 addr show dev "$TUN" 2>/dev/null | grep -q 'inet6 ' && v6_ready=1
    if [ "$link_ready$v4_ready$v6_ready" = "111" ]; then
      sleep 1
      tunnel_proc || { loge "sing-box exited while stabilizing tun $TUN"; return 1; }
      err4=$("$IP_BIN" route replace table "$TABLE" default dev "$TUN" mtu 1280 2>&1)
      r4=$?
      err6=$("$IP_BIN" -6 route replace table "$TABLE" default dev "$TUN" mtu 1280 2>&1)
      r6=$?
      if [ "$r4" -eq 0 ] && [ "$r6" -eq 0 ]; then
        break
      fi
      logw "tun route install retry: IP=$IP_BIN TUN=$TUN TABLE=$TABLE IPv4=$r4 IPv6=$r6 err4=$err4 err6=$err6"
    elif [ $((i % 10)) -eq 0 ]; then
      logw "tun wait: link=$link_ready IPv4=$v4_ready IPv6=$v6_ready"
    fi
    sleep 1
    i=$((i + 1))
  done
  [ "$i" -lt 60 ] || { loge "tun $TUN addresses/routes not ready after 60s"; return 1; }
  # Some sing-box/TUN initialization paths can re-add the interface rule after
  # the first cleanup. Remove it again once warp0 is fully ready.
  while ip rule del oif "$TUN" lookup "$TABLE" 2>/dev/null; do :; done
  while ip -6 rule del oif "$TUN" lookup "$TABLE" 2>/dev/null; do :; done
  sysctl -w net.ipv4.ip_forward=1 >/dev/null 2>&1
  sysctl -w net.ipv6.conf.all.forwarding=1 >/dev/null 2>&1
  ip rule add pref 132 from all fwmark $DIRECT_MARK lookup $UP 2>/dev/null || true
  ip -6 rule add pref 132 from all fwmark $DIRECT_MARK lookup $UP 2>/dev/null || true
  case "$CC" in *:*) ip -6 rule add pref 140 from all to $CC/128 lookup $UP 2>/dev/null || true;; esac
  # Keep captive-portal probes on Wi-Fi even while the WARP default route is active.
  for d in $CAMPUS_DIRECT_IPS; do
    ip rule add pref 130 from all to $d/32 lookup $UP 2>/dev/null || true
  done
  HS=$(ip -o route show table local_network 2>/dev/null | awk '/ dev '$HSDEV' / {print $1}' | head -1)
  [ -n "$HS" ] && ip rule add pref 134 from all to $HS lookup local_network 2>/dev/null || true
  CV4=$(ip route show 2>/dev/null | awk '/proto kernel scope link/ && /dev '$UP'/ {print $1}' | head -1)
  [ -n "$CV4" ] && ip rule add pref 134 from all to $CV4 lookup $UP 2>/dev/null || true
  CV6=$(ip -6 route show 2>/dev/null | awk '/proto kernel scope link/ && /dev '$UP'/ {print $1}' | head -1)
  [ -n "$CV6" ] && ip -6 rule add pref 134 from all to $CV6 lookup $UP 2>/dev/null || true
  ip rule add pref 135 from all iif $HSDEV lookup $TABLE 2>/dev/null || true
  ip -6 rule add pref 135 from all iif $HSDEV lookup $UP 2>/dev/null || true
  ip rule add pref 200 from all lookup $TABLE 2>/dev/null || true
  ip -6 rule add pref 200 from all lookup $TABLE 2>/dev/null || true
  if [ "$STRICT_HEALTH_GATE" = "1" ]; then
    HEALTH_GRACE_UNTIL=0
  else
    HEALTH_GRACE_UNTIL=$(( $(date +%s) + HEALTH_GRACE_SECONDS ))
  fi
  sync_route_fingerprint
  log "tun routes installed"
}

stop_tunnel() {
  enter_normal_v4
}

terminate_process_tree() {
  local pid=$1 child
  [ -n "$pid" ] || return 0
  [ "$pid" != "$$" ] || return 0
  for child in $(pgrep -P "$pid" 2>/dev/null); do
    terminate_process_tree "$child"
  done
  kill -TERM "$pid" 2>/dev/null || true
}

force_process_tree() {
  local pid=$1 child
  [ -n "$pid" ] || return 0
  [ "$pid" != "$$" ] || return 0
  for child in $(pgrep -P "$pid" 2>/dev/null); do
    force_process_tree "$child"
  done
  kill -9 "$pid" 2>/dev/null || true
}

stop_pid_file() {
  local file=$1 pid i
  pid=$(cat "$file" 2>/dev/null)
  case "$pid" in
    ''|*[!0-9]*) rm -f "$file" 2>/dev/null; return 0 ;;
  esac
  terminate_process_tree "$pid"
  i=0
  while [ "$i" -lt 10 ] && kill -0 "$pid" 2>/dev/null; do
    sleep 0.1
    i=$((i + 1))
  done
  kill -0 "$pid" 2>/dev/null && kill -9 "$pid" 2>/dev/null || true
  rm -f "$file" 2>/dev/null
}

stop_watchdog_processes() {
  local p cmd
  for p in $(pgrep -f "$MODDIR/watchdog.sh" 2>/dev/null); do
    [ "$p" = "$$" ] && continue
    cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
    case "$cmd" in
      *"$MODDIR/watchdog.sh"*)
        terminate_process_tree "$p"
        sleep 0.1
        kill -0 "$p" 2>/dev/null && kill -9 "$p" 2>/dev/null || true
        ;;
    esac
  done
}

watchdog_restart_owns_this_brain() {
  local watchdog_pid watchdog_cmd
  watchdog_pid=$(cat "$WATCHDOG_RESTART_FILE" 2>/dev/null)
  case "$watchdog_pid" in
    ''|*[!0-9]*) return 1 ;;
  esac
  kill -0 "$watchdog_pid" 2>/dev/null || return 1
  watchdog_cmd=$(tr '\0' ' ' < "/proc/$watchdog_pid/cmdline" 2>/dev/null)
  case "$watchdog_cmd" in
    *"$MODDIR/watchdog.sh"*) return 0 ;;
  esac
  return 1
}

stop_other_brain_processes() {
  local p cmd
  for p in $(pgrep -f "$MODDIR/v6brain.sh" 2>/dev/null); do
    [ "$p" = "$$" ] && continue
    cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
    case "$cmd" in
      *"--cleanup"*) continue ;;
      *"$MODDIR/v6brain.sh"*)
        terminate_process_tree "$p"
        sleep 0.1
        kill -0 "$p" 2>/dev/null && kill -9 "$p" 2>/dev/null || true
        ;;
    esac
  done
}

stop_ipv6_scanners() {
  local file
  for file in "$IPV6_SCAN_PID_BASE" "$IPV6_SCAN_PID_BASE".*; do
    [ -f "$file" ] && stop_pid_file "$file"
  done
}

remove_all_managed_ipv6() {
  local file
  IF=wlan0
  for file in "$IPV6_MANAGED_BASE" "$IPV6_MANAGED_BASE".*; do
    [ -f "$file" ] && remove_managed_ipv6_file "$file"
  done
}

cleanup_freeflow_runtime() {
  HEALTH_VERIFIED=0
  HEALTH_GRACE_UNTIL=0
  STRICT_HEALTH_GATE=0
  TUN_CACHE=off
  FF_CACHE=off
  RECOVERY_VERIFY_AT=0
  NEXT_RECOVER_AT=0
  echo off > "$STATE/ff" 2>/dev/null
  stop_tunnel_proc
  invalidate_health_cache
  stop_pid_file "$IPV6_UPLINK_PID_FILE"
  clean_worker_lock "$IPV6_UPLINK_LOCK"
  stop_ipv6_scanners
  stop_hotspot_ra
  clean_routes
  remove_hotspot_forward_rules
  clear_fail_closed
  remove_all_managed_ipv6
  rm -f "$FLOWBASE" "$TUNSTART_TS" "$ROUTE_FP_FILE" \
    "$HEALTH_PID_FILE" "$HEALTH_OWNER_FILE" "$IPV6_UPLINK_PID_FILE" 2>/dev/null
  rmdir "$HEALTH_LOCK" "$IPV6_UPLINK_LOCK" 2>/dev/null || true
}

enter_normal_v4() {
  echo 0 > "$ENABLED" 2>/dev/null
  cleanup_freeflow_runtime
  NORMAL_CLEAN_DONE=1
  log "normal V4 mode active; tunnel and freeflow rules removed"
}

cleanup_runtime() {
  if [ "$CLEANUP_DONE" = "1" ]; then
    return 0
  fi
  CLEANUP_DONE=1
  if watchdog_restart_owns_this_brain; then
    logw "preserving watchdog during controlled brain restart"
    cleanup_freeflow_runtime
    NORMAL_CLEAN_DONE=0
  else
    stop_watchdog_processes
    enter_normal_v4
  fi
  stop_other_brain_processes
  stop_event_listeners
  rm -f "$PIDFILE" "$RA_DAEMON_PID" "$RA_DAEMON_PREFIX" \
    "$RA_DAEMON_PREFIX.tmp" "$STATE/hotspot_ra.prefix.tmp" \
    "$HEALTH_PID_FILE" "$HEALTH_OWNER_FILE" "$IPV6_UPLINK_PID_FILE" \
    "$BRAIN_LOCKDIR/pid" 2>/dev/null
  rmdir "$HEALTH_LOCK" "$IPV6_UPLINK_LOCK" 2>/dev/null || true
  rmdir "$BRAIN_LOCKDIR" 2>/dev/null || true
  log "runtime cleanup complete"
}

# ---- 免流健康检查（warp=on 才算真免流） ----
health_freeflow() {
  local url trace warp colo latency exit_out latency_out best_exit best_latency
  exit_out=$1
  latency_out=$2
  best_exit=""
  best_latency=0
  for url in $HEALTH_TRACE_URLS; do
    trace=$(curl -sS --connect-timeout 2 --max-time 4 \
      -w '\n__v6_time=%{time_total}' "$url" 2>/dev/null)
    warp=$(printf '%s\n' "$trace" | sed -n 's/^warp=//p' | head -1)
    colo=$(printf '%s\n' "$trace" | sed -n 's/^colo=//p' | head -1)
    latency=$(printf '%s\n' "$trace" | sed -n 's/^__v6_time=//p' | head -1)
    case "$latency" in
      ''|*[!0-9.]*) latency=0 ;;
    esac
    latency=$(awk -v t="$latency" 'BEGIN { printf "%d", t * 1000 }')
    case "$colo" in
      [A-Za-z][A-Za-z][A-Za-z])
        [ -n "$best_exit" ] || best_exit=$colo
        ;;
    esac
    if [ "$latency" -gt 0 ] &&
       { [ "$best_latency" -le 0 ] || [ "$latency" -lt "$best_latency" ]; }; then
      best_latency=$latency
    fi
    if [ "$warp" = "on" ]; then
      WARP_EXIT=$colo
      printf '%s\n' "$colo" > "$STATE/warp_exit"
      printf '%s\n' "$colo" > "$exit_out"
      printf '%s\n' "$latency" > "$latency_out"
      echo on
      return 0
    fi
  done
  if [ -n "$best_exit" ]; then
    WARP_EXIT=$best_exit
    printf '%s\n' "$best_exit" > "$STATE/warp_exit"
  fi
  printf '%s\n' "$best_exit" > "$exit_out"
  printf '%s\n' "$best_latency" > "$latency_out"
  echo off; return 1
}

health_portal() {
  local body result ip4 mac
  ip4=$(ip -4 addr show dev wlan0 2>/dev/null |
    awk '/inet / {sub(/\/.*/, "", $2); print $2; exit}')
  mac=$(cat /sys/class/net/wlan0/address 2>/dev/null | tr -d ':')
  [ -n "$ip4" ] || { echo unknown; return 0; }
  [ -n "$mac" ] || { echo unknown; return 0; }
  body=$(curl -4 --interface wlan0 --noproxy '*' -sS \
    --connect-timeout 2 --max-time 4 \
    "$PORTAL_STATUS_URL?callback=v6health&user_account=drcom&user_password=123&wlan_user_mac=$mac&wlan_user_ip=$ip4&curr_user_ip=$ip4&jsVersion=4.1&v=$(date +%s)" 2>/dev/null)
  result=$(printf '%s' "$body" |
    sed -n 's/.*"result"[[:space:]]*:[[:space:]]*\([01]\).*/\1/p' |
    head -n 1)
  case "$result" in
    1) echo valid ;;
    0) echo invalid ;;
    *) echo unknown ;;
  esac
}

start_health_worker() {
  local gen key work token
  if worker_lock_running "$HEALTH_LOCK"; then
    return 0
  fi
  gen=$TUN_GENERATION
  key=$(health_network_key)
  HEALTH_WORK_SEQ=$((HEALTH_WORK_SEQ + 1))
  token="$gen.$$.$HEALTH_WORK_SEQ"
  work="$STATE/health.work.$token"
  clean_worker_lock "$HEALTH_LOCK"
  mkdir "$HEALTH_LOCK" 2>/dev/null || return 1
  printf '%s\n' "$token" > "$HEALTH_OWNER_FILE" 2>/dev/null || {
    clean_worker_lock "$HEALTH_LOCK"
    return 1
  }
  rm -rf "$work" 2>/dev/null
  mkdir "$work" 2>/dev/null || { clean_worker_lock "$HEALTH_LOCK"; return 1; }
  (
    trap 'for j in $(jobs -p); do kill "$j" 2>/dev/null || true; done; rm -rf "$work" 2>/dev/null; if [ "$(cat "$HEALTH_OWNER_FILE" 2>/dev/null)" = "$token" ]; then rm -f "$HEALTH_PID_FILE" "$HEALTH_OWNER_FILE" 2>/dev/null; rmdir "$HEALTH_LOCK" 2>/dev/null; fi' 0 1 2 15
    health_freeflow "$work/exit" "$work/latency" > "$work/ff" &
    ff_pid=$!
    health_portal > "$work/portal" &
    portal_pid=$!
    wait "$ff_pid" 2>/dev/null || true
    wait "$portal_pid" 2>/dev/null || true
    cur_gen=$(cat "$TUN_GENERATION_FILE" 2>/dev/null)
    case "$cur_gen" in ''|*[!0-9]*) cur_gen=0 ;; esac
    cur_key=$(health_network_key)
    [ "$cur_gen" = "$gen" ] && [ "$cur_key" = "$key" ] || exit 0
    ff=$(cat "$work/ff" 2>/dev/null)
    case "$ff" in on) ;; *) ff=off ;; esac
    portal=$(cat "$work/portal" 2>/dev/null)
    case "$portal" in valid|invalid|unknown) ;; *) portal=unknown ;; esac
    uts=$(cat "$IPV6_UPLINK_TS_FILE" 2>/dev/null)
    ures=$(cat "$IPV6_UPLINK_RESULT_FILE" 2>/dev/null)
    case "$uts" in ''|*[!0-9]*) uts=0 ;; esac
    case "$ures" in 0|1) ;; *) ures=0 ;; esac
    hnow=$(date +%s)
    if [ "$uts" -le 0 ] || [ $((hnow - uts)) -gt "$IPV6_UPLINK_STICKY_TTL" ]; then
      start_uplink_ipv6_worker
      ures=0
    fi
    ts=$(date +%s)
    printf '%s\n' "$ff" > "$work/ff.publish"
    printf '%s\n' "$ts" > "$work/ts.publish"
    printf '%s\n' "$portal" > "$work/portal.publish"
    printf '%s\n' "$ures" > "$work/campus.publish"
    printf '%s\n' "$gen" > "$work/generation.publish"
    printf '%s\n' "$key" > "$work/network.publish"
    mv -f "$work/ff.publish" "$HEALTH_FF_FILE" 2>/dev/null
    mv -f "$work/portal.publish" "$HEALTH_PORTAL_FILE" 2>/dev/null
    mv -f "$work/campus.publish" "$HEALTH_CAMPUS_FILE" 2>/dev/null
    mv -f "$work/generation.publish" "$HEALTH_GENERATION_FILE" 2>/dev/null
    mv -f "$work/network.publish" "$HEALTH_NETWORK_FILE" 2>/dev/null
    mv -f "$work/exit" "$HEALTH_EXIT_FILE" 2>/dev/null
    mv -f "$work/latency" "$HEALTH_LATENCY_FILE" 2>/dev/null
    mv -f "$work/ts.publish" "$HEALTH_TS_FILE" 2>/dev/null
  ) >> "$DBGLOG" 2>&1 &
  echo $! > "$HEALTH_PID_FILE" 2>/dev/null
}

invalidate_health_cache() {
  local pid
  pid=$(cat "$HEALTH_PID_FILE" 2>/dev/null)
  case "$pid" in
    ''|*[!0-9]*) ;;
    *) kill "$pid" 2>/dev/null || true ;;
  esac
  clean_worker_lock "$HEALTH_LOCK"
  rm -f "$HEALTH_TS_FILE" "$HEALTH_FF_FILE" "$HEALTH_TS_FILE.tmp" \
    "$HEALTH_FF_FILE.tmp" "$HEALTH_LATENCY_FILE" "$HEALTH_EXIT_FILE" \
    "$HEALTH_PORTAL_FILE" "$HEALTH_CAMPUS_FILE" \
    "$HEALTH_PORTAL_FILE.tmp" "$HEALTH_CAMPUS_FILE.tmp" \
    "$HEALTH_GENERATION_FILE" "$HEALTH_NETWORK_FILE" 2>/dev/null
  HEALTH_SEEN=0
  HEALTH_AT=0
  FF_CACHE=off
}

consume_health_result() {
  local ts ff hnow
  ts=$(cat "$HEALTH_TS_FILE" 2>/dev/null)
  case "$ts" in ''|*[!0-9]*) return 0 ;; esac
  [ "$ts" -gt "$HEALTH_SEEN" ] || return 0
  ff=$(cat "$HEALTH_FF_FILE" 2>/dev/null)
  case "$ff" in on) ;; *) ff=off ;; esac
  HEALTH_SEEN=$ts
  echo "$ts" > "$HEALTH_SEEN_FILE"
  if [ "$ff" = "on" ]; then
    HEALTH_FAILS=0
    HEALTH_RULES_REPAIRED=0
    RECOVERY_VERIFY_AT=0
    if [ "$HEALTH_VERIFIED" != "1" ]; then
      FORWARD_AT=0
    fi
    HEALTH_VERIFIED=1
    HEALTH_GRACE_UNTIL=0
    STRICT_HEALTH_GATE=0
    FF_CACHE=on
    echo on > "$STATE/ff"
    FORWARD_AT=0
    if [ "$(cat "$ENABLED" 2>/dev/null || echo 1)" != "0" ]; then
      start_hotspot
    fi
    mark_event health
    return 0
  fi

  HEALTH_FAILS=$((HEALTH_FAILS + 1))
  if [ "$HEALTH_FAILS" -lt "$HEALTH_UI_FAIL_LIMIT" ]; then
    ff=$(cat "$STATE/ff" 2>/dev/null)
    [ "$ff" = "on" ] || ff="off"
  else
    ff=off
  fi
  FF_CACHE=$ff
  echo "$ff" > "$STATE/ff"
  if [ "$HEALTH_FAILS" -ge "$HEALTH_UI_FAIL_LIMIT" ]; then
    FORWARD_AT=0
    mark_event health
  fi
  if [ "$HEALTH_FAILS" -ge "$HEALTH_FAIL_LIMIT" ]; then
    HEALTH_VERIFIED=0
    HEALTH_GRACE_UNTIL=0
    request_account_refresh
  fi
  if [ "$HEALTH_FAILS" -eq "$HEALTH_UI_FAIL_LIMIT" ] &&
     [ "$HEALTH_RULES_REPAIRED" -eq 0 ] &&
     [ "$TUN_CACHE" = "on" ]; then
    HEALTH_RULES_REPAIRED=1
    ensure_forward_rules
    logw "freeflow probe degraded, forwarding rules refreshed"
  fi
}

request_account_refresh() {
  local now last
  now=$(date +%s)
  last=$(cat "$ACCOUNT_REFRESH_REQ" 2>/dev/null || echo 0)
  [ $((now - last)) -ge 1800 ] || return 0
  echo "$now" > "$ACCOUNT_REFRESH_REQ" 2>/dev/null
  logw "WARP account refresh requested after repeated tunnel failures"
}

json_escape() {
  printf '%s' "$1" | sed 's/\\/\\\\/g; s/"/\\"/g' | tr '\n\r\t' ' '
}

collect_status() {
  read_flow
  uplink6=0
  uplink_ipv6_ready && uplink6=1
  # 当前速率（字节/秒）：上一轮原始计数差 / 时间差，避免每轮清零导致的抖动。
  now=$(date +%s)
  prev=$(cat "$STATE/rcnt" 2>/dev/null)
  pu4=0; pd4=0; pu6=0; pd6=0; pts=0
  if [ -n "$prev" ]; then
    set -- $prev
    pu4=${1:-0}; pd4=${2:-0}; pu6=${3:-0}; pd6=${4:-0}; pts=${5:-0}
  fi
  dt=$(( now - ${pts:-0} )); [ "$dt" -le 0 ] && dt=1
  ru4=$(( (u4 - pu4) / dt )); [ "$ru4" -lt 0 ] && ru4=0
  rd4=$(( (d4 - pd4) / dt )); [ "$rd4" -lt 0 ] && rd4=0
  ru6=$(( (u6 - pu6) / dt )); [ "$ru6" -lt 0 ] && ru6=0
  rd6=$(( (d6 - pd6) / dt )); [ "$rd6" -lt 0 ] && rd6=0
  echo "$u4 $d4 $u6 $d6 $now" > "$STATE/rcnt"
  ff="$FF_CACHE"
  if [ "$TUN_CACHE" = "on" ]; then
    consume_health_result
    hnow=$(date +%s)
    if [ $((hnow - HEALTH_AT)) -ge "$HEALTH_INTERVAL" ]; then
      HEALTH_AT=$hnow
      start_health_worker
    fi
    ff="$FF_CACHE"
  else
    HEALTH_FAILS=0
    HEALTH_RULES_REPAIRED=0
    HEALTH_VERIFIED=0
  fi
  # 开机累计：内核计数链只在开机后建立，不随隧道启停清零。
  cu4=$u4; cd4=$d4; cu6=$u6; cd6=$d6
  S_SSID=$(json_escape "${SSID_CACHE:-unknown}")
  S_V4=$(json_escape "${V4_CACHE:-}")
  S_V6=$(json_escape "${V6_CACHE:-}")
  S_HSIF=$(json_escape "${HSIF_CACHE:-wlan1}")
  H_TS=$(cat "$HEALTH_TS_FILE" 2>/dev/null)
  case "$H_TS" in ''|*[!0-9]*) H_TS=0 ;; esac
  H_CAMPUS=$(cat "$HEALTH_CAMPUS_FILE" 2>/dev/null)
  case "$H_CAMPUS" in 0|1) ;; *) H_CAMPUS=0 ;; esac
  H_GEN=$(cat "$HEALTH_GENERATION_FILE" 2>/dev/null)
  case "$H_GEN" in ''|*[!0-9]*) H_GEN=0 ;; esac
  H_KEY=$(json_escape "$(cat "$HEALTH_NETWORK_FILE" 2>/dev/null)")
  H_LATENCY=$(cat "$HEALTH_LATENCY_FILE" 2>/dev/null)
  case "$H_LATENCY" in ''|*[!0-9]*) H_LATENCY=0 ;; esac
  S_PORTAL=$(cat "$HEALTH_PORTAL_FILE" 2>/dev/null)
  case "$S_PORTAL" in valid|invalid|unknown) ;; *) S_PORTAL=unknown ;; esac
  S_PORTAL=$(json_escape "$S_PORTAL")
  S_EXIT=$(cat "$HEALTH_EXIT_FILE" 2>/dev/null)
  [ -n "$S_EXIT" ] || S_EXIT=$(head -n 1 "$STATE/warp_exit" 2>/dev/null)
  [ -n "$S_EXIT" ] || S_EXIT="$WARP_EXIT"
  S_EXIT=$(json_escape "${S_EXIT:----}")
  S_BOOT=$(json_escape "${LAST_BOOT_FMT:-}")
  S_NETKEY=$(json_escape "$(health_network_key)")
  if [ -f "$ACCOUNT_REFRESH_REQ" ]; then
    S_ACCOUNT_REFRESH=true
  else
    S_ACCOUNT_REFRESH=false
  fi
  cat > "$STATUS.tmp" <<EOF
{"ssid":"$S_SSID","ipv4":"$S_V4","ipv6":"$S_V6","networkKey":"$S_NETKEY","tunnelGeneration":$TUN_GENERATION,"uplinkV6":$uplink6,"hotspot":"$HS_CACHE","hotspotIf":"$S_HSIF","hotspotClients":$NCL_CACHE,"tunnel":"$TUN_CACHE","freeflow":"$ff","warpExit":"$S_EXIT","accountRefresh":$S_ACCOUNT_REFRESH,"flow":{"v4_up":$cu4,"v4_dn":$cd4,"v6_up":$cu6,"v6_dn":$cd6},"rate":{"v4_up":$ru4,"v4_dn":$rd4,"v6_up":$ru6,"v6_dn":$rd6},"health":{"ts":$H_TS,"generation":$H_GEN,"networkKey":"$H_KEY","campusV6":$H_CAMPUS,"portal":"$S_PORTAL","warp":"$ff","exit":"$S_EXIT","latency":$H_LATENCY},"lastBoot":"$S_BOOT","lastCheck":"$(date '+%F %T')","mode":"global"}
EOF
  chmod 666 "$STATUS.tmp" 2>/dev/null
  mv -f "$STATUS.tmp" "$STATUS" 2>/dev/null
}

maybe_recover_tunnel() {
  [ "$TUN_CACHE" = "on" ] || return 0
  [ "$HEALTH_FAILS" -ge "$HEALTH_FAIL_LIMIT" ] || return 0
  now=$(date +%s)
  [ "$now" -ge "$NEXT_RECOVER_AT" ] || return 0
  if ! uplink_ipv6_usable; then
    NEXT_RECOVER_AT=$((now + 15))
    logw "uplink IPv6 check pending or failed; keeping forwarding fail-closed"
    return
  fi
  if [ "$RECOVERY_VERIFY_AT" -gt 0 ] && [ "$now" -ge "$RECOVERY_VERIFY_AT" ]; then
    RECOVERY_VERIFY_AT=0
    logw "freeflow unhealthy x$HEALTH_FAILS, restarting tunnel"
    NEXT_RECOVER_AT=$((now + 120))
    HEALTH_FAILS=0
    HEALTH_RULES_REPAIRED=0
    echo 1 > "$ENABLED"
    invalidate_health_cache
    tun_teardown
    if start_and_setup; then
      START_FAILS=0
      NEXT_START_AT=0
      reset_onset
      refresh_detail
      sync_route_fingerprint
      start_health_worker
      log "freeflow recovery ok"
    else
      START_FAILS=$((START_FAILS + 1))
      case "$START_FAILS" in
        1) delay=2 ;;
        2) delay=4 ;;
        3) delay=8 ;;
        4) delay=16 ;;
        *) delay=60 ;;
      esac
      NEXT_START_AT=$((now + delay))
      logw "freeflow recovery failed, retry in ${delay}s"
      [ "$START_FAILS" -ge 3 ] && request_account_refresh
    fi
    return
  fi
  ensure_forward_rules
  start_health_worker
  RECOVERY_VERIFY_AT=$((now + 12))
  NEXT_RECOVER_AT=$RECOVERY_VERIFY_AT
  logw "freeflow unhealthy x$HEALTH_FAILS, queued async verification before restart"
  return
}

reset_onset() {
  ensure_counters
  read_flow
  echo "$u4 $d4 $u6 $d6" > "$FLOWBASE"
  echo "$(date +%s)" > "$TUNSTART_TS"
}

process_ctl() {
  local claim cmd
  [ -s "$CTL" ] || return 0
  claim="$CTL.processing"
  mv -f "$CTL" "$claim" 2>/dev/null || return 0
  cmd=$(cat "$claim" | tr -d '\r\n ')
  case "$cmd" in
    start)
      echo 1 > "$ENABLED"
      invalidate_health_cache
      if start_and_setup && reset_onset && refresh_detail; then
        sync_route_fingerprint
        rm -f "$ACCOUNT_REFRESH_REQ"
        start_health_worker
        log "ctl start ok"
      fi
      ;;
    stop)
      echo 0 > "$ENABLED"
      HEALTH_VERIFIED=0
      HEALTH_GRACE_UNTIL=0
      TUN_CACHE=off
      FF_CACHE=off
      RECOVERY_VERIFY_AT=0
      # Publish the requested state before route/firewall cleanup so the UI
      # unlocks on the first tap instead of waiting for the next full loop.
      collect_status
      enter_normal_v4
      collect_status
      log "ctl stop"
      ;;
    one_tap)
      echo 1 > "$ENABLED"
      invalidate_health_cache
      if start_and_setup && reset_onset && refresh_detail; then
        sync_route_fingerprint
        HEALTH_VERIFIED=0
        FF_CACHE=off
        echo off > "$STATE/ff"
        rm -f "$ACCOUNT_REFRESH_REQ"
        start_health_worker
        log "ctl one_tap started, awaiting async WARP health"
      fi
      ;;
    refresh)
      invalidate_health_cache
      refresh_detail
      if tunnel_ready; then
        start_health_worker
      fi
      collect_status
      log "ctl refresh"
      ;;
    restart)
      echo 1 > "$ENABLED"
      cleanup_freeflow_runtime
      STRICT_HEALTH_GATE=1
      apply_fail_closed
      if start_and_setup && reset_onset && refresh_detail; then
        sync_route_fingerprint
        rm -f "$ACCOUNT_REFRESH_REQ"
        start_health_worker
        log "ctl restart"
      fi
      ;;
  esac
  rm -f "$claim"
}

if [ "${1:-}" = "--cleanup" ]; then
  cleanup_runtime
  exit 0
fi

# 单实例锁：避免模块更新或手工执行 service.sh 时出现两个大脑互相清路由。
if ! mkdir "$BRAIN_LOCKDIR" 2>/dev/null; then
  old=$(cat "$BRAIN_LOCKDIR/pid" 2>/dev/null)
  if [ -n "$old" ] && kill -0 "$old" 2>/dev/null; then
    oldcmd=$(tr '\0' ' ' < "/proc/$old/cmdline" 2>/dev/null)
    case "$oldcmd" in
      *v6brain.sh*) exit 0 ;;
    esac
  fi
  rm -f "$BRAIN_LOCKDIR/pid" 2>/dev/null
  rmdir "$BRAIN_LOCKDIR" 2>/dev/null || exit 0
  mkdir "$BRAIN_LOCKDIR" 2>/dev/null || exit 0
fi
echo $$ > "$BRAIN_LOCKDIR/pid"
trap 'command -v stop_event_listeners >/dev/null 2>&1 && stop_event_listeners; rm -f "$BRAIN_LOCKDIR/pid" 2>/dev/null; rmdir "$BRAIN_LOCKDIR" 2>/dev/null' 0
trap 'command -v cleanup_runtime >/dev/null 2>&1 && cleanup_runtime; command -v stop_event_listeners >/dev/null 2>&1 && stop_event_listeners; rm -f "$BRAIN_LOCKDIR/pid" 2>/dev/null; rmdir "$BRAIN_LOCKDIR" 2>/dev/null; exit 0' 1 2 15
enforce_singleton

# ---- 主循环 ----
ROTATE_AT=$(( $(date +%s) + 3600 ))
record_boot
CURRENT_MODULE_VERSION=$(sed -n 's/^versionCode=//p' "$MODDIR/module.prop" 2>/dev/null | head -n 1)
case "$CURRENT_MODULE_VERSION" in ''|*[!0-9]*) CURRENT_MODULE_VERSION=0 ;; esac
STORED_MODULE_VERSION=$(cat "$MODULE_VERSION_FILE" 2>/dev/null)
case "$STORED_MODULE_VERSION" in ''|*[!0-9]*) STORED_MODULE_VERSION=0 ;; esac
if [ "$CURRENT_MODULE_VERSION" != "$STORED_MODULE_VERSION" ]; then
  if tunnel_proc; then
    log "module version changed, tearing down existing tunnel"
    tun_teardown
  fi
  echo "$CURRENT_MODULE_VERSION" > "$MODULE_VERSION_FILE" 2>/dev/null
fi
COUNTER_AT=0
DETAIL_AT=0
IPV6_AT=0
STATUS_AT=0
start_event_listeners

while :; do
  # App/file events are handled once per loop. The event files are idempotent,
  # so a burst of netlink messages collapses into one expensive refresh.
  process_ctl
  E_NET=0; E_IP6=0; E_TUN=0; E_HS=0; E_CFG=0; E_HEALTH=0; HS_CHANGED=0
  claim_event net && E_NET=1
  claim_event ipv6 && E_IP6=1
  claim_event tunnel && E_TUN=1
  claim_event hotspot && E_HS=1
  claim_event config && E_CFG=1
  claim_event health && E_HEALTH=1
  now=$(date +%s)
  DESIRED=$(cat "$ENABLED" 2>/dev/null || echo 1)
  if [ "$DESIRED" = "0" ] && [ "$NORMAL_CLEAN_DONE" != "1" ]; then
    enter_normal_v4
    DESIRED=0
  elif [ "$DESIRED" != "0" ]; then
    NORMAL_CLEAN_DONE=0
  fi
  # Vendor netlink streams can repeat the same change many times per second.
  # Debounce each event class independently so one transition stays one scan.
  if [ "$E_HS" = "1" ]; then
    HS_RECHECK_AT=$now
    HS_RECHECK_UNTIL=$((now + HOTSPOT_RECHECK_WINDOW_SECONDS))
  fi
  if [ "$E_NET" = "1" ] && [ $((now - NET_EVENT_AT)) -lt "$EVENT_COALESCE_SECONDS" ]; then E_NET=0; fi
  if [ "$E_HS" = "1" ] && [ $((now - HOTSPOT_EVENT_AT)) -lt "$EVENT_COALESCE_SECONDS" ]; then E_HS=0; fi
  if [ "$E_TUN" = "1" ] && [ $((now - TUNNEL_EVENT_AT)) -lt "$EVENT_COALESCE_SECONDS" ]; then E_TUN=0; fi
  if [ "$E_CFG" = "1" ] && [ $((now - CONFIG_EVENT_AT)) -lt "$EVENT_COALESCE_SECONDS" ]; then E_CFG=0; fi
  if [ "$E_HEALTH" = "1" ] && [ $((now - HEALTH_EVENT_AT)) -lt "$EVENT_COALESCE_SECONDS" ]; then E_HEALTH=0; fi
  if [ "$E_NET" = "1" ]; then NET_EVENT_AT=$now; fi
  if [ "$E_HS" = "1" ]; then HOTSPOT_EVENT_AT=$now; fi
  if [ "$E_TUN" = "1" ]; then TUNNEL_EVENT_AT=$now; fi
  if [ "$E_CFG" = "1" ]; then CONFIG_EVENT_AT=$now; fi
  if [ "$E_HEALTH" = "1" ]; then HEALTH_EVENT_AT=$now; fi

  if [ "$now" -ge "$ROTATE_AT" ]; then
    rotate_logs; ROTATE_AT=$(( now + 3600 ))
  fi
  if [ "$now" -ge "$TUNLOG_CAP_AT" ]; then
    cap_tunlog
    cap_debug_log
    TUNLOG_CAP_AT=$(( now + 300 ))
  fi

  HS_STATUS_POLL=0
  if [ "$E_HS" = "1" ] ||
     { [ "$HS_RECHECK_UNTIL" -gt 0 ] && [ "$now" -ge "$HS_RECHECK_AT" ]; }; then
    old_hs_quick="$HS_CACHE|$HSIF_CACHE"
    refresh_hotspot_state
    HS_STATUS_POLL=1
    if [ "$HS_CACHE|$HSIF_CACHE" != "$old_hs_quick" ]; then
      HS_CHANGED=1
      HS_RECHECK_AT=0
      HS_RECHECK_UNTIL=0
    elif [ "$now" -ge "$HS_RECHECK_UNTIL" ]; then
      HS_RECHECK_AT=0
      HS_RECHECK_UNTIL=0
    else
      HS_RECHECK_AT=$((now + HOTSPOT_RECHECK_INTERVAL_SECONDS))
    fi
  fi

  # Publish the lightweight status first. Expensive repairs below may wait on
  # system locks, but they must not delay the 2-second UI snapshot.
  if [ "$E_NET" = "1" ] || [ "$E_IP6" = "1" ] || [ "$E_TUN" = "1" ] ||
     [ "$E_HS" = "1" ] || [ "$E_CFG" = "1" ] || [ "$E_HEALTH" = "1" ] ||
     [ "$HS_STATUS_POLL" = "1" ] || [ $((now - STATUS_AT)) -ge 2 ]; then
    collect_status
    STATUS_AT=$now
  fi

  # Expensive snapshots are event-driven. The intervals below are only
  # fallback repairs for vendor routers that do not emit every event.
  old_hs_state="$HS_CACHE|$HSIF_CACHE"
  if [ "$E_NET" = "1" ] || [ "$E_HS" = "1" ] || [ "$E_TUN" = "1" ] ||
     [ $((now - DETAIL_AT)) -ge "$DETAIL_INTERVAL" ] ||
     { { [ "$SSID_CACHE" = "unknown" ] || [ -z "$SSID_CACHE" ]; } &&
       [ $((now - DETAIL_AT)) -ge 5 ]; }; then
    refresh_detail
    DETAIL_AT=$now
  fi
  if [ "$HS_CACHE|$HSIF_CACHE" != "$old_hs_state" ]; then
    HS_CHANGED=1
  fi

  if [ $((now - COUNTER_AT)) -ge "$COUNTER_INTERVAL" ]; then
    ensure_counters
    COUNTER_AT=$now
  fi

  if [ "$DESIRED" != "0" ]; then
    if [ "$E_NET" = "1" ] || [ "$E_IP6" = "1" ] ||
       [ $((now - IPV6_AT)) -ge "$IPV6_INTERVAL" ]; then
      ensure_ipv6
      IPV6_AT=$now
    fi
  fi

  if [ "$DESIRED" != "0" ]; then
    if [ "$HS_CHANGED" = "1" ] || [ "$E_TUN" = "1" ] || [ "$E_HEALTH" = "1" ] ||
       [ $((now - FORWARD_AT)) -ge "$FORWARD_INTERVAL" ]; then
      ensure_forward_rules
      FORWARD_AT=$now
    fi
  elif [ "$FAILCLOSED_ACTIVE" = "1" ]; then
    clear_fail_closed
  fi

  # 若有配置且没在跑，自动拉起（守护 + 开机自启）
  if [ -f "$CONFIG" ] && [ "$DESIRED" != "0" ] && ! tunnel_ready; then
    now=$(date +%s)
    if [ "$now" -ge "$NEXT_START_AT" ]; then
      if ! uplink_ipv6_usable; then
        if [ $((now - IPV6_UPLINK_WARN_AT)) -ge 30 ]; then
          logw "uplink IPv6 has no working HTTP path, waiting"
          IPV6_UPLINK_WARN_AT=$now
        fi
        NEXT_START_AT=$((now + 5))
      else
        log "tunnel not ready, auto-start"
        tunnel_proc && tun_teardown
        invalidate_health_cache
        if start_and_setup; then
          START_FAILS=0
          NEXT_START_AT=0
          reset_onset && refresh_detail
          sync_route_fingerprint
          start_health_worker
        else
          START_FAILS=$((START_FAILS + 1))
          case "$START_FAILS" in
            1) delay=2 ;;
            2) delay=4 ;;
            3) delay=8 ;;
            4) delay=16 ;;
            *) delay=60 ;;
          esac
          NEXT_START_AT=$((now + delay))
          logw "tunnel start failed x$START_FAILS, retry in ${delay}s"
          [ "$START_FAILS" -ge 3 ] && request_account_refresh
        fi
      fi
    fi
  fi

  # A config rewrite means the MASQUE endpoint or route rules changed.
  if [ "$E_CFG" = "1" ] && [ "$DESIRED" != "0" ]; then
    CURCFG=$(config_hash 2>/dev/null)
    OLDCFG=$(cat "$CONFIG_HASH_FILE" 2>/dev/null)
    if [ -n "$CURCFG" ] && [ "$CURCFG" != "$OLDCFG" ]; then
      echo "$CURCFG" > "$CONFIG_HASH_FILE" 2>/dev/null
      invalidate_health_cache
      NEXT_START_AT=0
      if tunnel_ready; then
        tun_teardown
      fi
    fi
  fi
  if [ "$E_NET" = "1" ] || [ "$E_IP6" = "1" ] || [ "$E_HS" = "1" ] ||
     [ "$E_TUN" = "1" ] || [ $((now - ROUTE_FP_AT)) -ge "$ROUTE_FP_INTERVAL" ]; then
    CURFP=$(network_route_fingerprint 2>/dev/null)
    OLDFP=$(cat "$ROUTE_FP_FILE" 2>/dev/null)
    REBUILD=0
    if [ -n "$CURFP" ] && [ "$CURFP" != "$OLDFP" ]; then
      REBUILD=1
    fi
    if [ "$DESIRED" != "0" ] && tunnel_ready && [ "$REBUILD" -eq 1 ]; then
      logw "network route fingerprint changed, rebuilding routes"
      tun_teardown
      invalidate_health_cache
      if start_and_setup && reset_onset && refresh_detail; then
        sync_route_fingerprint
        start_health_worker
      fi
    fi
    printf '%s\n' "$CURFP" > "$ROUTE_FP_FILE" 2>/dev/null
    ROUTE_FP_AT=$now
  fi

  if [ "$DESIRED" != "0" ] && forward_policy_allowed; then
    start_hotspot
  fi
  maybe_recover_tunnel
  sleep 0.5
done
