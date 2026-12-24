#!/bin/sh
set -u

ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)
LIB="$ROOT/module/lib.sh"
SERVICE="$ROOT/module/service.sh"

T=$(mktemp -d "${TMPDIR:-/tmp}/ctrldeck-daemon-test.XXXXXX") || exit 1
BIN="$T/bin"
mkdir -p "$BIN"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

assert_eq() {
  [ "$1" = "$2" ] || fail "$3: expected [$2] got [$1]"
}

assert_file_line() {
  grep -Fqx -- "$2" "$1" 2>/dev/null || fail "$3: missing line [$2] in $1"
}

assert_contains() {
  grep -Fq -- "$2" "$1" 2>/dev/null || fail "$3: missing [$2] in $1"
}

assert_not_contains() {
  grep -Fq -- "$2" "$1" 2>/dev/null && fail "$3: unexpected [$2] in $1"
  return 0
}

stop_test_watch() {
  if [ -f "$T/watch.pid" ]; then
    _pid=$(cat "$T/watch.pid" 2>/dev/null)
    if [ -n "$_pid" ]; then
      kill "$_pid" 2>/dev/null
      wait "$_pid" 2>/dev/null
    fi
  fi
  rm -f "$T/watch.pid" "$T/watch.fifo"
}

cleanup() {
  if [ -n "${DAEMON_PID:-}" ]; then
    kill "$DAEMON_PID" 2>/dev/null
    wait "$DAEMON_PID" 2>/dev/null
  fi
  if [ -n "${BG_PID:-}" ]; then
    kill "$BG_PID" 2>/dev/null
  fi
  if [ -f "$T/inotifyd.log" ]; then
    while read -r _p _d; do
      [ -n "$_p" ] && kill "$_p" 2>/dev/null
    done < "$T/inotifyd.log"
  fi
  rm -rf "$T"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
trap 'exit 129' HUP

cat > "$BIN/pm" <<'EOF'
#!/bin/sh
[ -n "${PM_DIR:-}" ] && printf 'pm %s\n' "$*" >> "$PM_DIR/pm.log"
case "${1:-}" in
  path)
    if [ -n "${FAKE_PM_ERROR:-}" ]; then exit 2; fi
    _pkg=${2:-}
    if grep -Fqx "$_pkg" "$PM_DIR/installed" 2>/dev/null && ! grep -Fqx "$_pkg" "$PM_DIR/hidden" 2>/dev/null; then
      printf 'package:/data/app/%s/base.apk\n' "$_pkg"
      exit 0
    fi
    exit 1
    ;;
  hide)
    if [ -n "${FAKE_PM_ERROR:-}" ]; then exit 2; fi
    _pkg=${2:-}
    if grep -Fqx "$_pkg" "$PM_DIR/installed" 2>/dev/null; then
      grep -Fqx "$_pkg" "$PM_DIR/hidden" 2>/dev/null || printf '%s\n' "$_pkg" >> "$PM_DIR/hidden"
      exit 0
    fi
    exit 1
    ;;
  unhide)
    if [ -n "${FAKE_PM_ERROR:-}" ]; then exit 2; fi
    _pkg=${2:-}
    if [ -f "$PM_DIR/fail_unhide" ] && grep -Fqx "$_pkg" "$PM_DIR/fail_unhide" 2>/dev/null; then
      exit 1
    fi
    if [ -f "$PM_DIR/hidden" ]; then
      grep -Fvx "$_pkg" "$PM_DIR/hidden" > "$PM_DIR/hidden.tmp" 2>/dev/null
      mv -f "$PM_DIR/hidden.tmp" "$PM_DIR/hidden"
    fi
    exit 0
    ;;
  list)
    # list packages -d <name>
    grep -Fx "${4:-}" "$PM_DIR/disabled" 2>/dev/null | sed 's/^/package:/'
    exit 0
    ;;
  *)
    exit 0
    ;;
esac
EOF

cat > "$BIN/settings" <<'EOF'
#!/bin/sh
case "${FAKE_SETTINGS_MODE:-}" in
  empty) exit 0 ;;
  fail) exit 2 ;;
esac
case "${1:-}" in
  get)
    if [ -f "$SETTINGS_DIR/adb_enabled" ]; then
      cat "$SETTINGS_DIR/adb_enabled"
    else
      printf '0\n'
    fi
    ;;
  put)
    printf '%s\n' "${4:-}" > "$SETTINGS_DIR/adb_enabled"
    ;;
