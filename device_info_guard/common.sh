#!/system/bin/sh

DIG_DIR=${DIG_DIR:-/data/adb/device_info_guard}
MODDIR=${MODDIR:-${0%/*}}
GETPROP=${GETPROP:-getprop}
RESETPROP=${RESETPROP:-}

DIG_BACKUP_DIR=$DIG_DIR/backup
DIG_BACKUP_FILE=$DIG_BACKUP_DIR/original.props
DIG_STATE_FILE=$DIG_DIR/state
DIG_DISABLE_FILE=$DIG_DIR/disable
DIG_LOG_FILE=$DIG_DIR/device_info_guard.log
DIG_SELECTED_PROFILE_FILE=$DIG_DIR/selected_profile
EXTERNAL_ORIG_FILE=${EXTERNAL_ORIG_FILE:-/data/adb/.eu_orig}

dig_find_resetprop() {
  [ -n "$RESETPROP" ] && {
    printf '%s\n' "$RESETPROP"
    return
  }
  for p in /data/adb/ksu/bin/resetprop /data/adb/magisk/resetprop /data/adb/ap/bin/resetprop resetprop; do
    command -v "$p" >/dev/null 2>&1 && {
      printf '%s\n' "$p"
      return
    }
    [ -x "$p" ] && {
      printf '%s\n' "$p"
      return
    }
  done
  printf '%s\n' resetprop
}

dig_resetprop() {
  rp=$(dig_find_resetprop)
  "$rp" "$@"
}

dig_log() {
  mkdir -p "$DIG_DIR" 2>/dev/null
  printf '%s %s\n' "$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)" "$*" >> "$DIG_LOG_FILE" 2>/dev/null || true
}

dig_ensure_dirs() {
  umask 077
  mkdir -p "$DIG_DIR" "$DIG_BACKUP_DIR" "$DIG_DIR/profiles" 2>/dev/null
}

dig_is_safe_profile_id() {
  id=$1
  case "$id" in
    ''|*[!ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-]*) return 1 ;;
    *) return 0 ;;
  esac
}

dig_profile_path_by_id() {
  id=$1
  dig_is_safe_profile_id "$id" || return 1
  for dir in "$DIG_DIR/profiles" "$MODDIR/profiles"; do
    path=$dir/$id.props
    [ -f "$path" ] && {
      printf '%s\n' "$path"
      return 0
    }
  done
  return 1
}

dig_first_profile_id() {
  for dir in "$DIG_DIR/profiles" "$MODDIR/profiles"; do
    [ -d "$dir" ] || continue
    for path in "$dir"/*.props; do
      [ -f "$path" ] || continue
      base=${path##*/}
      id=${base%.props}
      dig_is_safe_profile_id "$id" && {
        printf '%s\n' "$id"
        return 0
      }
    done
  done
  return 1
}

dig_selected_profile_id() {
  if [ -f "$DIG_SELECTED_PROFILE_FILE" ]; then
    id=$(sed -n '1p' "$DIG_SELECTED_PROFILE_FILE" 2>/dev/null)
    if dig_profile_path_by_id "$id" >/dev/null 2>&1; then
      printf '%s\n' "$id"
      return 0
    fi
  fi
  if dig_profile_path_by_id default >/dev/null 2>&1; then
    printf '%s\n' default
    return 0
  fi
  dig_first_profile_id
}

dig_profile_file() {
  id=$(dig_selected_profile_id 2>/dev/null || true)
  if [ -n "$id" ] && path=$(dig_profile_path_by_id "$id"); then
    printf '%s\n' "$path"
  elif [ -f "$DIG_DIR/profile.props" ]; then
    printf '%s\n' "$DIG_DIR/profile.props"
  else
    printf '%s\n' "$MODDIR/profiles/default.props"
  fi
}

dig_profile_meta() {
  file=$1
  key=$2
  sed -n "s/^# $key=//p" "$file" 2>/dev/null | sed -n '1p'
}

dig_profile_label() {
  id=$1
  file=$2
  name=$(dig_profile_meta "$file" name)
  [ -n "$name" ] && printf '%s\n' "$name" || printf '%s\n' "$id"
}

dig_profile_description() {
  file=$1
  desc=$(dig_profile_meta "$file" description)
  [ -n "$desc" ] && printf '%s\n' "$desc" || printf 'No description\n'
}

dig_set_profile() {
  id=$1
  dig_ensure_dirs
  if ! dig_profile_path_by_id "$id" >/dev/null 2>&1; then
    printf 'Profile khong ton tai: %s\n' "$id"
    return 1
  fi
  printf '%s\n' "$id" > "$DIG_SELECTED_PROFILE_FILE"
  chmod 600 "$DIG_SELECTED_PROFILE_FILE" 2>/dev/null || true
  printf 'selected\n' > "$DIG_STATE_FILE"
  dig_log "profile selected: $id"
}

