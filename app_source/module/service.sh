#!/system/bin/sh
MODDIR=${0%/*}
. "$MODDIR/lib.sh"
RP=${RP:-/data/adb/ksu/bin/resetprop}
# Match real ROM fingerprint on device (OS3.0.307.0)
FPS="Xiaomi/dada/dada:16/BP2A.250605.031.A3/OS3.0.307.0.WOCCNXM:user/release-keys"
FPKEYS="ro.build.fingerprint ro.system.build.fingerprint ro.system_ext.build.fingerprint ro.product.build.fingerprint ro.vendor.build.fingerprint ro.odm.build.fingerprint ro.bootimage.build.fingerprint ro.system_dlkm.build.fingerprint ro.vendor_dlkm.build.fingerprint"
ORIG=${ORIG:-/data/adb/.eu_orig}
OFF=${OFF:-/data/adb/.eu_off}
BANK=${BANK:-/data/adb/.bank_mode}
TARGET=${TARGET:-/data/adb/tricky_store/target.txt}
LOG=${LOG:-/data/adb/ctrldeck.log}
ZN=${ZN:-/data/adb/ksu/bin/znctl}
SUS=${SUS:-/data/adb/ksu/bin/ksu_susfs}
PIDF=${PIDF:-/data/adb/ctrldeck.pid}
APP_DATA=${APP_DATA:-/data/user/0/com.local.ctrldeck}
FDIR=${FDIR:-$APP_DATA/files}
DECK_STATE=${DECK_STATE:-$FDIR/deck_state}
KBX_DST=${KBX_DST:-/data/adb/tricky_store/keybox.xml}
KBX_DIR=${KBX_DIR:-/data/adb/tricky_store}
KBX_BACKUP_DIR=${KBX_BACKUP_DIR:-/data/adb/roottoggle/keybox_backups}
BRENE_DIR=${BRENE_DIR:-/data/adb/modules/brene}
BRENE_ALT=${BRENE_ALT:-/data/adb/brene}
HIDE_EU_MOD=${HIDE_EU_MOD:-/data/adb/modules/hide_eu_props}

log() { echo "$(date '+%F %T') $*" >> "$LOG" 2>/dev/null; }

until [ "$(getprop sys.boot_completed)" = "1" ]; do sleep 2; done
sleep 4
# ponytail: cmdline check; PID reuse (e.g. miui.home) used to skip start
old=$(cat "$PIDF" 2>/dev/null)
if [ -n "$old" ] && [ -d "/proc/$old" ]; then
  case $(tr '\0' ' ' < /proc/$old/cmdline 2>/dev/null) in
    *modules/roottoggle/service.sh*) exit 0 ;;
  esac
fi
echo $$ > "$PIDF"

pm uninstall com.local.ksutoggle >/dev/null 2>&1
pm uninstall com.local.usbtoggle >/dev/null 2>&1
pm uninstall com.local.roottools >/dev/null 2>&1
[ -d "$HIDE_EU_MOD" ] && touch "$HIDE_EU_MOD/remove" 2>/dev/null

pm install -r "$MODDIR/Deck.apk" >/dev/null 2>&1 || log "pm install -r failed"

refresh_uid() {
  APPUID=$(stat -c %u "$APP_DATA" 2>/dev/null) ||
    APPUID=$(stat -f %u "$APP_DATA" 2>/dev/null) || APPUID=
  [ -n "$APPUID" ] || return 1
  FDIR=${FDIR:-$APP_DATA/files}
  DECK_STATE=${DECK_STATE:-$FDIR/deck_state}
  mkdir -p "$FDIR" 2>/dev/null
  chown "$APPUID:$APPUID" "$FDIR" 2>/dev/null
  chmod 771 "$FDIR" 2>/dev/null
  MTRIG="$FDIR/manager_trig"; UTRIG="$FDIR/usb_trig"; PTRIG="$FDIR/props_trig"
  MSTATE="$FDIR/mstate"
  KBCMD="$FDIR/keybox_cmd"; KBLIST="$FDIR/keybox_list"
  OCCMD="$FDIR/oneclick_cmd"; OCSTAT="$FDIR/oneclick_status"
  OCSEL="$FDIR/oneclick_sel"; BTRIG="$FDIR/bank_trig"
  KBXCMD="$FDIR/kbx_cmd"; KBXSTAT="$FDIR/kbx_status"
  PINGCMD="$FDIR/ping_cmd"
  return 0
}

pub() {
  [ -n "$1" ] && [ -n "$APPUID" ] || return
  [ -f "$1" ] && [ "$(cat "$1" 2>/dev/null)" = "$2" ] && return
  printf '%s\n' "$2" > "$1"
  chmod 666 "$1" 2>/dev/null
  chown "$APPUID:$APPUID" "$1" 2>/dev/null
  restorecon "$1" 2>/dev/null
}

bank_on() { [ -f "$BANK" ]; }

capture_orig() {
  h=$(getprop ro.build.host)
  if [ "$h" = "c5-build-66.bj.xiaomi.com" ] || [ "$h" = "builder" ]; then
    return
  fi
  {
    echo "ro.build.host=$(getprop ro.build.host)"
    echo "ro.build.description=$(getprop ro.build.description)"
    for k in $FPKEYS; do echo "$k=$(getprop "$k")"; done
    getprop | sed -n 's/^\[\(ro\.xiaomi\.eu\.[a-z_.]*\)\]: \[\(.*\)\]$/\1=\2/p'
  } > "$ORIG"
}

apply_spoof() {
  for k in $(getprop | grep -oE "ro\.xiaomi\.eu\.[a-z_.]+"); do $RP --delete "$k"; done
  $RP -n ro.build.host c5-build-66.bj.xiaomi.com
  $RP -n ro.build.description "dada-user 16 BP2A.250605.031.A3 OS3.0.307.0.WOCCNXM release-keys"
  for k in $FPKEYS; do $RP -n "$k" "$FPS"; done
}

restore_orig() {
  [ -f "$ORIG" ] || return
  while IFS='=' read -r k v; do
    [ -n "$k" ] && $RP -n "$k" "$v"
  done < "$ORIG"
}

usb_off() {
  settings put global adb_enabled 0
  settings put global development_settings_enabled 0
  settings put global adb_wifi_enabled 0
}

usb_on() {
  settings put global adb_enabled 1
  settings put global development_settings_enabled 1
  # control app must be visible when debugging
  keep_control_app
}

ensure_sus_su() {
  L=$BRENE_DIR/custom_sus_path_loop.txt
  if [ -d "$BRENE_DIR" ]; then
    touch "$L" 2>/dev/null
    for p in /data/adb /data/adb/ksud /data/adb/ksu /data/adb/modules /system/bin/su /debug_ramdisk; do
      grep -qx "$p" "$L" 2>/dev/null || echo "$p" >> "$L"
      $SUS add_sus_path_loop "$p" 2>/dev/null
    done
    $SUS hide_sus_mnts_for_non_su_procs 1 2>/dev/null
  fi
}

ensure_brene_uname() {
  for B in "$BRENE_DIR/config.sh" "$BRENE_ALT/config.sh"; do
    [ -f "$B" ] || continue
    sed -i 's/^config_spoof_uname=.*/config_spoof_uname=1/' "$B" 2>/dev/null
    sed -i 's/^config_custom_spoof_uname=.*/config_custom_spoof_uname=1/' "$B" 2>/dev/null
    sed -i "s/^config_custom_uname_kernel_release=.*/config_custom_uname_kernel_release='6.6.77-android15-8'/" "$B" 2>/dev/null
    sed -i "s/^config_custom_uname_kernel_version=.*/config_custom_uname_kernel_version='#1 SMP PREEMPT'/" "$B" 2>/dev/null
    sed -i 's/^config_usb_debugging=.*/config_usb_debugging=0/' "$B" 2>/dev/null
    sed -i 's/^config_developer_options=.*/config_developer_options=0/' "$B" 2>/dev/null
    sed -i 's/^config_wireless_debugging=.*/config_wireless_debugging=0/' "$B" 2>/dev/null
    sed -i 's/^config_hide_modules_img=.*/config_hide_modules_img=1/' "$B" 2>/dev/null
    sed -i 's/^config_kernel_umount=.*/config_kernel_umount=1/' "$B" 2>/dev/null
  done
  /data/adb/ksu/bin/ksud feature set kernel_umount 1 2>/dev/null
  /data/adb/ksu/bin/ksud feature save 2>/dev/null
  $SUS set_uname '6.6.77-android15-8' '#1 SMP PREEMPT' 2>/dev/null
}

