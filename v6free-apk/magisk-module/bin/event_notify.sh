#!/system/bin/sh
# Small event bridge for v6brain.sh. It only creates event files; v6brain
# remains responsible for all firewall, route, and tunnel decisions.
MODDIR=${0%/*}/..
STATE="$MODDIR/state"
EVENT_DIR="$STATE/events"
mkdir -p "$EVENT_DIR" 2>/dev/null

touch_event() {
  case "$1" in
    config|ctl|net|hotspot|tunnel|health|ipv6)
      : > "$EVENT_DIR/$1" 2>/dev/null
      ;;
  esac
}

case "$1" in
  watch-net)
    while :; do
      ip monitor link address route neigh rule 2>/dev/null |
        while IFS= read -r line; do
          touch_event net
          case "$line" in
            *wlan1*|*softap*|*ap_br_*|*ap0*) touch_event hotspot ;;
          esac
        done
      sleep 1
    done
    ;;
  watch-ip6)
    while :; do
      ip -6 monitor link address route rule 2>/dev/null |
        while IFS= read -r line; do
          touch_event ipv6
        done
      sleep 1
    done
    ;;
  watch-ra)
    IF=${2:-wlan0}
    while :; do
      command -v tcpdump >/dev/null 2>&1 || exit 0
      # Keep tcpdump alive across Wi-Fi reconnects; the outer loop restarts it.
      tcpdump -i "$IF" -l -n -vvv -s 0 \
        "icmp6 and ip6[40] == 134" 2>/dev/null |
        while IFS= read -r line; do
          prefix=$(printf '%s\n' "$line" |
            sed -n 's/.*prefix info option.*: \([0-9A-Fa-f:]*\)\/64,.*/\1/p' |
            head -n 1)
          case "$prefix" in
            *:*) printf '%s\n' "$prefix" > "$STATE/ra.prefix.tmp"
                 mv -f "$STATE/ra.prefix.tmp" "$STATE/ra.prefix" 2>/dev/null
                 touch_event ipv6 ;;
          esac
        done
      sleep 2
    done
    ;;
  *)
    # inotifyd passes: EVENTS FILE [DIRFILE]
    case "$2$3" in
      *ctl*) touch_event ctl ;;
      *config.json*) touch_event config ;;
    esac
    ;;
esac
