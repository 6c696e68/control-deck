#!/bin/sh
set -u

TESTS=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(CDPATH='' cd -- "$TESTS/.." && pwd)

failed=0
ran=0

run_sh() {
  name=$1
  ran=$((ran + 1))
  printf '== %s\n' "$name"
  if sh "$TESTS/$name"; then
    :
  else
    printf 'FAILED: %s\n' "$name" >&2
    failed=$((failed + 1))
  fi
}

run_sh test_keybox_manager.sh
run_sh test_roottools_daemon.sh

for f in "$TESTS"/test_*.sh; do
  [ -f "$f" ] || continue
  name=$(basename "$f")
  case "$name" in
    test_keybox_manager.sh|test_roottools_daemon.sh) continue ;;
  esac
  run_sh "$name"
done

# Find SDK android.jar for host tests that pull in Android-facing sources.
AJ=""
for base in "${ANDROID_HOME-}" "${ANDROID_SDK_ROOT-}" "$HOME/Library/Android/sdk"; do
  if [ -n "$base" ] && [ -f "$base/platforms/android-36/android.jar" ]; then
    AJ="$base/platforms/android-36/android.jar"
    break
  fi
done

for h in "$TESTS"/*HostTest.java; do
  [ -f "$h" ] || continue
  hname=$(basename "$h")
  already=0
  for s in "$TESTS"/test_*.sh; do
    [ -f "$s" ] || continue
    if grep -F "$hname" "$s" >/dev/null 2>&1; then
      already=1
      break
    fi
  done
  if [ "$already" = 1 ]; then
    printf '== skip %s (run by a shell test)\n' "$hname"
    continue
  fi

  ran=$((ran + 1))
  printf '== %s\n' "$hname"
  jout=$(mktemp -d "${TMPDIR:-/tmp}/ctrldeck-test.XXXXXX")
  pkg=$(sed -n 's/^package[[:space:]]\{1,\}\([A-Za-z0-9_.]*\);.*/\1/p' "$h" | head -n 1)
  cls=${hname%.java}
  [ -n "$pkg" ] && cls="$pkg.$cls"
  # Only what the test uses: screens need the generated R class.
  if javac -cp "${AJ:-.}" -sourcepath "$ROOT/src" -d "$jout" "$h" && java -cp "$jout" "$cls"; then
    :
  else
    printf 'FAILED: %s\n' "$hname" >&2
    failed=$((failed + 1))
  fi
  rm -rf "$jout"
done

if [ "$failed" -ne 0 ]; then
  printf 'FAIL: %d of %d test target(s) failed\n' "$failed" "$ran" >&2
  exit 1
fi
printf 'PASS: all %d test target(s)\n' "$ran"
