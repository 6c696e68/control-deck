#!/bin/sh
# What the native app must never do, and the file names it shares with the daemon.
set -u

ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)
SRC="$ROOT/src/com/local/ctrldeck"
failed=0

fail() { printf 'FAIL: %s\n' "$1" >&2; failed=1; }

# only PATTERN FILE...: PATTERN may appear in these files alone.
only() {
  pattern=$1; shift
  for f in "$SRC"/*.java; do
    name=$(basename "$f")
    case " $* " in *" $name "*) continue ;; esac
    if grep -Fq -- "$pattern" "$f"; then fail "$name must not contain: $pattern"; fi
  done
}

# Only the daemon knows the real state, and only the daemon hides apps.
only '"mstate"'
only '"pstate"'
only '"bstate"'
only 'pm hide'
only 'pm unhide'
only 'WebView'
only '"su"' Shell.java KeyboxManager.java

# The app reads deck_state but never writes it.
if grep -Eq 'write(Now)?\((STATE|"deck_state")' "$SRC"/*.java; then fail 'the app writes deck_state'; fi

# Every command file the app sends is one the daemon takes.
for cmd in manager_trig usb_trig props_trig bank_trig oneclick_cmd keybox_cmd ping_cmd; do
  grep -Fq "\"$cmd\"" "$SRC/StateRepo.java" || fail "StateRepo does not send $cmd"
  grep -Fq "$cmd" "$ROOT/module/service.sh" || fail "service.sh does not take $cmd"
done
for f in deck_state oneclick_status oneclick_sel keybox_list; do
  grep -Fq "\"$f\"" "$SRC/StateRepo.java" || fail "StateRepo does not read $f"
  grep -Fq "$f" "$ROOT/module/service.sh" "$ROOT/module/lib.sh" || fail "the daemon does not know $f"
done

# A phone asleep must not look like a dead daemon.
if grep -Eq 'Deadline.*(currentTimeMillis|elapsedRealtime)' "$SRC/StateRepo.java"; then
  fail 'StateRepo deadlines must use uptimeMillis'
fi

[ "$failed" -eq 0 ] || exit 1
printf 'app contract: PASS\n'
