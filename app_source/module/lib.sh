#!/system/bin/sh
# Deck daemon helpers sourced by service.sh.
# Every path can be overridden through the environment for tests.

BANK=${BANK:-/data/adb/.bank_mode}
TARGET=${TARGET:-/data/adb/tricky_store/target.txt}
FDIR=${FDIR:-/data/user/0/com.local.ctrldeck/files}
DECK_STATE=${DECK_STATE:-$FDIR/deck_state}
DECK_HIDDEN=${DECK_HIDDEN:-/data/adb/.deck_hidden}
WATCH_FIFO=${DECK_WATCH_FIFO:-/data/adb/.deck_watch.fifo}
WATCH_PID=${DECK_WATCH_PID:-/data/adb/.deck_watch.pid}
WATCH_INO=

claim() {
  _cl_f=$1
  if [ ! -f "$_cl_f.run" ]; then
    [ -f "$_cl_f" ] || return 1
    mv -f "$_cl_f" "$_cl_f.run" 2>/dev/null || return 1
  fi
  [ -f "$_cl_f.run" ] || return 1
  cat "$_cl_f.run" 2>/dev/null
  rm -f "$_cl_f.run" 2>/dev/null
  return 0
}

manager_leaked() {
  _ml_out=$(pm path com.rifsxd.ksunext 2>/dev/null)
  _ml_st=$?
  if [ "$_ml_st" -eq 0 ] && [ -n "$_ml_out" ]; then
    return 0
  fi
  if [ "$_ml_st" -eq 1 ] && [ -z "$_ml_out" ]; then
    return 1
  fi
  # pm missing or failed unexpectedly: fail closed, keep reporting leaked.
  return 0
}

host_hidden() {
  _hh_host=$(getprop ro.build.host 2>/dev/null) || return 1
  [ "$_hh_host" = "c5-build-66.bj.xiaomi.com" ]
}

publish_state() {
  _ps_force=${1:-}
  if manager_leaked; then
    _ps_manager=visible
  else
    _ps_manager=hidden
  fi

  _ps_usb=on
  _ps_adb=$(settings get global adb_enabled 2>/dev/null)
  _ps_ast=$?
  _ps_adb=$(printf '%s' "$_ps_adb" | tr -d '\r\n')
  if [ "$_ps_ast" -eq 0 ] && [ "$_ps_adb" = "0" ]; then
    _ps_usb=off
  fi

  _ps_props=raw
  _ps_dump=$(getprop 2>/dev/null)
  _ps_dst=$?
  if [ "$_ps_dst" -eq 0 ] && [ -n "$_ps_dump" ] && host_hidden; then
    if ! printf '%s\n' "$_ps_dump" | grep -q 'ro\.xiaomi\.eu\.'; then
      _ps_props=clean
    fi
  fi

  if [ -f "$BANK" ]; then
    _ps_bank=on
  else
    _ps_bank=off
  fi

  _ps_body="v=1
manager=$_ps_manager
usb=$_ps_usb
props=$_ps_props
bank=$_ps_bank"

  if [ -z "$_ps_force" ] && [ -f "$DECK_STATE" ]; then
    _ps_oldts=$(grep -c '^ts=[0-9][0-9]*$' "$DECK_STATE" 2>/dev/null)
    _ps_old=$(grep -v '^ts=' "$DECK_STATE" 2>/dev/null)
    if [ "$_ps_oldts" = "1" ] && [ "$_ps_old" = "$_ps_body" ]; then
      return 0
    fi
  fi

  _ps_ts=$(date +%s 2>/dev/null)
  [ -n "$_ps_ts" ] || _ps_ts=0
  _ps_content="v=1
ts=$_ps_ts
manager=$_ps_manager
usb=$_ps_usb
props=$_ps_props
bank=$_ps_bank"

  mkdir -p "$(dirname "$DECK_STATE")" 2>/dev/null
  _ps_tmp="$DECK_STATE.tmp.$$"
  if ! printf '%s\n' "$_ps_content" > "$_ps_tmp" 2>/dev/null; then
    rm -f "$_ps_tmp" 2>/dev/null
    return 1
  fi
  chmod 666 "$_ps_tmp" 2>/dev/null
  if [ -n "${APPUID:-}" ]; then
    chown "$APPUID:$APPUID" "$_ps_tmp" 2>/dev/null
  fi
  restorecon "$_ps_tmp" 2>/dev/null
  if ! mv -f "$_ps_tmp" "$DECK_STATE" 2>/dev/null; then
    rm -f "$_ps_tmp" 2>/dev/null
    return 1
  fi
  restorecon "$DECK_STATE" 2>/dev/null
  return 0
}

