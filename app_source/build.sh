#!/bin/sh
set -eu

usage() {
  printf 'usage: sh build.sh [--demo]\n' >&2
  exit 2
}

MODE=release
if [ "$#" -gt 1 ]; then usage; fi
case "${1-}" in
  "") ;;
  --demo) MODE=demo ;;
  *) usage ;;
esac

ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")" && pwd)
REPO=$(CDPATH='' cd -- "$ROOT/.." && pwd)

if [ "$MODE" = demo ]; then
  if [ ! -d "$ROOT/src-demo" ]; then
    printf 'error: --demo needs %s/src-demo/ (directory is missing)\n' "$ROOT" >&2
    exit 1
  fi
  if ! DEMO_JAVA=$(find "$ROOT/src-demo" -name '*.java' -print); then
    printf 'error: failed to enumerate .java files in %s/src-demo/\n' "$ROOT" >&2
    exit 1
  fi
  if [ -z "$DEMO_JAVA" ]; then
    printf 'error: --demo found no .java files in %s/src-demo/\n' "$ROOT" >&2
    exit 1
  fi
fi

SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}
BT="$SDK/build-tools/36.0.0"
AJ="$SDK/platforms/android-36/android.jar"

need_exe() {
  [ -x "$1" ] || { printf 'error: missing build tool: %s\n' "$1" >&2; exit 1; }
}
need_file() {
  [ -f "$1" ] || { printf 'error: missing Android SDK component: %s\n' "$1" >&2; exit 1; }
}
need_cmd() {
  command -v "$1" >/dev/null 2>&1 || { printf 'error: missing command: %s\n' "$1" >&2; exit 1; }
}

need_exe "$BT/aapt2"
need_exe "$BT/d8"
need_exe "$BT/zipalign"
need_exe "$BT/apksigner"
need_file "$AJ"
need_cmd javac
need_cmd java
need_cmd jar
need_cmd zip
need_cmd unzip
need_file "$ROOT/debug.keystore"
[ -f "$ROOT/module/module.prop" ] || { printf 'error: missing module/module.prop\n' >&2; exit 1; }
[ -f "$ROOT/module/service.sh" ] || { printf 'error: missing module/service.sh\n' >&2; exit 1; }
[ -f "$ROOT/module/99ctrldeck.sh" ] || { printf 'error: missing module/99ctrldeck.sh\n' >&2; exit 1; }
[ -f "$ROOT/module/customize.sh" ] || { printf 'error: missing module/customize.sh\n' >&2; exit 1; }

