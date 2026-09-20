#!/system/bin/sh
# Independent watchdog for v6brain.sh. The main brain can remain alive while
# blocked in a vendor command or shell pipe, so process existence alone is not
# enough to prove it is healthy.

MODDIR=${0%/*}
STATE="$MODDIR/state"
STATUS=/storage/emulated/0/Android/data/com.ustb.v6free/files/status.json
WATCH_LOCK="$STATE/watchdog.lock"
BRAIN_LOCK="$STATE/brain.lock"
WATCH_PID="$WATCH_LOCK/pid"
WATCH_LOG="$MODDIR/log/watchdog.log"
RESTART_MARKER="$STATE/watchdog.restart"

CHECK_INTERVAL=10
# The main loop performs a few synchronous Android system queries. A
# 30-second cutoff caused healthy but slow loops to be restarted repeatedly.
# The restart briefly tears down the old controller runtime; the replacement
# brain restores the persisted enabled state and reconnects the tunnel.
STALE_SECONDS=90
START_GRACE_SECONDS=60
RESTART_COOLDOWN_SECONDS=30

mkdir -p "$STATE" "$MODDIR/log" 2>/dev/null

if ! mkdir "$WATCH_LOCK" 2>/dev/null; then
  old=$(cat "$WATCH_PID" 2>/dev/null)
  case "$old" in
    ''|*[!0-9]*) ;;
    *) kill -0 "$old" 2>/dev/null && exit 0 ;;
  esac
  rm -rf "$WATCH_LOCK" 2>/dev/null
  mkdir "$WATCH_LOCK" 2>/dev/null || exit 0
fi
echo $$ > "$WATCH_PID" 2>/dev/null
trap 'rm -f "$WATCH_PID" "$RESTART_MARKER" 2>/dev/null; rmdir "$WATCH_LOCK" 2>/dev/null' 0 1 2 15

logw() {
  echo "$(date +%s)|W|$*" >> "$WATCH_LOG"
  if [ "$(wc -c < "$WATCH_LOG" 2>/dev/null)" -gt 1048576 ]; then
    tail -n 500 "$WATCH_LOG" > "$WATCH_LOG.tmp" 2>/dev/null &&
      cat "$WATCH_LOG.tmp" > "$WATCH_LOG" 2>/dev/null &&
      rm -f "$WATCH_LOG.tmp"
  fi
}

brain_pid() {
  local pid
  pid=$(cat "$BRAIN_LOCK/pid" 2>/dev/null)
  case "$pid" in
    ''|*[!0-9]*) return 1 ;;
  esac
  kill -0 "$pid" 2>/dev/null || return 1
  echo "$pid"
}

start_brain() {
  rm -rf "$BRAIN_LOCK" 2>/dev/null
  local p cmd
  echo $$ > "$RESTART_MARKER" 2>/dev/null
  for p in $(pgrep -f "$MODDIR/v6brain.sh" 2>/dev/null); do
    [ "$p" = "$$" ] && continue
    case "$p" in
      ''|*[!0-9]*) continue ;;
    esac
    cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2>/dev/null)
    case "$cmd" in
      "sh $MODDIR/v6brain.sh"*)
        logw "removing stale brain pid $p before start"
        kill_tree "$p"
        ;;
    esac
  done
  rm -f "$RESTART_MARKER" 2>/dev/null
  sh "$MODDIR/v6brain.sh" >/dev/null 2>&1 &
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

kill_tree() {
  local pid=$1 i
  [ -n "$pid" ] || return 0
  [ "$pid" != "$$" ] || return 0
  kill -TERM "$pid" 2>/dev/null || true
  i=0
  while [ "$i" -lt 30 ] && kill -0 "$pid" 2>/dev/null; do
    sleep 0.1
    i=$((i + 1))
  done
  if kill -0 "$pid" 2>/dev/null; then
    force_process_tree "$pid"
  fi
}

restart_brain() {
  local pid
  pid=$(brain_pid 2>/dev/null)
  if [ -n "$pid" ]; then
    # Let the brain run its cleanup trap without allowing that trap to kill
    # the watchdog that owns this restart.
    echo $$ > "$RESTART_MARKER" 2>/dev/null
    kill_tree "$pid"
    rm -f "$RESTART_MARKER" 2>/dev/null
  fi
  rm -rf "$BRAIN_LOCK" 2>/dev/null
  sleep 1
  start_brain
}

# Do not judge stale status before the freshly started brain gets a chance to
# publish its first snapshot.
sleep "$START_GRACE_SECONDS"

last_restart_at=0
while :; do
  now=$(date +%s)
  mtime=$(stat -c %Y "$STATUS" 2>/dev/null)
  case "$mtime" in ''|*[!0-9]*) mtime=0 ;; esac

  reason=""
  if ! brain_pid >/dev/null 2>&1; then
    reason="brain process missing"
  elif [ "$mtime" -le 0 ]; then
    reason="status file missing"
  elif [ $((now - mtime)) -gt "$STALE_SECONDS" ]; then
    reason="brain status stale for $((now - mtime))s"
  fi

  if [ -n "$reason" ] && [ $((now - last_restart_at)) -ge "$RESTART_COOLDOWN_SECONDS" ]; then
    logw "$reason, restarting"
    last_restart_at=$now
    if [ "$mtime" -le 0 ]; then
      start_brain
    else
      restart_brain
    fi
  fi

  sleep "$CHECK_INTERVAL"
done