ensure_zn() {
  [ -x "$ZN" ] || return
  $ZN enforce-denylist just_umount 2>/dev/null
  $ZN memory-type anonymous 2>/dev/null
  $ZN linker builtin 2>/dev/null
}

add_keybox_pkg() {
  pkg=$1
  [ -n "$pkg" ] || return
  mkdir -p "$(dirname "$TARGET")" 2>/dev/null
  [ -f "$TARGET" ] || touch "$TARGET"
  grep -v -x -e "$pkg" -e "$pkg!" "$TARGET" > "$TARGET.tmp" 2>/dev/null
  mv -f "$TARGET.tmp" "$TARGET"
  echo "$pkg!" >> "$TARGET"
}

sync_keybox_list() {
  [ -f "$TARGET" ] || return
  # Strictly newer list: nothing changed since the last sync.
  [ "$KBLIST" -nt "$TARGET" ] && return
  sed 's/!$//' "$TARGET" 2>/dev/null | grep -v '^$' > "$KBLIST" 2>/dev/null
  chmod 666 "$KBLIST" 2>/dev/null
  chown "$APPUID:$APPUID" "$KBLIST" 2>/dev/null
  restorecon "$KBLIST" 2>/dev/null
}

# Full bank-safe apply for selected packages (sticky)
prepare_bank() {
  [ "$#" -ge 1 ] || { pub "$OCSTAT" "err|empty package"; return 1; }
  npkg=$#
  touch "$BANK"
  rm -f "$OFF"
  pub "$OCSTAT" "run|1/7 USB off"
  usb_off

  pub "$OCSTAT" "run|2/7 hide root apps"
  hide_root_apps
  pub "$MSTATE" 1

  pub "$OCSTAT" "run|3/7 spoof ROM props"
  apply_spoof

  pub "$OCSTAT" "run|4/7 keybox ($npkg)"
  for pkg in "$@"; do
    case "$pkg" in ""|*[!a-zA-Z0-9._]*) continue ;; esac
    add_keybox_pkg "$pkg"
  done

  pub "$OCSTAT" "run|5/7 sus + zygisk + uname"
  ensure_sus_su
  ensure_zn
  ensure_brene_uname

  pub "$OCSTAT" "run|6/7 force-stop"
  for pkg in "$@"; do
    case "$pkg" in ""|*[!a-zA-Z0-9._]*) continue ;; esac
    am force-stop "$pkg" >/dev/null 2>&1
  done

  pub "$OCSTAT" "run|7/7 save selection"
  {
    for pkg in "$@"; do
      case "$pkg" in ""|*[!a-zA-Z0-9._]*) continue ;; esac
      printf '%s\n' "$pkg"
    done
  } > "$OCSEL" 2>/dev/null
  chmod 666 "$OCSEL" 2>/dev/null
  chown "$APPUID:$APPUID" "$OCSEL" 2>/dev/null
  sync_keybox_list
  pub "$OCSTAT" "ok|$npkg app"
  log "prepare_bank ok $*"
}

