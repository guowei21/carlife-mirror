#!/system/bin/sh
MODDIR="${0%/*}"
. "$MODDIR/common.sh"

watchdog_loop() {
  escape_cgroup
  log_msg "watchdog started"

  while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
    [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] && exit 0
    sleep 2
  done

  # BFU -> AFU：有界等待，全新安装还没打开过应用时 shared_prefs 不存在
  ce_wait=0
  while [ "$ce_wait" -lt 200 ]; do
    [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] && exit 0
    PKG="$(find_pkg || true)"
    CE_OK="$(getprop sys.user.0.ce_available 2>/dev/null)"
    if [ -n "$PKG" ] && { [ "$CE_OK" = "true" ] || [ -d "/data/user/0/$PKG/shared_prefs" ] || [ -d "/data/data/$PKG/shared_prefs" ]; }; then
      break
    fi
    sleep 3
    ce_wait=$((ce_wait + 1))
  done
  if [ "$ce_wait" -ge 200 ]; then
    log_msg "boot wait: user storage not unlocked after ~10 min, giving up"
    exit 0
  fi

  sleep 3
  apply_keepalive_pkg "$PKG"
  apply_stay_awake "$PKG"

  backoff=10
  ticks=0
  last_pid=""

  while true; do
    [ -f "$MODDIR/disable" ] || [ -f "$MODDIR/remove" ] && { log_msg "module disabled, exiting"; exit 0; }

    PKG="$(find_pkg || true)"
    if [ -z "$PKG" ]; then sleep 15; continue; fi

    cur_pid="$(first_pid "$PKG")"
    need_check=0
    if [ -z "$cur_pid" ] || [ "$cur_pid" != "$last_pid" ] || [ $((ticks % 4)) -eq 0 ]; then need_check=1; fi
    if [ "$need_check" -eq 1 ]; then
      sleep 2
      st="$(query_status "$PKG" || true)"
      if status_is_ready "$st"; then
        last_pid="$(first_pid "$PKG")"
        apply_keepalive_pkg "$PKG"
        apply_stay_awake "$PKG"
        enable_accessibility "$PKG"
        backoff=10
      else
        if activate_once "$PKG"; then
          last_pid="$(first_pid "$PKG")"
          backoff=10
        else
          log_msg "retry in ${backoff}s"
          sleep "$backoff"
          backoff=$((backoff * 2))
          [ "$backoff" -gt 120 ] && backoff=120
          continue
        fi
      fi
    fi

    ticks=$((ticks + 1))
    if [ $((ticks % 4)) -eq 0 ]; then
      pid_now="$(first_pid "$PKG")"
      if [ -n "$pid_now" ]; then
        echo -800 >"/proc/$pid_now/oom_score_adj" 2>/dev/null || true
        for f in /sys/fs/cgroup/uid_*/pid_"$pid_now"/cgroup.freeze /dev/freezer/*/cgroup.freeze; do
          [ -w "$f" ] && echo 0 >"$f" 2>/dev/null || true
        done
      fi
    fi
    if [ $((ticks % 20)) -eq 0 ]; then
      apply_stay_awake "$PKG"
      rotate_logs
    fi
    sleep 15
  done
}

(watchdog_loop </dev/null >/dev/null 2>&1 &)