W=$(mktemp -d "${TMPDIR:-/tmp}/ctrldeck-build.XXXXXX")
STAGED=""
cleanup() {
  rm -rf "$W"
  if [ -n "$STAGED" ]; then
    printf '%s' "$STAGED" | while IFS= read -r t; do
      if [ -n "$t" ]; then rm -f "$t"; fi
    done
  fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
mkdir -p "$W/gen" "$W/classes" "$W/dex"

# Stage copies beside their destinations; the exit trap removes leftovers.
stage_copy() {
  tmp="$2.tmp.$$"
  STAGED="$STAGED$tmp
"
  cp "$1" "$tmp"
}

# 1) compile resources and link base APK
"$BT/aapt2" compile --dir "$ROOT/res" -o "$W/res-compiled.zip"
MANIFEST="$ROOT/AndroidManifest.xml"
set -- "$W/res-compiled.zip"
if [ "$MODE" = demo ]; then
  # The demo installs beside the real app, under its own package name.
  MANIFEST="$ROOT/src-demo/AndroidManifest.xml"
  "$BT/aapt2" compile --dir "$ROOT/src-demo/res" -o "$W/res-demo.zip"
  set -- "$@" "$W/res-demo.zip" --rename-manifest-package com.local.ctrldeck.demo
fi
"$BT/aapt2" link -o "$W/base.apk" -I "$AJ" \
  --manifest "$MANIFEST" \
  --min-sdk-version 34 --target-sdk-version 36 \
  --java "$W/gen" "$@"

# 2) compile Java sources (plus generated R.java, and src-demo for --demo)
: > "$W/sources.txt"
append_java() {
  list="$W/java-files.txt"
  if ! find "$1" -name '*.java' -print > "$list"; then
    printf 'error: failed to enumerate Java sources in %s\n' "$1" >&2
    exit 1
  fi
  if [ ! -s "$list" ]; then
    printf 'error: no Java sources found in %s\n' "$1" >&2
    exit 1
  fi
  while IFS= read -r p; do
    esc=$(printf '%s' "$p" | sed 's/[\\"]/\\&/g')
    printf '"%s"\n' "$esc"
  done < "$list" >> "$W/sources.txt"
}
append_java "$ROOT/src"
if [ "$MODE" = demo ]; then
  append_java "$ROOT/src-demo"
fi
append_java "$W/gen"
javac -source 17 -target 17 -Xlint:-options -cp "$AJ" -d "$W/classes" "@$W/sources.txt"

# 3) dex and add to APK
jar cf "$W/classes.jar" -C "$W/classes" .
"$BT/d8" --min-api 34 --lib "$AJ" --output "$W/dex" "$W/classes.jar"
( cd "$W/dex" && zip -q "$W/base.apk" *.dex )
"$BT/zipalign" -f -p 4 "$W/base.apk" "$W/aligned.apk"

# 4) sign (same keystore and parameters as the release)
if [ "$MODE" = demo ]; then
  APK="$W/Demo.apk"
  "$BT/apksigner" sign --ks "$ROOT/debug.keystore" --ks-pass pass:android \
    --key-pass pass:android --out "$APK" "$W/aligned.apk"
else
  APK="$W/RootTools.apk"
  "$BT/apksigner" sign --ks "$ROOT/debug.keystore" --ks-pass pass:android \
    --key-pass pass:android --out "$APK" "$W/aligned.apk"
fi

# 5) final checks on temp outputs before replacing anything
# Optional: set EXPECTED_SHA to require one signing certificate.
EXPECTED_SHA=${EXPECTED_SHA:-}
CERTS=$("$BT/apksigner" verify --print-certs "$APK")
SHA=$(printf '%s\n' "$CERTS" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -n 1)
if [ -z "$SHA" ] || { [ -n "$EXPECTED_SHA" ] && [ "$SHA" != "$EXPECTED_SHA" ]; }; then
  printf 'error: signing certificate SHA-256 mismatch: got %s, expected %s\n' "${SHA:-none}" "$EXPECTED_SHA" >&2
  exit 1
fi

BYTES=$(wc -c < "$APK")
BYTES=$((BYTES))
MAX_BYTES=204800
if [ "$BYTES" -gt "$MAX_BYTES" ]; then
  printf 'error: APK too large: %s bytes (max %s)\n' "$BYTES" "$MAX_BYTES" >&2
  exit 1
fi

if ! unzip -p "$APK" classes.dex > "$W/package-classes.dex"; then
  printf 'error: APK is missing classes.dex\n' >&2
  exit 1
fi
if ! grep -Fq 'Lcom/local/ctrldeck/MainActivity;' "$W/package-classes.dex"; then
  printf 'error: APK classes.dex is missing Lcom/local/ctrldeck/MainActivity;\n' >&2
  exit 1
fi

if [ "$MODE" = release ]; then
  MOD="$W/mod"
  mkdir -p "$MOD"
  cp "$ROOT/module/module.prop" "$MOD/module.prop"
  cp "$ROOT/module/service.sh" "$MOD/service.sh"
  cp "$ROOT/module/99ctrldeck.sh" "$MOD/99ctrldeck.sh"
  cp "$ROOT/module/customize.sh" "$MOD/customize.sh"
  cp "$APK" "$MOD/Deck.apk"
  ENTRIES="module.prop service.sh 99ctrldeck.sh customize.sh Deck.apk"
  if [ -f "$ROOT/module/lib.sh" ]; then
    cp "$ROOT/module/lib.sh" "$MOD/lib.sh"
    ENTRIES="$ENTRIES lib.sh"
  fi
  ZIP="$W/08_RootTools_app.zip"
  ( cd "$MOD" && zip -q "$ZIP" $ENTRIES )
  ZIP_LIST=$(unzip -Z1 "$ZIP")
  for e in $ENTRIES; do
    if ! printf '%s\n' "$ZIP_LIST" | grep -Fx "$e" >/dev/null 2>&1; then
      printf 'error: module zip missing entry: %s\n' "$e" >&2
      exit 1
    fi
  done

  # Copy every output to a temp name beside its destination first.
  stage_copy "$APK" "$ROOT/RootTools.apk"
  stage_copy "$W/RootTools.apk.idsig" "$ROOT/RootTools.apk.idsig"
  stage_copy "$APK" "$ROOT/Deck.apk"
  stage_copy "$W/RootTools.apk.idsig" "$ROOT/Deck.apk.idsig"
  stage_copy "$APK" "$ROOT/module/Deck.apk"
  stage_copy "$ZIP" "$REPO/modules/08_RootTools_app.zip"
  # Every copy succeeded: swap into place.
  mv "$ROOT/RootTools.apk.tmp.$$" "$ROOT/RootTools.apk"
  mv "$ROOT/RootTools.apk.idsig.tmp.$$" "$ROOT/RootTools.apk.idsig"
  mv "$ROOT/Deck.apk.tmp.$$" "$ROOT/Deck.apk"
  mv "$ROOT/Deck.apk.idsig.tmp.$$" "$ROOT/Deck.apk.idsig"
  mv "$ROOT/module/Deck.apk.tmp.$$" "$ROOT/module/Deck.apk"
  mv "$REPO/modules/08_RootTools_app.zip.tmp.$$" "$REPO/modules/08_RootTools_app.zip"
  STAGED=""
  printf 'built: RootTools.apk, Deck.apk, module/Deck.apk, modules/08_RootTools_app.zip\n'
else
  # Demo build writes only the demo APK; no zip, no release output replaced.
  stage_copy "$APK" "$ROOT/Demo.apk"
  stage_copy "$W/Demo.apk.idsig" "$ROOT/Demo.apk.idsig"
  mv "$ROOT/Demo.apk.tmp.$$" "$ROOT/Demo.apk"
  mv "$ROOT/Demo.apk.idsig.tmp.$$" "$ROOT/Demo.apk.idsig"
  STAGED=""
  printf 'built: Demo.apk (demo only)\n'
fi