#!/system/bin/sh
MODDIR="${0%/*}"
. "$MODDIR/common.sh"

rotate_logs
log_msg "post-fs-data initialized"
