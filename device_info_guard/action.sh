#!/system/bin/sh
MODDIR=${0%/*}

# shellcheck disable=SC1091
. "$MODDIR/common.sh"

cmd=${1:-${DIG_ACTION:-status}}

case "$cmd" in
  apply)
    dig_apply
    dig_status
    ;;
  restore)
    dig_restore
    dig_status
    ;;
  disable)
    dig_disable
    dig_status
    ;;
  enable)
    dig_enable
    dig_status
    ;;
  backup)
    dig_load_config
    dig_backup
    dig_status
    ;;
  list-profiles)
    dig_list_profiles
    ;;
  set-profile)
    if [ -z "${2:-}" ]; then
      printf 'Usage: sh action.sh set-profile <profile_id>\n'
      exit 1
    fi
    dig_set_profile "$2"
    dig_status
    ;;
  reset-backup)
    dig_reset_backup
    dig_status
    ;;
  status)
    dig_status
    ;;
  *)
    printf 'Usage: sh action.sh [status|backup|apply|restore|disable|enable|list-profiles|set-profile|reset-backup]\n'
    exit 1
    ;;
esac