dig_list_profiles() {
  dig_ensure_dirs
  selected=
  if [ -f "$DIG_SELECTED_PROFILE_FILE" ]; then
    selected_id=$(sed -n '1p' "$DIG_SELECTED_PROFILE_FILE" 2>/dev/null)
    dig_profile_path_by_id "$selected_id" >/dev/null 2>&1 && selected=$selected_id
  elif dig_profile_path_by_id default >/dev/null 2>&1; then
    selected=default
  fi
  seen=$DIG_DIR/profiles.seen.$$
  : > "$seen"
  for dir in "$DIG_DIR/profiles" "$MODDIR/profiles"; do
    [ -d "$dir" ] || continue
    for path in "$dir"/*.props; do
      [ -f "$path" ] || continue
      base=${path##*/}
      id=${base%.props}
      dig_is_safe_profile_id "$id" || continue
      grep -qxF "$id" "$seen" 2>/dev/null && continue
      printf '%s\n' "$id" >> "$seen"
      name=$(dig_profile_label "$id" "$path")
      desc=$(dig_profile_description "$path")
      active=0
      [ "$id" = "$selected" ] && active=1
      printf '%s|%s|%s|%s\n' "$id" "$name" "$desc" "$active"
    done
  done
  rm -f "$seen"
}

dig_delete_prefix_file() {
  if [ -f "$DIG_DIR/delete-prefixes.txt" ]; then
    printf '%s\n' "$DIG_DIR/delete-prefixes.txt"
  else
    printf '%s\n' "$MODDIR/config/delete-prefixes.txt"
  fi
}

dig_load_config() {
  # shellcheck disable=SC1091
  [ -f "$MODDIR/config/settings.conf" ] && . "$MODDIR/config/settings.conf"
  # shellcheck disable=SC1091
  [ -f "$DIG_DIR/settings.conf" ] && . "$DIG_DIR/settings.conf"
  APPLY_ON_BOOT=${APPLY_ON_BOOT:-1}
  BOOT_DELAY=${BOOT_DELAY:-10}
  ALLOW_PERSIST=${ALLOW_PERSIST:-0}
}

dig_prop_exists() {
  key=$1
  "$GETPROP" 2>/dev/null | grep -F "[$key]: [" >/dev/null 2>&1
}

dig_getprop() {
  "$GETPROP" "$1" 2>/dev/null || true
}

dig_is_safe_prop_key() {
  key=$1
  case "$key" in
    ro.*) return 0 ;;
    persist.*)
      [ "${ALLOW_PERSIST:-0}" = "1" ] && return 0
      return 1
      ;;
    *) return 1 ;;
  esac
}

dig_add_key_file() {
  file=$1
  key=$2
  [ -n "$key" ] || return 0
  dig_is_safe_prop_key "$key" || return 0
  grep -qxF "$key" "$file" 2>/dev/null || printf '%s\n' "$key" >> "$file"
}

dig_collect_profile_keys() {
  out=$1
  profile=$(dig_profile_file)
  [ -f "$profile" ] || return 0
  while IFS= read -r line || [ -n "$line" ]; do
    case "$line" in
      ''|'#'*) continue ;;
      *=*) key=${line%%=*} ;;
      *) continue ;;
    esac
    dig_add_key_file "$out" "$key"
  done < "$profile"
}

dig_collect_delete_keys() {
  out=$1
  prefixes=$(dig_delete_prefix_file)
  [ -f "$prefixes" ] || return 0
  all_keys=$("$GETPROP" 2>/dev/null | sed -n 's/^\[\([^]]*\)\]:.*/\1/p')
  while IFS= read -r prefix || [ -n "$prefix" ]; do
    case "$prefix" in
      ''|'#'*) continue ;;
    esac
    printf '%s\n' "$all_keys" | while IFS= read -r key; do
      case "$key" in
        "$prefix"*) dig_add_key_file "$out" "$key" ;;
      esac
    done
  done < "$prefixes"
}

dig_collect_external_orig_keys() {
  out=$1
  [ -f "$EXTERNAL_ORIG_FILE" ] || return 0
  while IFS= read -r line || [ -n "$line" ]; do
    case "$line" in
      ''|'#'*) continue ;;
      *=*) key=${line%%=*} ;;
      *) continue ;;
    esac
    dig_add_key_file "$out" "$key"
  done < "$EXTERNAL_ORIG_FILE"
}

dig_external_orig_value() {
  key=$1
  [ -f "$EXTERNAL_ORIG_FILE" ] || return 1
  line=$(grep -F "$key=" "$EXTERNAL_ORIG_FILE" 2>/dev/null | tail -n 1)
  case "$line" in
    "$key="*)
      printf '%s\n' "${line#*=}"
      return 0
      ;;
  esac
  return 1
}

