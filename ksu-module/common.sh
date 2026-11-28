#!/system/bin/sh
# Shared helpers for the CarLife Mirror Relay module.
# Kept deliberately small: every function here is idempotent and safe to run on every boot.

PKG_PRIMARY="com.carlife.mirror"
LOG_DIR="/data/adb/carlife-mirror"
LOG_FILE="$LOG_DIR/module.log"

ensure_log_dir() {
  mkdir -p "$LOG_DIR" 2>/dev/null || true
}

log_msg() {
  ensure_log_dir
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot)" "$1" >>"$LOG_FILE" 2>/dev/null || true
}

rotate_logs() {
  ensure_log_dir
  [ -f "$LOG_FILE" ] || return 0
  sz="$(wc -c <"$LOG_FILE" 2>/dev/null || echo 0)"
  if [ "${sz:-0}" -gt 262144 ]; then
    tail -c 65536 "$LOG_FILE" >"$LOG_FILE.tmp" 2>/dev/null && mv "$LOG_FILE.tmp" "$LOG_FILE" 2>/dev/null || : >"$LOG_FILE"
  fi
}

# Keep this process out of the app's cgroup so a reclaim of the app never takes the module down.
escape_cgroup() {
  while read -r _ m t _; do
    if [ "$t" = "cgroup2" ]; then
      mkdir -p "$m/uid_0/carlife_mirror" 2>/dev/null || true
      echo $$ >"$m/uid_0/carlife_mirror/cgroup.procs" 2>/dev/null || true
      break
    fi
  done < /proc/mounts
}

find_pkg() {
  if pm path "$PKG_PRIMARY" >/dev/null 2>&1; then
    printf '%s\n' "$PKG_PRIMARY"
    return 0
  fi
  return 1
}

first_pid() {
  pidof "$1" 2>/dev/null | awk '{print $1}'
}

# Doze / AppOps / standby whitelist for one package.
apply_keepalive_pkg() {
  target="$1"
  [ -n "$target" ] || return 0
  dumpsys deviceidle whitelist +"$target" >/dev/null 2>&1 || true
  for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND START_FOREGROUND WAKE_LOCK; do
    cmd appops set "$target" "$op" allow >/dev/null 2>&1 || true
  done
  am set-standby-bucket "$target" active >/dev/null 2>&1 || true
  for perm in POST_NOTIFICATIONS READ_PHONE_STATE BLUETOOTH_CONNECT NEARBY_WIFI_DEVICES; do
    pm grant "$target" "android.permission.$perm" >/dev/null 2>&1 || true
  done
  pid="$(first_pid "$target")"
  if [ -n "$pid" ]; then
    echo -800 >"/proc/$pid/oom_score_adj" 2>/dev/null || true
  fi
}

# Enable the wheel focus ring without discarding any accessibility service the user already trusts.
enable_knob_service() {
  target="$1"
  [ -n "$target" ] || return 0
  comp="$target/com.carlife.mirror.knob.KnobAccessibilityService"
  cur="$(settings get secure enabled_accessibility_services 2>/dev/null)"
  case "$cur" in
    *"$comp"*) ;;
    *)
      if [ -z "$cur" ] || [ "$cur" = "null" ]; then
        settings put secure enabled_accessibility_services "$comp" >/dev/null 2>&1 || true
      else
        settings put secure enabled_accessibility_services "$cur:$comp" >/dev/null 2>&1 || true
      fi
      ;;
  esac
  settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true
}

# The panel may be physically removed, so the main display must never follow the screen timeout.
apply_no_sleep() {
  svc power stayon true >/dev/null 2>&1 || true
  settings put system screen_off_timeout 2147483647 >/dev/null 2>&1 || true
  settings put global stay_on_while_plugged_in 7 >/dev/null 2>&1 || true
}
