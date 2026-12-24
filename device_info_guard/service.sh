#!/system/bin/sh
MODDIR=${0%/*}

# shellcheck disable=SC1091
. "$MODDIR/common.sh"

(
  dig_load_config
  dig_wait_boot
  sleep "$BOOT_DELAY"
  if [ "$APPLY_ON_BOOT" = "1" ]; then
    dig_apply
  else
    dig_log "boot apply skipped: APPLY_ON_BOOT=$APPLY_ON_BOOT"
  fi
) &