esac
exit 0
EOF

cat > "$BIN/getprop" <<'EOF'
#!/bin/sh
case "${FAKE_GETPROP_MODE:-}" in
  fail) exit 2 ;;
  empty) exit 0 ;;
esac
host=$(cat "$GETPROP_DIR/host" 2>/dev/null)
if [ "$#" -ge 1 ]; then
  case "$1" in
    sys.boot_completed) printf '1\n' ;;
    ro.build.host) printf '%s\n' "$host" ;;
  esac
  exit 0
fi
printf '[ro.build.host]: [%s]\n' "$host"
if [ -f "$GETPROP_DIR/eu" ]; then
  cat "$GETPROP_DIR/eu"
fi
exit 0
EOF

cat > "$BIN/inotifyd" <<'EOF'
#!/bin/sh
[ -n "${FAKE_INOTIFYD_LOG:-}" ] && printf '%s %s\n' "$$" "${2:-}" >> "$FAKE_INOTIFYD_LOG"
case "${1:-}" in
  -) ;;
  *) exit 1 ;;
esac
spec=${2:-}
dir=${spec%:*}
[ -d "$dir" ] || exit 1
ino=$(ls -di "$dir" 2>/dev/null | awk '{print $1}')
seen="${FAKE_INOTIFYD_STATE}.$$"
: > "$seen" 2>/dev/null
for f in $(ls -A "$dir" 2>/dev/null); do
  printf '%s\n' "$f" >> "$seen"
done
while :; do
  [ -d "$dir" ] || exit 0
  cur=$(ls -di "$dir" 2>/dev/null | awk '{print $1}')
  [ "$cur" = "$ino" ] || exit 0
  for f in $(ls -A "$dir" 2>/dev/null); do
    if ! grep -Fqx "$f" "$seen" 2>/dev/null; then
      printf '%s\n' "$f" >> "$seen"
      printf 'y\t%s\t%s\n' "$dir" "$f"
      if [ -n "${FAKE_INOTIFYD_EV_LOG:-}" ]; then
        printf '%s/%s\n' "$dir" "$f" >> "$FAKE_INOTIFYD_EV_LOG"
      fi
    fi
  done
  /bin/sleep 0.05
done
EOF

cat > "$BIN/restorecon" <<'EOF'
#!/bin/sh
[ -n "${RESTORECON_LOG:-}" ] && printf '%s\n' "$*" >> "$RESTORECON_LOG"
exit 0
EOF

cat > "$BIN/mv" <<'EOF'
#!/bin/sh
/bin/mv "$@" || exit $?
for last in "$@"; do :; done
if [ -n "${FAKE_KBX_HOOK_FDIR:-}" ] && [ "$last" = "${FAKE_KBX_HOOK_MV_TARGET:-}" ] && [ ! -f "${FAKE_KBX_HOOK_FLAG:-/nonexistent}" ]; then
  : > "$FAKE_KBX_HOOK_FLAG"
  printf '+a\n' >> "$FAKE_KBX_HOOK_FDIR/keybox_cmd"
  : > "$FAKE_KBX_HOOK_FDIR/ping_cmd"
fi
exit 0
EOF

cat > "$BIN/sleep" <<'EOF'
#!/bin/sh
if [ "$1" = "4" ] && [ -n "${FAKE_SKIP_BOOT_SLEEP:-}" ]; then exit 0; fi
exec /bin/sleep "$@"
EOF

cat > "$BIN/am" <<'EOF'
#!/bin/sh
exit 0
EOF

cat > "$BIN/resetprop" <<'EOF'
#!/bin/sh
exit 0
EOF

