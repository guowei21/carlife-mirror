#!/system/bin/sh
# CarLife Mirror 模块公共库（KSU / Magisk / APatch）
# 只做四件事：日志、找包、白名单/防休眠、用 app_process 跑一次激活。

PKG_MAIN="com.carlife.mirror"
PKG_SMOKE="com.carlife.mirror.smoke"
LOG_DIR="/data/adb/carlife-mirror"
LOG_FILE="$LOG_DIR/keepalive.log"
LAUNCHER_LOG="$LOG_DIR/activation.log"
HOST_LOG="/data/adb/carlife-mirror-host.log"

ensure_log_dir() { mkdir -p "$LOG_DIR" 2>/dev/null || true; }

log_msg() {
  ensure_log_dir
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null || echo boot)" "$1" >>"$LOG_FILE" 2>/dev/null || true
}

rotate_logs() {
  ensure_log_dir
  for f in "$LOG_FILE" "$LAUNCHER_LOG" "$HOST_LOG"; do
    [ -f "$f" ] || continue
    sz="$(wc -c <"$f" 2>/dev/null || echo 0)"
    if [ "${sz:-0}" -gt 262144 ]; then
      tail -c 65536 "$f" >"${f}.tmp" 2>/dev/null && mv "${f}.tmp" "$f" 2>/dev/null || : >"$f"
    fi
  done
}

# 宿主要脱离应用 cgroup，否则会跟着应用一起被冻结
escape_cgroup() {
  while read -r _ m t _; do
    if [ "$t" = "cgroup2" ]; then
      mkdir -p "$m/uid_0/carlife" 2>/dev/null || true
      echo $$ >"$m/uid_0/carlife/cgroup.procs" 2>/dev/null || true
      break
    fi
  done < /proc/mounts
}

find_pkg() {
  for candidate in "$PKG_MAIN" "$PKG_SMOKE"; do
    if pm path "$candidate" >/dev/null 2>&1; then
      printf '%s\n' "$candidate"
      return 0
    fi
  done
  return 1
}

find_apk_path() {
  pkg="$1"
  paths="$(pm path "$pkg" 2>/dev/null | sed -n 's/^package://p')"
  [ -z "$paths" ] && return 1
  base="$(printf '%s\n' "$paths" | grep '/base\.apk$' | head -n 1)"
  if [ -n "$base" ]; then printf '%s\n' "$base"; else printf '%s\n' "$paths" | head -n 1; fi
}

prefs_dir() {
  pkg="$1"
  if [ -d "/data/user/0/$pkg/shared_prefs" ]; then
    printf '%s\n' "/data/user/0/$pkg/shared_prefs"
  elif [ -d "/data/data/$pkg/shared_prefs" ]; then
    printf '%s\n' "/data/data/$pkg/shared_prefs"
  else
    return 1
  fi
}

read_xml_str() {
  file="$1"; key="$2"
  [ -r "$file" ] || return 1
  sed -n "s|.*<string name=\"$key\">\([^<]*\)</string>.*|\1|p" "$file" 2>/dev/null | head -n 1
}

read_xml_bool() {
  file="$1"; key="$2"; def="$3"
  [ -r "$file" ] || { printf '%s\n' "$def"; return 0; }
  val="$(sed -n "s|.*<boolean name=\"$key\" value=\"\([^\"]*\)\".*|\1|p" "$file" 2>/dev/null | head -n 1)"
  if [ "$val" = "true" ] || [ "$val" = "false" ]; then printf '%s\n' "$val"; else printf '%s\n' "$def"; fi
}

first_pid() { pidof "$1" 2>/dev/null | awk '{print $1}'; }

