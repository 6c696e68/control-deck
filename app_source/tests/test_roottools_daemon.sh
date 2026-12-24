#!/bin/sh
set -eu

ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)
REPO=$(CDPATH='' cd -- "$ROOT/.." && pwd)
JAVA="$ROOT/src/com/local/ctrldeck"
LIB="$ROOT/module/lib.sh"
SERVICE="$ROOT/module/service.sh"
MANIFEST="$ROOT/AndroidManifest.xml"
ZIP="$REPO/modules/08_RootTools_app.zip"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

need() {
  file=$1
  pattern=$2
  label=$3
  grep -F "$pattern" "$file" >/dev/null 2>&1 || fail "$label missing [$pattern] in $file"
}

forbid() {
  file=$1
  pattern=$2
  label=$3
  grep -F "$pattern" "$file" >/dev/null 2>&1 && fail "$label still present [$pattern] in $file"
  return 0
}

need "$SERVICE" 'pm install -r "$MODDIR/Deck.apk"' "user-app install every boot"
need "$SERVICE" "/data/user/0/com.local.ctrldeck" "app UID path is CE user 0"
need "$LIB" 'pm hide "$_hp"' "hides every listed package"
need "$LIB" 'pm unhide com.rifsxd.ksunext' "absolute unhide"
need "$SERVICE" "manager_trig" "manager command file"
forbid "$SERVICE" "echo 10294" "hardcoded stale APPUID fallback"
forbid "$SERVICE" 'hidden=true' "racy dumpsys flip"
forbid "$SERVICE" ") &" "backgrounded daemon subshell"

# Each switch sends the state the user asked for, never "flip".
need "$JAVA/MainActivity.java" "toggle(on -> app.repo.send(StateRepo.Cmd.MANAGER, on))" "absolute manager command from UI"
need "$JAVA/MainActivity.java" "toggle(on -> app.repo.send(StateRepo.Cmd.USB, on))" "absolute usb command from UI"
need "$JAVA/MainActivity.java" "toggle(on -> app.repo.send(StateRepo.Cmd.PROPS, on))" "absolute props command from UI"

# Sticky bank mode for all root-check apps
need "$SERVICE" "oneclick_cmd" "oneclick command file"
need "$SERVICE" "oneclick_status" "oneclick status file for UI poll"
need "$SERVICE" "oneclick_sel" "oneclick selection persist file"
need "$SERVICE" "prepare_bank" "oneclick prepare_bank function"
need "$SERVICE" "enforce_bank" "sticky re-apply bank hide"
need "$SERVICE" ".bank_mode" "sticky bank mode flag"
need "$LIB" "pm disable-user --user 0 com.rifsxd.ksunext" "strong hide manager"
need "$LIB" 'com.reveny.nativecheck' "oneclick hides native root detector"
need "$SERVICE" 'am force-stop' "oneclick force-stops selected app"
need "$SERVICE" 'echo "$pkg!"' "oneclick adds package! to tricky store"
need "$SERVICE" 'for pkg in "$@"' "oneclick loops all selected packages"
need "$SERVICE" "watchdog re-enforce bank" "watchdog restores hide"
need "$SERVICE" 'show_manager' "unhide always applies"
need "$SERVICE" '*modules/roottoggle/service.sh*' "pidfile matches service cmdline"
need "$SERVICE" "ctrldeck.pid" "single-instance pidfile"
need "$SERVICE" "refuse props off while bank mode" "block eu props while bank"
need "$JAVA/PrepareSheet.java" "repo.prepare(" "UI starts oneclick prepare"
need "$JAVA/BankActivity.java" "StateRepo.Cmd.BANK, true" "UI can enforce bank mode"
need "$JAVA/BankActivity.java" "StateRepo.Cmd.BANK, false" "UI can exit bank mode"

need "$MANIFEST" "android.intent.action.MAIN" "launcher query action"
need "$MANIFEST" "android.intent.category.LAUNCHER" "launcher query category"

[ -f "$ZIP" ] || fail "module zip missing: $ZIP"
unzip -l "$ZIP" | grep -F "system/priv-app/" >/dev/null 2>&1 && fail "zip still overlays system/priv-app"
unzip -l "$ZIP" | grep -E '(^| )Deck.apk$' >/dev/null 2>&1 || fail "zip missing Deck.apk"
unzip -p "$ZIP" service.sh | grep -F "echo 10294" >/dev/null 2>&1 && fail "zip service.sh still has APPUID 10294"
unzip -p "$ZIP" service.sh | grep -F 'pm install -r "$MODDIR/Deck.apk"' >/dev/null 2>&1 || fail "zip service.sh missing pm install -r"

printf 'PASS: ctrldeck daemon contract\n'