_dir_ino() {
  ls -di "$1" 2>/dev/null | awk '{print $1}'
}

_stop_watch() {
  _sw_pid=$(cat "$WATCH_PID" 2>/dev/null)
  _sw_killed=0
  if [ -n "$_sw_pid" ] && kill -0 "$_sw_pid" 2>/dev/null; then
    if [ ! -r "/proc/$_sw_pid/cmdline" ] || tr '\0' ' ' 2>/dev/null < "/proc/$_sw_pid/cmdline" | grep -q 'inotifyd'; then
      kill "$_sw_pid" 2>/dev/null
      _sw_killed=1
    fi
  fi
  if [ "$_sw_killed" = 1 ]; then
    wait "$_sw_pid" 2>/dev/null
  fi
  rm -f "$WATCH_PID" 2>/dev/null
}

start_watch() {
  [ -d "$FDIR" ] || return 1
  command -v inotifyd >/dev/null 2>&1 || return 1
  _sw_dir=$(dirname "$WATCH_FIFO")
  mkdir -p "$_sw_dir" 2>/dev/null || return 1
  if [ ! -p "$WATCH_FIFO" ]; then
    rm -f "$WATCH_FIFO" 2>/dev/null
    mkfifo "$WATCH_FIFO" 2>/dev/null || return 1
  fi
  chmod 600 "$WATCH_FIFO" 2>/dev/null
  _stop_watch
  WATCH_INO=$(_dir_ino "$FDIR")
  # y: a finished rename (native UI). w: a file closed after a direct write (WebView UI).
  inotifyd - "$FDIR:yw" <> "$WATCH_FIFO" >&0 2>/dev/null &
  _sw_new=$!
  printf '%s\n' "$_sw_new" > "$WATCH_PID" 2>/dev/null
  return 0
}

# Only names the main loop claims: an unknown *_cmd file must not spin the loop.
_has_command() {
  for _hc_n in ping_cmd manager_trig usb_trig props_trig bank_trig keybox_cmd kbx_cmd oneclick_cmd; do
    [ -f "$FDIR/$_hc_n" ] && return 0
    [ -f "$FDIR/$_hc_n.run" ] && return 0
  done
  return 1
}

_watch_ok() {
  _wo_pid=$(cat "$WATCH_PID" 2>/dev/null)
  [ -n "$_wo_pid" ] && kill -0 "$_wo_pid" 2>/dev/null &&
    [ -p "$WATCH_FIFO" ] && [ "$(_dir_ino "$FDIR")" = "${WATCH_INO:-}" ]
}

# Returns 0 as soon as a command file is waiting, 1 after SECONDS.
# The files are the source of truth; a FIFO line only says "look again".
wait_event() {
  _we_timeout=${1:-5}
  case "$_we_timeout" in
    ''|0|*[!0-9]*) _we_timeout=5 ;;
  esac
  if ! _watch_ok && ! start_watch; then
    _has_command && return 0
    sleep "$_we_timeout"
    return 1
  fi
  # Look after the watcher is up, so a command written before it is not missed.
  _has_command && return 0
  if ! exec 3<> "$WATCH_FIFO"; then
    sleep "$_we_timeout"
    return 1
  fi
  _we_end=$(( $(date +%s) + _we_timeout ))
  _we_left=$_we_timeout
  _we_ret=1
  while [ "$_we_left" -gt 0 ] && IFS= read -r -t "$_we_left" _we_line <&3; do
    if _has_command; then _we_ret=0; break; fi
    _we_left=$((_we_end - $(date +%s)))
  done
  exec 3>&-
  return "$_we_ret"
}