# 后台白名单 + 免冻结 + oom 保护
apply_keepalive_pkg() {
  target="$1"
  dumpsys deviceidle whitelist +"$target" >/dev/null 2>&1 || true
  for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND START_FOREGROUND WAKE_LOCK SCHEDULE_EXACT_ALARM; do
    cmd appops set "$target" "$op" allow >/dev/null 2>&1 || true
  done
  am set-standby-bucket "$target" active >/dev/null 2>&1 || true
  pid="$(first_pid "$target")"
  if [ -n "$pid" ]; then
    echo -800 >"/proc/$pid/oom_score_adj" 2>/dev/null || true
    for f in /sys/fs/cgroup/uid_*/pid_"$pid"/cgroup.freeze /dev/freezer/*/cgroup.freeze; do
      [ -w "$f" ] && echo 0 >"$f" 2>/dev/null || true
    done
  fi
}

# 拆屏专机：主屏常亮（keep_awake=true 时）
apply_stay_awake() {
  pkg="$1"
  pdir="$(prefs_dir "$pkg" || true)"
  [ -n "$pdir" ] || return 0
  keep="$(read_xml_bool "$pdir/mirror.xml" "keep_awake" "true")"
  [ "$keep" = "true" ] || return 0
  svc power stayon usb >/dev/null 2>&1 || true
  settings put system screen_off_timeout 2147483647 >/dev/null 2>&1 || true
}

# 静默开启旋钮焦点框的无障碍服务，保留设备上其它已开启的服务
# 若服务曾因 am instrument 重启进程进 Crashed services 或未在 Bound services 里，则剔除后重写以触发系统重绑
enable_accessibility() {
  pkg="$1"
  svc_name="$pkg/com.carlife.mirror.knob.KnobAccessibilityService"
  cur="$(settings get secure enabled_accessibility_services 2>/dev/null)"
  acc_dump="$(dumpsys accessibility 2>/dev/null || true)"
  need_rebind=0
  if printf '%s\n' "$acc_dump" | grep 'Crashed services:' | grep -q "$svc_name"; then
    need_rebind=1
  elif printf '%s' "$cur" | grep -q "$svc_name"; then
    if ! printf '%s\n' "$acc_dump" | grep 'Bound services:' | grep -q 'label=CarLife Mirror'; then
      need_rebind=1
    fi
  fi
  if [ "$need_rebind" -eq 1 ]; then
    stripped=""
    old_ifs="$IFS"
    IFS=":"
    for item in $cur; do
      [ -z "$item" ] || [ "$item" = "$svc_name" ] || [ "$item" = "null" ] && continue
      stripped="${stripped:+$stripped:}$item"
    done
    IFS="$old_ifs"
    settings put secure enabled_accessibility_services "$stripped" >/dev/null 2>&1 || true
    sleep 0.4
    cur="$stripped"
  fi
  case "$cur" in
    null|"") new="$svc_name" ;;
    *"$svc_name"*) new="$cur" ;;
    *) new="$cur:$svc_name" ;;
  esac
  settings put secure enabled_accessibility_services "$new" >/dev/null 2>&1 || true
  settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true
}

query_status() {
  pkg="$1"
  content call --uri "content://${pkg}.mirrorhost" --method ksu_status --arg ksu 2>/dev/null
}
status_is_ready() { printf '%s' "$1" | grep -q 'ready=true'; }

ensure_token() {
  pkg="$1"
  pdir="$(prefs_dir "$pkg" || true)"
  tfile="$pdir/headswap_activation.xml"
  token="$(read_xml_str "$tfile" "token" || true)"
  if [ -n "$token" ]; then printf '%s\n' "$token"; return 0; fi
  # 让进程起来一次，应用会在 onCreate 里把 token 写盘
  query_status "$pkg" >/dev/null 2>&1 || true
  sleep 2
  pdir="$(prefs_dir "$pkg" || true)"
  tfile="$pdir/headswap_activation.xml"
  token="$(read_xml_str "$tfile" "token" || true)"
  [ -n "$token" ] || return 1
  printf '%s\n' "$token"
}

activate_once() {
  pkg="$1"
  apk="$(find_apk_path "$pkg" || true)"
  if [ -z "$apk" ]; then log_msg "skip: apk not found for $pkg"; return 1; fi
  token="$(ensure_token "$pkg" || true)"
  if [ -z "$token" ]; then log_msg "wait: activation token not ready for $pkg"; return 1; fi
  ensure_log_dir
  log_msg "activating $pkg"
  CLASSPATH="$apk" /system/bin/app_process / com.carlife.mirror.root.ManualAccessLauncher \
    --package "$pkg" --token "$token" --no-open --audio >"$LAUNCHER_LOG" 2>&1
  rc=$?
  if [ "$rc" -eq 0 ]; then
    i=0
    st=""
    while [ "$i" -lt 30 ]; do
      st="$(query_status "$pkg" || true)"
      status_is_ready "$st" && break
      sleep 1
      i=$((i + 1))
    done
    apply_keepalive_pkg "$pkg"
    apply_stay_awake "$pkg"
    enable_accessibility "$pkg"
    log_msg "activated rc=0: $st"
    return 0
  fi
  log_msg "activation failed rc=$rc: $(tail -n 3 "$LAUNCHER_LOG" 2>/dev/null | tr '\n' ' ')"
  return 1
}