# Re-apply sticky bank without force-stop (boot / USB off / watchdog)
enforce_bank() {
  bank_on || return 0
  rm -f "$OFF"
  hide_root_apps
  apply_spoof
  ensure_sus_su
  ensure_zn
  ensure_brene_uname
  if [ -f "$OCSEL" ]; then
    while IFS= read -r pkg || [ -n "$pkg" ]; do
      pkg=$(printf %s "$pkg" | tr -d '\r')
      case "$pkg" in ""|*[!a-zA-Z0-9._]*) continue ;; esac
      add_keybox_pkg "$pkg"
    done < "$OCSEL"
  fi
  sync_keybox_list
  pub "$MSTATE" 1
}

exit_bank() {
  rm -f "$BANK"
  log "bank mode off"
}

kbx_sha() { sha256sum "$1" 2>/dev/null | cut -d' ' -f1; }

kbx_kill_gms() {
  am force-stop com.google.android.gms >/dev/null 2>&1
  am force-stop com.android.vending >/dev/null 2>&1
}

kbx_backup_current() {
  [ -s "$KBX_DST" ] || return 0
  mkdir -p "$KBX_BACKUP_DIR" 2>/dev/null
  chmod 700 "$KBX_BACKUP_DIR" 2>/dev/null
  ts=$(date +%Y%m%d-%H%M%S 2>/dev/null || date +%s)
  b="$KBX_BACKUP_DIR/keybox-$ts.xml"
  cp -f "$KBX_DST" "$b" 2>/dev/null || return 1
  chown 0:0 "$b" 2>/dev/null
  chmod 600 "$b" 2>/dev/null
  chcon u:object_r:adb_data_file:s0 "$b" 2>/dev/null
  ls -1t "$KBX_BACKUP_DIR"/keybox-*.xml 2>/dev/null | sed '1,8d' | while IFS= read -r old; do
    [ -n "$old" ] && rm -f "$old"
  done
  return 0
}