dig_backup() {
  dig_ensure_dirs
  [ -f "$DIG_BACKUP_FILE" ] && return 0

  keys=$DIG_BACKUP_DIR/keys.$$
  tmp=$DIG_BACKUP_FILE.$$
  : > "$keys"
  : > "$tmp"

  dig_collect_profile_keys "$keys"
  dig_collect_delete_keys "$keys"
  dig_collect_external_orig_keys "$keys"

  while IFS= read -r key || [ -n "$key" ]; do
    [ -n "$key" ] || continue
    if orig=$(dig_external_orig_value "$key"); then
      printf '%s|1|%s\n' "$key" "$orig" >> "$tmp"
    elif dig_prop_exists "$key"; then
      printf '%s|1|%s\n' "$key" "$(dig_getprop "$key")" >> "$tmp"
    else
      printf '%s|0|\n' "$key" >> "$tmp"
    fi
  done < "$keys"

  mv -f "$tmp" "$DIG_BACKUP_FILE"
  rm -f "$keys"
  chmod 600 "$DIG_BACKUP_FILE" 2>/dev/null || true
  dig_log "backup captured: $DIG_BACKUP_FILE"
}

dig_apply_profile() {
  profile=$(dig_profile_file)
  [ -f "$profile" ] || {
    dig_log "profile missing: $profile"
    return 1
  }
  while IFS= read -r line || [ -n "$line" ]; do
    case "$line" in
      ''|'#'*) continue ;;
      *=*)
        key=${line%%=*}
        val=${line#*=}
        ;;
      *) continue ;;
    esac
    if dig_is_safe_prop_key "$key"; then
      dig_resetprop -n "$key" "$val" 2>/dev/null || dig_log "set failed: $key"
    else
      dig_log "blocked unsafe prop: $key"
    fi
  done < "$profile"
}

dig_apply_deletes() {
  prefixes=$(dig_delete_prefix_file)
  [ -f "$prefixes" ] || return 0
  all_keys=$("$GETPROP" 2>/dev/null | sed -n 's/^\[\([^]]*\)\]:.*/\1/p')
  while IFS= read -r prefix || [ -n "$prefix" ]; do
    case "$prefix" in
      ''|'#'*) continue ;;
    esac
    printf '%s\n' "$all_keys" | while IFS= read -r key; do
      case "$key" in
        "$prefix"*)
          dig_is_safe_prop_key "$key" && dig_resetprop --delete "$key" 2>/dev/null || true
          ;;
      esac
    done
  done < "$prefixes"
}

dig_apply() {
  dig_load_config
  dig_ensure_dirs
  if [ -f "$DIG_DISABLE_FILE" ]; then
    dig_log "apply skipped: disable file exists"
    return 2
  fi
  dig_backup
  dig_apply_deletes
  dig_apply_profile
  printf 'applied\n' > "$DIG_STATE_FILE"
  dig_log "profile applied: $(dig_selected_profile_id 2>/dev/null || printf unknown)"
}

dig_restore() {
  dig_ensure_dirs
  [ -f "$DIG_BACKUP_FILE" ] || {
    dig_log "restore skipped: backup missing"
    return 0
  }
  while IFS='|' read -r key present val || [ -n "$key" ]; do
    [ -n "$key" ] || continue
    if [ "$present" = "1" ]; then
      dig_resetprop -n "$key" "$val" 2>/dev/null || dig_log "restore failed: $key"
    else
      dig_resetprop --delete "$key" 2>/dev/null || true
    fi
  done < "$DIG_BACKUP_FILE"
  printf 'restored\n' > "$DIG_STATE_FILE"
  dig_log "original props restored"
}

dig_disable() {
  dig_ensure_dirs
  touch "$DIG_DISABLE_FILE"
  chmod 600 "$DIG_DISABLE_FILE" 2>/dev/null || true
  dig_restore
  dig_log "module disabled"
}

dig_enable() {
  dig_ensure_dirs
  rm -f "$DIG_DISABLE_FILE"
  dig_apply
}

dig_reset_backup() {
  dig_ensure_dirs
  rm -f "$DIG_BACKUP_FILE"
  dig_log "backup reset"
}

dig_wait_boot() {
  until [ "$(dig_getprop sys.boot_completed)" = "1" ]; do
    sleep 2
  done
}

dig_status() {
  dig_load_config
  selected=$(dig_selected_profile_id 2>/dev/null || printf unknown)
  printf 'DeviceInfoGuard status\n'
  printf '  data_dir: %s\n' "$DIG_DIR"
  printf '  selected_profile: %s\n' "$selected"
  printf '  profile: %s\n' "$(dig_profile_file)"
  printf '  backup: %s\n' "$([ -f "$DIG_BACKUP_FILE" ] && printf present || printf missing)"
  printf '  disabled: %s\n' "$([ -f "$DIG_DISABLE_FILE" ] && printf yes || printf no)"
  printf '  state: %s\n' "$([ -f "$DIG_STATE_FILE" ] && cat "$DIG_STATE_FILE" || printf unknown)"
  printf '  external_orig: %s\n' "$([ -f "$EXTERNAL_ORIG_FILE" ] && printf present || printf missing)"
  printf '  apply_on_boot: %s\n' "$APPLY_ON_BOOT"
  printf '  allow_persist: %s\n' "$ALLOW_PERSIST"
}