_record_hidden() {
  _rh_pkg=$1
  [ -n "$_rh_pkg" ] || return 0
  mkdir -p "$(dirname "$DECK_HIDDEN")" 2>/dev/null
  if [ -f "$DECK_HIDDEN" ] && grep -Fqx "$_rh_pkg" "$DECK_HIDDEN" 2>/dev/null; then
    return 0
  fi
  printf '%s\n' "$_rh_pkg" >> "$DECK_HIDDEN" 2>/dev/null
}

# Manager, root detectors and root tools. The manager must stay first.
HIDE_PKGS="com.rifsxd.ksunext
com.joeykrim.rootcheck
com.reveny.nativecheck
io.github.a13e300.ksuwebui
io.github.muntashirakon.AppManager
com.mixplorer.beta
com.xayah.databackup.foss
com.aistra.hail
com.microsoft.appmanager"

# Android kills an app when its enabled setting changes, even from default to
# enabled, so only enable the control app when it is really disabled.
keep_control_app() {
  pm unhide com.local.ctrldeck >/dev/null 2>&1
  if pm list packages -d com.local.ctrldeck 2>/dev/null | grep -qx 'package:com.local.ctrldeck'; then
    pm enable --user 0 com.local.ctrldeck >/dev/null 2>&1
  fi
}

hide_root_apps() {
  # Manager already hidden with no record: 9.4 hid the whole list, so own it all.
  if [ ! -f "$DECK_HIDDEN" ] && ! manager_leaked; then
    printf '%s\n' "$HIDE_PKGS" > "$DECK_HIDDEN" 2>/dev/null
  fi
  for _hp in $HIDE_PKGS; do
    _hv=0
    pm path "$_hp" >/dev/null 2>&1 && _hv=1
    if pm hide "$_hp" >/dev/null 2>&1 && [ "$_hv" = 1 ]; then _record_hidden "$_hp"; fi
  done
  pm disable-user --user 0 com.rifsxd.ksunext >/dev/null 2>&1
  pm disable-user --user 0 com.reveny.nativecheck >/dev/null 2>&1
  keep_control_app
}

show_manager() {
  # The manager always comes back, whatever the record says.
  pm enable com.rifsxd.ksunext >/dev/null 2>&1
  _sm_mgr=1
  pm unhide com.rifsxd.ksunext >/dev/null 2>&1 || _sm_mgr=0
  # No record means an upgrade from 9.4: restore its whole list.
  _sm_list=$HIDE_PKGS
  [ -f "$DECK_HIDDEN" ] && _sm_list=$(tr -d '\r' < "$DECK_HIDDEN")
  _sm_fail=
  for _sm_pkg in $_sm_list; do
    [ "$_sm_pkg" = com.rifsxd.ksunext ] && [ "$_sm_mgr" = 1 ] && continue
    if pm unhide "$_sm_pkg" >/dev/null 2>&1; then
      [ "$_sm_pkg" = com.reveny.nativecheck ] && pm enable --user 0 "$_sm_pkg" >/dev/null 2>&1
    else
      _sm_fail="$_sm_fail$_sm_pkg
"
    fi
  done
  if [ ! -f "$DECK_HIDDEN" ] || [ -z "$_sm_fail" ]; then
    rm -f "$DECK_HIDDEN" 2>/dev/null
  else
    printf '%s' "$_sm_fail" > "$DECK_HIDDEN" 2>/dev/null
  fi
  keep_control_app
}