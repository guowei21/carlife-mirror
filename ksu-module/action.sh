#!/system/bin/sh
MODDIR="${0%/*}"
. "$MODDIR/common.sh"

pkg="$(find_pkg || true)"
if [ -z "$pkg" ]; then
  echo "! com.carlife.mirror is not installed."
  exit 1
fi

echo "- Package: $pkg"
apply_no_sleep
apply_keepalive_pkg "$pkg"
enable_knob_service "$pkg"

pid="$(first_pid "$pkg")"
if [ -n "$pid" ]; then
  echo "- Process: pid=$pid"
else
  echo "- Process: not running, starting"
  am start-foreground-service -n "$pkg/com.carlife.mirror.BridgeService" >/dev/null 2>&1 || true
fi

echo "- No-sleep, keepalive and wheel focus ring applied."
echo "- Log: $LOG_FILE"
exit 0