kbx_write_atomic() {
  src=$1
  [ -f "$src" ] && [ -s "$src" ] || return 1
  grep -q '<AndroidAttestation' "$src" 2>/dev/null || return 1
  grep -q '</AndroidAttestation>' "$src" 2>/dev/null || return 1
  mkdir -p "$KBX_DIR" 2>/dev/null
  tmp="$KBX_DIR/keybox.xml.new"
  cp -f "$src" "$tmp" 2>/dev/null || return 1
  chown 0:0 "$tmp" 2>/dev/null
  chmod 600 "$tmp" 2>/dev/null
  chcon u:object_r:adb_data_file:s0 "$tmp" 2>/dev/null
  sync
  mv -f "$tmp" "$KBX_DST" || return 1
  chown 0:0 "$KBX_DST" 2>/dev/null
  chmod 600 "$KBX_DST" 2>/dev/null
  chcon u:object_r:adb_data_file:s0 "$KBX_DST" 2>/dev/null
  return 0
}

kbx_install() {
  sha=$1
  case "$sha" in *[!0-9a-f]*|"") pub "$KBXSTAT" "err|bad sha"; return 1 ;; esac
  [ "${#sha}" -eq 64 ] || { pub "$KBXSTAT" "err|bad sha"; return 1; }
  src="$FDIR/keybox_best.xml"
  [ -f "$src" ] || { pub "$KBXSTAT" "err|missing best file"; return 1; }
  got=$(kbx_sha "$src")
  [ "$got" = "$sha" ] || { pub "$KBXSTAT" "err|sha mismatch"; return 1; }
  short=$(printf %s "$sha" | cut -c1-12)
  cur=$(kbx_sha "$KBX_DST" 2>/dev/null)
  if [ "$cur" = "$sha" ]; then pub "$KBXSTAT" "ok|already installed $short"; return 0; fi
  kbx_backup_current || { pub "$KBXSTAT" "err|backup failed"; return 1; }
  kbx_write_atomic "$src" || { pub "$KBXSTAT" "err|write failed"; return 1; }
  kbx_kill_gms
  pub "$KBXSTAT" "ok|installed $short"
  log "kbx installed sha $short"
}

kbx_rollback() {
  [ -d "$KBX_BACKUP_DIR" ] || { pub "$KBXSTAT" "err|no backup"; return 1; }
  chosen=""
  for b in $(ls -1t "$KBX_BACKUP_DIR"/keybox-*.xml 2>/dev/null); do
    [ -s "$b" ] || continue
    grep -q '<AndroidAttestation' "$b" 2>/dev/null || continue
    grep -q '</AndroidAttestation>' "$b" 2>/dev/null || continue
    chosen="$b"
    break
  done
  [ -n "$chosen" ] || { pub "$KBXSTAT" "err|no valid backup"; return 1; }
  kbx_write_atomic "$chosen" || { pub "$KBXSTAT" "err|write failed"; return 1; }
  kbx_kill_gms
  pub "$KBXSTAT" "ok|rolled back $(basename "$chosen")"
  log "kbx rollback $chosen"
}

n=0
while ! refresh_uid; do
  n=$((n+1))
  [ "$n" -gt 30 ] && log "app data missing" && break
  sleep 2
done

capture_orig

# Sticky bank on boot only when the flag is present (Q2).
if bank_on; then
  touch "$BANK"
  enforce_bank
  adb=$(settings get global adb_enabled 2>/dev/null)
  [ "$adb" = "1" ] || usb_off
  log "boot enforce bank mode"
else
  [ -f "$OFF" ] || apply_spoof
  # do not force-unhide; report actual
  if manager_leaked; then pub "$MSTATE" 0; else pub "$MSTATE" 1; fi
