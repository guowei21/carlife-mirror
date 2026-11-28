#!/system/bin/sh
SKIPUNZIP=0

API="${API:-$(getprop ro.build.version.sdk 2>/dev/null)}"
if [ -n "$API" ] && [ "$API" -lt 33 ]; then
  abort "! Android 13+ (SDK 33+) is required (current SDK: $API)"
fi

ui_print "- CarLife Mirror: auto-activate & keepalive (KSU/Magisk/APatch)"

PKG=""
for candidate in com.carlife.mirror com.carlife.mirror.smoke; do
  if pm path "$candidate" >/dev/null 2>&1; then PKG="$candidate"; break; fi
done

if [ -n "$PKG" ]; then
  ui_print "- Found app: $PKG"
  if [ "${BOOTMODE:-false}" = "true" ]; then
    dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1 || true
    for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND START_FOREGROUND WAKE_LOCK; do
      cmd appops set "$PKG" "$op" allow >/dev/null 2>&1 || true
    done
    am set-standby-bucket "$PKG" active >/dev/null 2>&1 || true
  fi
else
  ui_print "! App not installed yet; install the APK and reboot."
fi

# 车机原厂桌面 / 布丁 UI 也顺手加白名单：它是"车机原厂菜单"的落脚点
if pm path com.sfcar.launcher >/dev/null 2>&1 && [ "${BOOTMODE:-false}" = "true" ]; then
  ui_print "- Found com.sfcar.launcher, applying whitelist"
  dumpsys deviceidle whitelist +com.sfcar.launcher >/dev/null 2>&1 || true
  for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND START_FOREGROUND WAKE_LOCK; do
    cmd appops set com.sfcar.launcher "$op" allow >/dev/null 2>&1 || true
  done
  am set-standby-bucket com.sfcar.launcher active >/dev/null 2>&1 || true
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/common.sh" 0 0 0755
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- Done. Reboot to start auto-activation."