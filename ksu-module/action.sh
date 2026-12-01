#!/system/bin/sh
MODDIR="${0%/*}"
. "$MODDIR/common.sh"

escape_cgroup

PKG="$(find_pkg || true)"
if [ -z "$PKG" ]; then
  echo "! CarLife Mirror (com.carlife.mirror) is not installed."
  exit 1
fi

echo "- Package: $PKG"
apply_keepalive_pkg "$PKG"
apply_stay_awake "$PKG"
enable_accessibility "$PKG"
st="$(query_status "$PKG" || true)"

if status_is_ready "$st"; then
  echo "- Status: READY"
  echo "- $st"
  exit 0
fi

echo "- Not ready, activating..."
if activate_once "$PKG"; then
  echo "- Activation OK"
  echo "- $(query_status "$PKG" || true)"
  exit 0
fi
echo "! Activation failed. Last lines:"
tail -n 10 "$LAUNCHER_LOG" 2>/dev/null || true
exit 1