chmod 755 "$BIN"/*

export PATH="$BIN:$PATH"
export FDIR="$T/files"
export DECK_STATE="$T/files/deck_state"
export BANK="$T/.bank_mode"
export TARGET="$T/tricky_store/target.txt"
export DECK_HIDDEN="$T/.deck_hidden"
export DECK_WATCH_FIFO="$T/watch.fifo"
export DECK_WATCH_PID="$T/watch.pid"
export APPUID="$(id -u)"
export APP_DATA="$T/appdata"
export PM_DIR="$T/pm"
export SETTINGS_DIR="$T/settings"
export GETPROP_DIR="$T/getprop"
export FAKE_INOTIFYD_STATE="$T/inotifyd"
export FAKE_INOTIFYD_LOG="$T/inotifyd.log"
export FAKE_INOTIFYD_EV_LOG="$T/inotifyd.ev"
export RESTORECON_LOG="$T/restorecon.log"
export LOG="$T/daemon.log"
export RP="$BIN/resetprop"
export ORIG="$T/.eu_orig"
export OFF="$T/.eu_off"
export PIDF="$T/ctrldeck.pid"
export KBX_DST="$T/tricky_store/keybox.xml"
export KBX_DIR="$T/tricky_store"
export KBX_BACKUP_DIR="$T/keybox_backups"
export ZN="$T/no_zn"
export SUS="$T/no_sus"
export BRENE_DIR="$T/no_brene"
export BRENE_ALT="$T/no_brene_alt"
export HIDE_EU_MOD="$T/no_hide_eu_mod"
export FAKE_SKIP_BOOT_SLEEP=1

reset_state() {
  stop_test_watch
  if [ -n "${DAEMON_PID:-}" ]; then
    kill "$DAEMON_PID" 2>/dev/null
    wait "$DAEMON_PID" 2>/dev/null
    DAEMON_PID=""
  fi
  rm -rf "$T/files" "$T/tricky_store" "$T/pm" "$T/settings" "$T/getprop" "$T/inotifyd" "$T/appdata" "$T/keybox_backups"
  rm -f "$T/.bank_mode" "$T/.eu_off" "$T/.eu_orig" "$T/.deck_hidden" "$T/ctrldeck.pid" "$T/daemon.log" "$T/restorecon.log" "$T/inotifyd.log" "$T/inotifyd.ev" "$T/.kbx_hook_done" "$T/claim_test" "$T/claim_test.run"
  mkdir -p "$T/files" "$T/tricky_store" "$T/pm" "$T/settings" "$T/getprop" "$T/inotifyd" "$T/appdata"
  : > "$T/pm/installed"
  : > "$T/pm/hidden"
  printf '0\n' > "$T/settings/adb_enabled"
  printf 'c5-build-66.bj.xiaomi.com\n' > "$T/getprop/host"
  : > "$T/getprop/eu"
  : > "$T/restorecon.log"
  : > "$T/inotifyd.log"
  : > "$T/inotifyd.ev"
  : > "$T/daemon.log"
  unset FAKE_PM_ERROR FAKE_SETTINGS_MODE FAKE_GETPROP_MODE FAKE_KBX_HOOK_FDIR FAKE_KBX_HOOK_MV_TARGET FAKE_KBX_HOOK_FLAG
}

wait_for_file() {
  _wf_file=$1
  _wf_tries=${2:-60}
  _wf_i=0
  while [ ! -f "$_wf_file" ] && [ "$_wf_i" -lt "$_wf_tries" ]; do
    /bin/sleep 0.1
    _wf_i=$((_wf_i + 1))
  done
  [ -f "$_wf_file" ] || fail "timeout waiting for file $1"
}

wait_for_not_file() {
  _wnf_file=$1
  _wnf_tries=${2:-60}
  _wnf_i=0
  while [ -f "$_wnf_file" ] && [ "$_wnf_i" -lt "$_wnf_tries" ]; do
    /bin/sleep 0.1
    _wnf_i=$((_wnf_i + 1))
  done
  [ ! -f "$_wnf_file" ] || fail "timeout waiting for removal of $1"
}

wait_for_line() {
  _wl_file=$1
  _wl_line=$2
  _wl_tries=${3:-80}
  _wl_i=0
  while ! grep -Fqx -- "$_wl_line" "$_wl_file" 2>/dev/null; do
    if [ "$_wl_i" -ge "$_wl_tries" ]; then
      fail "timeout waiting for [$2] in $1"
    fi
    /bin/sleep 0.1
    _wl_i=$((_wl_i + 1))
  done
}

wait_for_grep() {
  _wg_file=$1
  _wg_pat=$2
  _wg_tries=${3:-80}
  _wg_i=0
  while ! grep -Fq -- "$_wg_pat" "$_wg_file" 2>/dev/null; do
    if [ "$_wg_i" -ge "$_wg_tries" ]; then
      fail "timeout waiting for [$2] in $1"
    fi
    /bin/sleep 0.1
    _wg_i=$((_wg_i + 1))
  done
}

start_daemon() {
  sh "$SERVICE" > "$T/daemon.out" 2> "$T/daemon.err" &
  DAEMON_PID=$!
}

stop_daemon() {
  if [ -n "${DAEMON_PID:-}" ]; then
    kill "$DAEMON_PID" 2>/dev/null
    wait "$DAEMON_PID" 2>/dev/null
    DAEMON_PID=""
  fi
  stop_test_watch
}

[ -f "$LIB" ] || fail "missing lib.sh"
[ -f "$SERVICE" ] || fail "missing service.sh"

# Sourcing lib.sh must have no side effects.
SIDE="$T/side_effect"
before_entries=$(ls -A "$T" | sort)
( . "$LIB" ) || fail "sourcing lib.sh failed"
after_entries=$(ls -A "$T" | sort)
assert_eq "$after_entries" "$before_entries" "sourcing lib.sh changed temp directory"
[ ! -f "$SIDE" ] || fail "sourcing lib.sh created a side-effect file"

. "$LIB"

# Case: publish_state happy path (pm path fails, adb=0, host hidden, no eu prop).
reset_state
publish_state || fail "publish_state failed"
[ -f "$DECK_STATE" ] || fail "deck_state not created"
assert_file_line "$DECK_STATE" "v=1" "deck_state v"
grep -Eq '^ts=[0-9]+$' "$DECK_STATE" || fail "deck_state ts missing"
assert_file_line "$DECK_STATE" "manager=hidden" "deck_state manager"
assert_file_line "$DECK_STATE" "usb=off" "deck_state usb"
assert_file_line "$DECK_STATE" "props=clean" "deck_state props"
assert_file_line "$DECK_STATE" "bank=off" "deck_state bank"
_mode=$(stat -f %Lp "$DECK_STATE" 2>/dev/null || stat -c %a "$DECK_STATE" 2>/dev/null)
assert_eq "$_mode" "666" "deck_state mode"
_owner=$(stat -f %u "$DECK_STATE" 2>/dev/null || stat -c %u "$DECK_STATE" 2>/dev/null)
assert_eq "$_owner" "$APPUID" "deck_state owner"
assert_contains "$RESTORECON_LOG" "deck_state" "restorecon called for deck_state"

# Case: one eu prop left -> props=raw.
reset_state
printf '[ro.xiaomi.eu.x]: [1]\n' > "$T/getprop/eu"
publish_state || fail "publish_state eu failed"
assert_file_line "$DECK_STATE" "props=raw" "eu prop raw"
assert_file_line "$DECK_STATE" "manager=hidden" "eu prop manager unchanged"

# Case: publish_state twice without force must not rewrite; force must rewrite.
reset_state
publish_state || fail "publish_state initial failed"
_mtime1=$(stat -f %m "$DECK_STATE" 2>/dev/null || stat -c %Y "$DECK_STATE" 2>/dev/null)
_inode1=$(ls -i "$DECK_STATE" | awk '{print $1}')
/bin/sleep 1
publish_state || fail "publish_state repeated failed"
_mtime2=$(stat -f %m "$DECK_STATE" 2>/dev/null || stat -c %Y "$DECK_STATE" 2>/dev/null)
_inode2=$(ls -i "$DECK_STATE" | awk '{print $1}')
assert_eq "$_mtime2" "$_mtime1" "unchanged publish rewrote mtime"
assert_eq "$_inode2" "$_inode1" "unchanged publish replaced file"
/bin/sleep 1
publish_state force || fail "publish_state force failed"
_mtime3=$(stat -f %m "$DECK_STATE" 2>/dev/null || stat -c %Y "$DECK_STATE" 2>/dev/null)
[ "$_mtime3" != "$_mtime1" ] || fail "forced publish did not rewrite"

# Case: fail-closed checks publish visible/on/raw; only bank follows the flag.
reset_state
: > "$BANK"
FAKE_PM_ERROR=1 FAKE_SETTINGS_MODE=empty FAKE_GETPROP_MODE=fail publish_state force || fail "publish_state fail-closed failed"
assert_file_line "$DECK_STATE" "manager=visible" "fail-closed manager"
assert_file_line "$DECK_STATE" "usb=on" "fail-closed usb"
assert_file_line "$DECK_STATE" "props=raw" "fail-closed props"
assert_file_line "$DECK_STATE" "bank=on" "bank flag"
reset_state
FAKE_PM_ERROR=1 FAKE_SETTINGS_MODE=fail FAKE_GETPROP_MODE=empty publish_state force || fail "publish_state fail-closed 2 failed"
assert_file_line "$DECK_STATE" "manager=visible" "fail-closed manager 2"
assert_file_line "$DECK_STATE" "usb=on" "fail-closed usb 2"
assert_file_line "$DECK_STATE" "props=raw" "fail-closed props 2"
assert_file_line "$DECK_STATE" "bank=off" "bank flag absent"

# Case: claim A then B, and a leftover .run is handled once.
reset_state
_cl="$T/claim_test"
printf 'A\n' > "$_cl"
_out=$(claim "$_cl") || fail "claim A returned nonzero"
assert_eq "$_out" "A" "claim A content"
[ ! -f "$_cl" ] && [ ! -f "$_cl.run" ] || fail "claim A left file behind"
printf 'B\n' > "$_cl"
_out=$(claim "$_cl") || fail "claim B returned nonzero"
assert_eq "$_out" "B" "claim B content"
if claim "$_cl" >/dev/null 2>&1; then fail "claim on absent returned success"; fi
printf 'OLD\n' > "$_cl.run"
_out=$(claim "$_cl") || fail "claim leftover .run failed"
assert_eq "$_out" "OLD" "claim leftover content"
if claim "$_cl" >/dev/null 2>&1; then fail "claim replayed leftover .run"; fi
printf 'OLD2\n' > "$_cl.run"
printf 'NEW\n' > "$_cl"
_out=$(claim "$_cl") || fail "claim leftover+new failed"
assert_eq "$_out" "OLD2" "claim leftover before new"
_out=$(claim "$_cl") || fail "claim new after leftover failed"
assert_eq "$_out" "NEW" "claim new after leftover"

# Case: hide_root_apps records only what it hid, dedupes, show restores it.
reset_state
printf '%s\n' com.rifsxd.ksunext com.joeykrim.rootcheck com.mixplorer.beta > "$T/pm/installed"
hide_root_apps || fail "hide_root_apps failed"
[ -f "$DECK_HIDDEN" ] || fail "hide_root_apps did not write .deck_hidden"
assert_eq "$(wc -l < "$DECK_HIDDEN" | tr -d ' ')" "3" "hidden list count"
assert_file_line "$DECK_HIDDEN" "com.rifsxd.ksunext" "hidden manager"
assert_file_line "$DECK_HIDDEN" "com.joeykrim.rootcheck" "hidden rootcheck"
assert_file_line "$DECK_HIDDEN" "com.mixplorer.beta" "hidden mixplorer"
assert_contains "$T/pm/pm.log" "pm disable-user --user 0 com.rifsxd.ksunext" "manager disable-user"
hide_root_apps || fail "repeat hide_root_apps failed"
assert_eq "$(wc -l < "$DECK_HIDDEN" | tr -d ' ')" "3" "repeated hide duplicates"
assert_eq "$(sort -u "$DECK_HIDDEN" | wc -l | tr -d ' ')" "3" "repeated hide unique count"
: > "$T/pm/pm.log"
show_manager || fail "show_manager failed"
assert_contains "$T/pm/pm.log" "pm unhide com.rifsxd.ksunext" "show unhide manager"
assert_contains "$T/pm/pm.log" "pm unhide com.joeykrim.rootcheck" "show unhide rootcheck"
assert_contains "$T/pm/pm.log" "pm unhide com.mixplorer.beta" "show unhide mixplorer"
assert_eq "$(grep -F 'pm unhide ' "$T/pm/pm.log" | grep -Fv 'pm unhide com.local.ctrldeck' | wc -l | tr -d ' ')" "3" "show unhide exactly 3 apps"
assert_contains "$T/pm/pm.log" "pm enable com.rifsxd.ksunext" "show enable manager"
# Enabling an app that is not disabled makes Android kill it while in use.
assert_not_contains "$T/pm/pm.log" "pm enable --user 0 com.local.ctrldeck" "control app enabled again"
printf '%s\n' com.local.ctrldeck > "$T/pm/disabled"
keep_control_app
assert_contains "$T/pm/pm.log" "pm enable --user 0 com.local.ctrldeck" "disabled control app comes back"
rm -f "$T/pm/disabled"
[ ! -f "$DECK_HIDDEN" ] || fail "show_manager did not remove .deck_hidden when all unhides succeeded"

# Case: already hidden by the user is not recorded.
reset_state
printf '%s\n' com.rifsxd.ksunext com.joeykrim.rootcheck com.reveny.nativecheck > "$T/pm/installed"
printf '%s\n' com.joeykrim.rootcheck > "$T/pm/hidden"
hide_root_apps || fail "hide_root_apps with user-hidden app failed"
assert_file_line "$DECK_HIDDEN" "com.rifsxd.ksunext" "hidden visible manager"
assert_file_line "$DECK_HIDDEN" "com.reveny.nativecheck" "hidden visible nativecheck"
assert_not_contains "$DECK_HIDDEN" "com.joeykrim.rootcheck" "user-hidden app must not be recorded"
assert_eq "$(wc -l < "$DECK_HIDDEN" | tr -d ' ')" "2" "user-hidden app count"

# Case: failed un-hide keeps only the failed entries and keeps the file.
reset_state
printf '%s\n' com.rifsxd.ksunext com.joeykrim.rootcheck > "$T/pm/installed"
printf '%s\n' com.rifsxd.ksunext com.joeykrim.rootcheck > "$DECK_HIDDEN"
printf '%s\n' com.joeykrim.rootcheck > "$T/pm/fail_unhide"
show_manager || fail "show_manager partial failure failed"
[ -f "$DECK_HIDDEN" ] || fail "show_manager removed file despite failure"
assert_eq "$(cat "$DECK_HIDDEN")" "com.joeykrim.rootcheck" "failed unhide kept"
rm -f "$T/pm/fail_unhide"
show_manager || fail "show_manager retry failed"
[ ! -f "$DECK_HIDDEN" ] || fail "show_manager did not remove file after retry"

# Case: upgrade without .deck_hidden un-hides all 9 old list entries.
reset_state
show_manager || fail "show_manager upgrade failed"
for _pkg in com.rifsxd.ksunext com.joeykrim.rootcheck com.reveny.nativecheck io.github.a13e300.ksuwebui io.github.muntashirakon.AppManager com.mixplorer.beta com.xayah.databackup.foss com.aistra.hail com.microsoft.appmanager; do
  assert_contains "$T/pm/pm.log" "pm unhide $_pkg" "upgrade unhide $_pkg"
done
assert_eq "$(grep -F 'pm unhide ' "$T/pm/pm.log" | grep -Fv 'pm unhide com.local.ctrldeck' | wc -l | tr -d ' ')" "9" "upgrade unhide count"
[ ! -f "$DECK_HIDDEN" ] || fail "upgrade show_manager created .deck_hidden"

# Case: the manager comes back even when the record does not name it,
# and nativecheck is enabled again after being disabled.
reset_state
printf '%s\n' com.rifsxd.ksunext com.reveny.nativecheck > "$T/pm/installed"
cp "$T/pm/installed" "$T/pm/hidden"
printf '%s\n' com.reveny.nativecheck > "$DECK_HIDDEN"
show_manager || fail "show_manager without manager in record failed"
[ ! -s "$T/pm/hidden" ] || fail "manager or nativecheck still hidden"
assert_contains "$T/pm/pm.log" "pm enable --user 0 com.reveny.nativecheck" "nativecheck enabled again"

# Case: 9.4 left the manager hidden without a record; hiding again must own the whole list.
reset_state
printf '%s\n' com.rifsxd.ksunext com.joeykrim.rootcheck com.aistra.hail > "$T/pm/installed"
printf '%s\n' com.rifsxd.ksunext com.joeykrim.rootcheck > "$T/pm/hidden"
hide_root_apps || fail "hide_root_apps after upgrade failed"
show_manager || fail "show_manager after upgrade hide failed"
[ ! -s "$T/pm/hidden" ] || fail "apps hidden by 9.4 were not restored"

# Case: an unknown *_cmd or *_trig file never wakes the loop (it would spin forever).
reset_state
: > "$FDIR/other_cmd"
: > "$FDIR/other_trig"
_start_ts=$(date +%s)
wait_event 2
assert_eq "$?" "1" "wait_event on unknown command files"
[ $(($(date +%s) - _start_ts)) -ge 1 ] || fail "wait_event spun on an unknown command file"
stop_test_watch

# Case: wait_event wakes within 1 second on ping_cmd.
reset_state
start_watch || fail "start_watch failed"
[ -p "$WATCH_FIFO" ] || fail "watch FIFO missing"
_fifo_mode=$(stat -f %Lp "$WATCH_FIFO" 2>/dev/null || stat -c %a "$WATCH_FIFO" 2>/dev/null)
assert_eq "$_fifo_mode" "600" "watch FIFO mode"
( wait_event 5; printf '%s\n' "$?" > "$T/we_ping.status" ) &
BG_PID=$!
/bin/sleep 0.3
: > "$FDIR/ping_cmd"
_i=0
while kill -0 "$BG_PID" 2>/dev/null && [ "$_i" -lt 10 ]; do
  /bin/sleep 0.1
  _i=$((_i + 1))
done
if kill -0 "$BG_PID" 2>/dev/null; then
  fail "wait_event did not wake within 1 second on ping_cmd"
fi
wait "$BG_PID" 2>/dev/null
BG_PID=""
[ -f "$T/we_ping.status" ] || fail "wait_event status not recorded"
assert_eq "$(cat "$T/we_ping.status")" "0" "wait_event ping status"
stop_test_watch

# Case: wait_event ignores deck_state-only event and waits out timeout.
reset_state
start_watch || fail "start_watch (deck_state) failed"
/bin/sleep 0.3
: > "$DECK_STATE"
/bin/sleep 0.3
assert_contains "$FAKE_INOTIFYD_EV_LOG" "deck_state" "fake watcher did not emit deck_state"
_start_ts=$(date +%s)
wait_event 3 || true
_end_ts=$(date +%s)
_elapsed=$((_end_ts - _start_ts))
[ "$_elapsed" -ge 2 ] || fail "wait_event woke on deck_state only (elapsed ${_elapsed}s)"
stop_test_watch

# Case: directory deleted and recreated -> watcher restarts and command is received in 5s.
reset_state
start_watch || fail "start_watch (recreate) failed"
_old_wpid=$(cat "$WATCH_PID")
/bin/sleep 0.3
rm -rf "$FDIR"
mkdir -p "$FDIR"
/bin/sleep 0.2
( wait_event 5; printf '%s\n' "$?" > "$T/we_recreate.status" ) &
BG_PID=$!
/bin/sleep 0.3
: > "$FDIR/usb_trig"
_i=0
while kill -0 "$BG_PID" 2>/dev/null && [ "$_i" -lt 20 ]; do
  /bin/sleep 0.1
  _i=$((_i + 1))
done
if kill -0 "$BG_PID" 2>/dev/null; then
  fail "wait_event did not receive command after directory recreate within 5s"
fi
wait "$BG_PID" 2>/dev/null
BG_PID=""
[ -f "$T/we_recreate.status" ] || fail "recreate wait_event status not recorded"
assert_eq "$(cat "$T/we_recreate.status")" "0" "recreate wait_event status"
_new_wpid=$(cat "$WATCH_PID" 2>/dev/null)
[ -n "$_new_wpid" ] || fail "no watcher pid after recreate"
[ "$_new_wpid" != "$_old_wpid" ] || fail "watcher was not restarted after recreate"
if kill -0 "$_old_wpid" 2>/dev/null; then
  fail "old watcher still alive after recreate"
fi
stop_test_watch

# Case: start_watch twice replaces the old watcher (no stacking, also across daemon restart).
reset_state
start_watch || fail "start_watch once failed"
_pid1=$(cat "$WATCH_PID")
start_watch || fail "start_watch twice failed"
_pid2=$(cat "$WATCH_PID")
[ "$_pid1" != "$_pid2" ] || fail "start_watch did not replace watcher pid"
if kill -0 "$_pid1" 2>/dev/null; then
  fail "start_watch left old inotifyd running"
fi
kill -0 "$_pid2" 2>/dev/null || fail "start_watch new watcher not running"
stop_test_watch

# Case: watcher unavailable simply waits out the timeout.
reset_state
: > "$T/blocker"
WATCH_FIFO="$T/blocker/fifo"
WATCH_PID="$T/blocker/pid"
_start_ts=$(date +%s)
wait_event 2 || true
_end_ts=$(date +%s)
_elapsed=$((_end_ts - _start_ts))
[ "$_elapsed" -ge 1 ] || fail "wait_event did not wait out timeout when watcher unavailable"
WATCH_FIFO="$T/watch.fifo"
WATCH_PID="$T/watch.pid"
rm -f "$T/blocker"

# Case: keybox_cmd append while handling another command keeps both in order.
reset_state
: > "$TARGET"
export FAKE_KBX_HOOK_FDIR="$FDIR"
export FAKE_KBX_HOOK_MV_TARGET="$TARGET"
export FAKE_KBX_HOOK_FLAG="$T/.kbx_hook_done"
start_daemon
wait_for_file "$DECK_STATE"
printf '+b\n' > "$FDIR/keybox_cmd"
: > "$FDIR/ping_cmd"
wait_for_line "$TARGET" "b!" 80
wait_for_line "$TARGET" "a!" 80
_line_b=$(grep -Fnx 'b!' "$TARGET" | cut -d: -f1)
_line_a=$(grep -Fnx 'a!' "$TARGET" | cut -d: -f1)
[ -n "$_line_b" ] && [ -n "$_line_a" ] && [ "$_line_b" -le "$_line_a" ] || fail "keybox_cmd order wrong in target"
stop_daemon
unset FAKE_KBX_HOOK_FDIR FAKE_KBX_HOOK_MV_TARGET FAKE_KBX_HOOK_FLAG

# Case: boot with no .bank_mode and non-empty oneclick_sel must not enable bank mode.
reset_state
printf 'com.example.bank\n' > "$FDIR/oneclick_sel"
: > "$TARGET"
start_daemon
wait_for_file "$DECK_STATE"
[ ! -f "$BANK" ] || fail "boot enabled bank mode from oneclick_sel alone"
assert_not_contains "$T/pm/pm.log" "pm hide" "boot hid apps without bank flag"
[ -f "$FDIR/mstate" ] || fail "mstate not written"
[ ! -f "$FDIR/pstate" ] || fail "old pstate still written"
[ ! -f "$FDIR/bstate" ] || fail "old bstate still written"
_old_state=$(cat "$DECK_STATE")
/bin/sleep 1
: > "$FDIR/ping_cmd"
_i=0
while [ "$(cat "$DECK_STATE" 2>/dev/null)" = "$_old_state" ] && [ "$_i" -lt 40 ]; do
  /bin/sleep 0.1
  _i=$((_i + 1))
done
[ "$(cat "$DECK_STATE" 2>/dev/null)" != "$_old_state" ] || fail "ping_cmd did not force deck_state rewrite"
printf '1\n' > "$FDIR/usb_trig"
wait_for_line "$DECK_STATE" "usb=on" 60
assert_eq "$(cat "$T/settings/adb_enabled")" "1" "usb command updates adb setting"
stop_daemon

# Case: a daemon restart replaces the old watcher instead of stacking inotifyd.
reset_state
: > "$TARGET"
start_daemon
wait_for_file "$DECK_STATE"
_restart_old_wpid=$(cat "$WATCH_PID" 2>/dev/null)
[ -n "$_restart_old_wpid" ] || fail "daemon watcher pid missing before restart"
kill "$DAEMON_PID" 2>/dev/null
wait "$DAEMON_PID" 2>/dev/null
DAEMON_PID=""
kill -0 "$_restart_old_wpid" 2>/dev/null || fail "old watcher did not survive daemon kill for restart test"
rm -f "$DECK_STATE"
start_daemon
wait_for_file "$DECK_STATE"
_restart_new_wpid=$(cat "$WATCH_PID" 2>/dev/null)
[ -n "$_restart_new_wpid" ] || fail "daemon watcher pid missing after restart"
[ "$_restart_new_wpid" != "$_restart_old_wpid" ] || fail "daemon restart did not replace watcher"
if kill -0 "$_restart_old_wpid" 2>/dev/null; then
  fail "daemon restart left old watcher running"
fi
stop_daemon

# Static contract for service.sh integration.
assert_contains "$SERVICE" '. "$MODDIR/lib.sh"' "service sources lib.sh"
assert_contains "$SERVICE" 'wait_event 5' "service loop uses wait_event 5"
assert_contains "$SERVICE" 'claim "$MTRIG"' "manager command uses claim"
assert_contains "$SERVICE" 'claim "$UTRIG"' "usb command uses claim"
assert_contains "$SERVICE" 'claim "$PTRIG"' "props command uses claim"
assert_contains "$SERVICE" 'claim "$BTRIG"' "bank command uses claim"
assert_contains "$SERVICE" 'claim "$KBCMD"' "keybox command uses claim"
assert_contains "$SERVICE" 'claim "$KBXCMD"' "kbx command uses claim"
assert_contains "$SERVICE" 'claim "$OCCMD"' "oneclick command uses claim"
assert_contains "$SERVICE" 'claim "$PINGCMD"' "ping command uses claim"
assert_contains "$SERVICE" 'publish_state force' "ping forces publish"
assert_contains "$SERVICE" 'pub "$MSTATE"' "mstate kept for the watchdog"
assert_not_contains "$SERVICE" 'PSTATE' "old pstate left in service"
assert_not_contains "$SERVICE" 'BSTATE' "old bstate left in service"
assert_not_contains "$SERVICE" 'sleep 5' "old sleep 5 left in service"

printf 'PASS: daemon lib contract\n'