fi
start_watch
while true; do
  refresh_uid || { sleep 2; continue; }
  _publish_force=0

  if claim "$PINGCMD" >/dev/null; then
    _publish_force=1
  fi

  if cmd=$(claim "$MTRIG"); then
    cmd=$(printf '%s' "$cmd" | tr -d '\r\n')
    case "$cmd" in
      1|hide)
        hide_root_apps
        pub "$MSTATE" 1
        ;;
      0|unhide)
        show_manager
        pub "$MSTATE" 0
        ;;
      *) log "bad manager cmd: $cmd" ;;
    esac
    publish_state
  fi

  if cmd=$(claim "$UTRIG"); then
    cmd=$(printf '%s' "$cmd" | tr -d '\r\n')
    case "$cmd" in
      1|on)
        usb_on
        # keep bank hide while adb on — user may unhide manager explicitly
        ;;
      0|off)
        usb_off
        # sticky: USB off re-locks bank hide
        if bank_on; then
          enforce_bank
          log "usb off -> enforce bank"
        fi
        ;;
      *) log "bad usb cmd: $cmd" ;;
    esac
    publish_state
  fi

  if cmd=$(claim "$PTRIG"); then
    cmd=$(printf '%s' "$cmd" | tr -d '\r\n')
    case "$cmd" in
      1|on)
        rm -f "$OFF"
        apply_spoof
        ;;
      0|off)
        if bank_on; then
          # bank mode forces spoof — ignore off
          rm -f "$OFF"
          apply_spoof
          log "refuse props off while bank mode"
        else
          touch "$OFF"
          restore_orig
        fi
        ;;
      *) log "bad props cmd: $cmd" ;;
    esac
    publish_state
  fi

  if cmd=$(claim "$BTRIG"); then
    cmd=$(printf '%s' "$cmd" | tr -d '\r\n')
    case "$cmd" in
      0|off|exit)
        exit_bank
        ;;
      1|on|enforce)
        touch "$BANK"
        enforce_bank
        usb_off
        ;;
      *) log "bad bank cmd: $cmd" ;;
    esac
    publish_state
  fi

  if _kbc=$(claim "$KBCMD"); then
    if [ -f "$TARGET" ]; then
      printf '%s\n' "$_kbc" | while IFS= read -r line; do
        line=$(printf '%s' "$line" | tr -d '\r')
        [ -z "$line" ] && continue
        op=$(printf %s "$line" | cut -c1)
        pkg=$(printf %s "$line" | cut -c2-)
        [ -z "$pkg" ] && continue
        grep -v -x -e "$pkg" -e "$pkg!" "$TARGET" > "$TARGET.tmp" 2>/dev/null
        mv -f "$TARGET.tmp" "$TARGET"
        [ "$op" = "+" ] && echo "$pkg!" >> "$TARGET"
      done
    fi
    publish_state
  fi
  if [ -f "$TARGET" ]; then
    sync_keybox_list
  fi

  if _kbx=$(claim "$KBXCMD"); then
    line=$(printf '%s\n' "$_kbx" | tr -d '\r' | head -n 1)
    set -- $line
    # pub skips equal text, and the app needs to see a new result each time.
    rm -f "$KBXSTAT"
    case "${1:-}" in
      install) kbx_install "${2:-}" ;;
      rollback) kbx_rollback ;;
      *) pub "$KBXSTAT" "err|bad kbx cmd" ;;
    esac
    publish_state
  fi

  if _occ=$(claim "$OCCMD"); then
    printf '%s\n' "$_occ" | {
      set --
      while IFS= read -r line || [ -n "$line" ]; do
        line=$(printf %s "$line" | tr -d '\r')
        [ -z "$line" ] && continue
        case "$line" in *[!a-zA-Z0-9._]*) continue ;; esac
        set -- "$@" "$line"
      done
      if [ "$#" -eq 0 ]; then
        pub "$OCSTAT" "err|bad package"
        log "bad oneclick empty"
      else
        prepare_bank "$@"
      fi
    }
    publish_state
  fi

  # Honor mstate=0 (user showed manager). Do not re-hide it.
  if bank_on; then
    want=$(tr -d '\r\n' < "$MSTATE" 2>/dev/null)
    adb=$(settings get global adb_enabled 2>/dev/null)
    if [ "$adb" != "1" ] && [ "$want" != "0" ]; then
      if manager_leaked || ! host_hidden; then
        enforce_bank
        log "watchdog re-enforce bank"
      fi
      pub "$MSTATE" 1
    fi
  fi

  if [ "$_publish_force" = 1 ]; then
    publish_state force
  else
    publish_state
  fi
  # Commands wake at once; the housekeeping above runs every 30 s when idle.
  _idle=0
  until wait_event 5 || [ "$_idle" -ge 5 ]; do _idle=$((_idle+1)); done
done