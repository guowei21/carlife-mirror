#!/system/bin/sh
SKIPUNZIP=0

# customize.sh runs with MODPATH pointing at the extracted module; the helpers live in common.sh.
MODDIR="$MODPATH"
. "$MODPATH/common.sh"

API="${API:-$(getprop ro.build.version.sdk 2>/dev/null)}"
if [ -n "$API" ] && [ "$API" -lt 33 ]; then
  abort "! Android 13+ (SDK 33+) is required (current SDK: $API)"
fi

ui_print "- CarLife Mirror Relay"

pkg="$(find_pkg 2>/dev/null || true)"
if [ -z "$pkg" ]; then
  for candidate in com.carlife.mirror; do
    if pm path "$candidate" >/dev/null 2>&1; then
      pkg="$candidate"
      break
    fi
  done
fi

if [ -n "$pkg" ]; then
  ui_print "- Found app: $pkg"
  if [ "${BOOTMODE:-false}" = "true" ]; then
    apply_no_sleep
    apply_keepalive_pkg "$pkg"
    enable_knob_service "$pkg"
    ui_print "- Applied no-sleep, keepalive and accessibility focus ring"
  fi
else
  ui_print "! App not installed yet; install the APK and reboot."
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644
# The embedded APK rides along as a privileged system app via magic mount: must be root:root 0644,
# directory 0755, exactly like a real /system/priv-app entry.
set_perm_recursive "$MODPATH/system" 0 0 0755 0644
set_perm "$MODPATH/system/priv-app/CarLifeMirror/CarLifeMirror.apk" 0 0 0644
set_perm "$MODPATH/system/etc/permissions/privapp-permissions-CarLifeMirror.xml" 0 0 0644
set_perm "$MODPATH/common.sh" 0 0 0755
set_perm "$MODPATH/post-fs-data.sh" 0 0 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/action.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

if [ -f "$MODPATH/system/priv-app/CarLifeMirror/CarLifeMirror.apk" ]; then
  ui_print "- Embedded APK will appear as a privileged system app after reboot"
else
  ui_print "! No embedded APK in this module build; install the APK manually"
fi

ui_print "- Done. Reboot to start the watchdog."
