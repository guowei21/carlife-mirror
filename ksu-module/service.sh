#!/system/bin/sh
MODDIR="${0%/*}"
. "$MODDIR/common.sh"

watchdog_loop() {
  escape_cgroup
  log_msg "watchdog started"

  # Wait for a real boot, bounded so a broken boot never leaves an immortal shell.
  i=0
  while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
    [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] && exit 0
    [ "$i" -ge 300 ] && { log_msg "boot not completed after ~10 min, giving up"; exit 0; }
    i=$((i + 1))
    sleep 2
  done

  # Wait for credential-encrypted storage (BFU -> AFU) AND for PackageManager to have scanned the
  # embedded privileged app into /system/priv-app. Both can lag behind boot_completed; both waits are
  # bounded so a broken boot never leaves an immortal shell.
  j=0
  while [ "$j" -lt 200 ]; do
    [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] && exit 0
    pkg="$(find_pkg || true)"
    ce_ok="$(getprop sys.user.0.ce_available 2>/dev/null)"
    if [ -n "$pkg" ] && { [ "$ce_ok" = "true" ] || [ -d "/data/user/0/$pkg/shared_prefs" ] || [ -d "/data/data/$pkg/shared_prefs" ]; }; then
      break
    fi
    j=$((j + 1))
    sleep 3
  done
  if [ "$j" -ge 200 ]; then
    log_msg "user storage or package scan not ready after ~10 min, giving up (pkg=$(find_pkg || true))"
    exit 0
  fi

  pkg="$(find_pkg || true)"
  if [ -z "$pkg" ]; then
    log_msg "app not installed, watchdog idle"
    return 0
  fi

  log_msg "relay package: $pkg"
  apply_no_sleep
  apply_keepalive_pkg "$pkg"
  enable_knob_service "$pkg"

  ticks=0
  while true; do
    if [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ]; then
      log_msg "module disabled/removed, exiting"
      exit 0
    fi

    pkg="$(find_pkg || true)"
    if [ -z "$pkg" ]; then
      sleep 30
      continue
    fi

    # Re-apply cheap, idempotent guarantees every few minutes: some ROMs reset appops on
    # package replacement, and re-enabling the accessibility service is silent.
    ticks=$((ticks + 1))
    if [ $((ticks % 10)) -eq 0 ]; then
      apply_no_sleep
      apply_keepalive_pkg "$pkg"
      enable_knob_service "$pkg"
      rotate_logs
    fi

    pid="$(first_pid "$pkg")"
    if [ -z "$pid" ]; then
      log_msg "app not running, starting service"
      am start-foreground-service -n "$pkg/com.carlife.mirror.BridgeService" >/dev/null 2>&1 || true
    fi

    sleep 30
  done
}

(watchdog_loop </dev/null >/dev/null 2>&1 &)
