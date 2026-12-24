#!/bin/sh
set -eu

ROOT_DIR=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)
COMMON="$ROOT_DIR/common.sh"

fail() {
  printf 'FAIL: %s\n' "$*" >&2
  exit 1
}

assert_eq() {
  name=$1
  expected=$2
  actual=$3
  [ "$expected" = "$actual" ] || fail "$name: expected [$expected], got [$actual]"
}

make_fake_tools() {
  tmp=$1
  mkdir -p "$tmp/bin"
  cat > "$tmp/bin/getprop" <<'EOF'
#!/bin/sh
file=${FAKE_PROP_FILE:?}
if [ "$#" -eq 0 ]; then
  sed -n 's/^\([^=]*\)=\(.*\)$/[\1]: [\2]/p' "$file"
  exit 0
fi
key=$1
sed -n "s/^$(printf '%s' "$key" | sed 's/[.[\*^$()+?{}|\\]/\\&/g')=//p" "$file" | tail -n 1
EOF
  cat > "$tmp/bin/resetprop" <<'EOF'
#!/bin/sh
file=${FAKE_PROP_FILE:?}
log=${FAKE_RESETPROP_LOG:?}
if [ "${1:-}" = "-n" ]; then
  shift
fi
if [ "${1:-}" = "--delete" ]; then
  key=${2:?}
  printf 'delete %s\n' "$key" >> "$log"
  grep -v "^$(printf '%s' "$key" | sed 's/[.[\*^$()+?{}|\\]/\\&/g')=" "$file" > "$file.tmp" || true
  mv "$file.tmp" "$file"
  exit 0
fi
key=${1:?}
val=${2-}
printf 'set %s=%s\n' "$key" "$val" >> "$log"
grep -v "^$(printf '%s' "$key" | sed 's/[.[\*^$()+?{}|\\]/\\&/g')=" "$file" > "$file.tmp" || true
printf '%s=%s\n' "$key" "$val" >> "$file.tmp"
mv "$file.tmp" "$file"
EOF
  chmod +x "$tmp/bin/getprop" "$tmp/bin/resetprop"
}

get_fake_prop() {
  key=$1
  "$GETPROP" "$key"
}

test_apply_and_restore_round_trip() {
  tmp=$(mktemp -d)
  make_fake_tools "$tmp"
  export DIG_DIR="$tmp/data"
  export MODDIR="$tmp/mod"
  export FAKE_PROP_FILE="$tmp/props"
  export FAKE_RESETPROP_LOG="$tmp/resetprop.log"
  export GETPROP="$tmp/bin/getprop"
  export RESETPROP="$tmp/bin/resetprop"
  mkdir -p "$DIG_DIR" "$MODDIR/config" "$MODDIR/profiles"
  : > "$FAKE_RESETPROP_LOG"
  cat > "$FAKE_PROP_FILE" <<'EOF'
ro.build.host=xiaomi.eu
ro.debuggable=1
ro.xiaomi.eu.version=OS3.0.302.0
EOF
  cat > "$MODDIR/profiles/default.props" <<'EOF'
ro.build.host=builder
ro.debuggable=0
ro.new.deep=1
persist.unsafe.example=blocked
EOF
  printf 'ro.xiaomi.eu.\n' > "$MODDIR/config/delete-prefixes.txt"

  # shellcheck source=/dev/null
  . "$COMMON"
  dig_apply

  assert_eq "host after apply" "builder" "$(get_fake_prop ro.build.host)"
  assert_eq "debuggable after apply" "0" "$(get_fake_prop ro.debuggable)"
  assert_eq "new prop after apply" "1" "$(get_fake_prop ro.new.deep)"
  assert_eq "xiaomi.eu prop deleted" "" "$(get_fake_prop ro.xiaomi.eu.version)"
  assert_eq "persist prop blocked by default" "" "$(get_fake_prop persist.unsafe.example)"

  dig_restore

  assert_eq "host restored" "xiaomi.eu" "$(get_fake_prop ro.build.host)"
  assert_eq "debuggable restored" "1" "$(get_fake_prop ro.debuggable)"
  assert_eq "new prop removed on restore" "" "$(get_fake_prop ro.new.deep)"
  assert_eq "xiaomi.eu prop restored" "OS3.0.302.0" "$(get_fake_prop ro.xiaomi.eu.version)"
}

test_disable_blocks_apply() {
  tmp=$(mktemp -d)
  make_fake_tools "$tmp"
  export DIG_DIR="$tmp/data"
  export MODDIR="$tmp/mod"
  export FAKE_PROP_FILE="$tmp/props"
  export FAKE_RESETPROP_LOG="$tmp/resetprop.log"
  export GETPROP="$tmp/bin/getprop"
  export RESETPROP="$tmp/bin/resetprop"
  mkdir -p "$DIG_DIR" "$MODDIR/profiles"
  : > "$FAKE_RESETPROP_LOG"
  printf 'ro.build.host=xiaomi.eu\n' > "$FAKE_PROP_FILE"
  printf 'ro.build.host=builder\n' > "$MODDIR/profiles/default.props"
  touch "$DIG_DIR/disable"

  # shellcheck source=/dev/null
  . "$COMMON"
  dig_apply || true

  assert_eq "disabled apply leaves host alone" "xiaomi.eu" "$(get_fake_prop ro.build.host)"
  assert_eq "disabled apply writes no resetprop operations" "" "$(cat "$FAKE_RESETPROP_LOG")"
}

test_apply_is_idempotent_and_keeps_first_backup() {
  tmp=$(mktemp -d)
  make_fake_tools "$tmp"
  export DIG_DIR="$tmp/data"
  export MODDIR="$tmp/mod"
  export FAKE_PROP_FILE="$tmp/props"
  export FAKE_RESETPROP_LOG="$tmp/resetprop.log"
  export GETPROP="$tmp/bin/getprop"
  export RESETPROP="$tmp/bin/resetprop"
  mkdir -p "$DIG_DIR" "$MODDIR/profiles"
  : > "$FAKE_RESETPROP_LOG"
  printf 'ro.build.host=xiaomi.eu\n' > "$FAKE_PROP_FILE"
  printf 'ro.build.host=builder\n' > "$MODDIR/profiles/default.props"

  # shellcheck source=/dev/null
  . "$COMMON"
  dig_apply
  first_backup=$(cat "$DIG_DIR/backup/original.props")
  printf 'ro.build.host=mutated\n' > "$FAKE_PROP_FILE"
  dig_apply
  second_backup=$(cat "$DIG_DIR/backup/original.props")

  assert_eq "backup remains first original" "$first_backup" "$second_backup"
  dig_restore
  assert_eq "restore uses first original" "xiaomi.eu" "$(get_fake_prop ro.build.host)"
}

test_existing_roottools_backup_is_used_as_original() {
  tmp=$(mktemp -d)
  make_fake_tools "$tmp"
  export DIG_DIR="$tmp/data"
  export MODDIR="$tmp/mod"
  export EXTERNAL_ORIG_FILE="$tmp/eu_orig"
  export FAKE_PROP_FILE="$tmp/props"
  export FAKE_RESETPROP_LOG="$tmp/resetprop.log"
  export GETPROP="$tmp/bin/getprop"
  export RESETPROP="$tmp/bin/resetprop"
  mkdir -p "$DIG_DIR" "$MODDIR/config" "$MODDIR/profiles"
  : > "$FAKE_RESETPROP_LOG"
  cat > "$FAKE_PROP_FILE" <<'EOF'
ro.build.host=builder
EOF
  cat > "$EXTERNAL_ORIG_FILE" <<'EOF'
ro.build.host=xiaomi.eu
ro.xiaomi.eu.version=OS3.0.302.0
EOF
  printf 'ro.build.host=builder\n' > "$MODDIR/profiles/default.props"
  printf 'ro.xiaomi.eu.\n' > "$MODDIR/config/delete-prefixes.txt"

  # shellcheck source=/dev/null
  . "$COMMON"
  dig_apply
  dig_restore

  assert_eq "external original overrides current spoof" "xiaomi.eu" "$(get_fake_prop ro.build.host)"
  assert_eq "external original missing current prop restored" "OS3.0.302.0" "$(get_fake_prop ro.xiaomi.eu.version)"
}

test_profile_list_and_selection() {
  tmp=$(mktemp -d)
  make_fake_tools "$tmp"
  export DIG_DIR="$tmp/data"
  export MODDIR="$tmp/mod"
  export FAKE_PROP_FILE="$tmp/props"
  export FAKE_RESETPROP_LOG="$tmp/resetprop.log"
  export GETPROP="$tmp/bin/getprop"
  export RESETPROP="$tmp/bin/resetprop"
  mkdir -p "$DIG_DIR" "$MODDIR/profiles"
  : > "$FAKE_RESETPROP_LOG"
  printf 'ro.product.model=old\n' > "$FAKE_PROP_FILE"
  cat > "$MODDIR/profiles/dada_global.props" <<'EOF'
# name=Xiaomi 15 Global 24129PN74G
# description=Real on-device profile from connected dada.
ro.product.model=24129PN74G
EOF
  cat > "$MODDIR/profiles/dada_cn.props" <<'EOF'
# name=Xiaomi 15 CN 24129PN74C
# description=Stock-like CN hardware code.
ro.product.model=24129PN74C
EOF

  # shellcheck source=/dev/null
  . "$COMMON"
  list=$(dig_list_profiles)
  printf '%s\n' "$list" | grep -F 'dada_global|Xiaomi 15 Global 24129PN74G|Real on-device profile from connected dada.|0' >/dev/null ||
    fail "profile list misses global profile"
  printf '%s\n' "$list" | grep -F 'dada_cn|Xiaomi 15 CN 24129PN74C|Stock-like CN hardware code.' >/dev/null ||
    fail "profile list misses cn profile"

  dig_set_profile dada_cn
  assert_eq "selected profile id" "dada_cn" "$(cat "$DIG_DIR/selected_profile")"
  list=$(dig_list_profiles)
  printf '%s\n' "$list" | grep -F 'dada_cn|Xiaomi 15 CN 24129PN74C|Stock-like CN hardware code.|1' >/dev/null ||
    fail "selected profile not marked"
  dig_apply
  assert_eq "selected profile applied" "24129PN74C" "$(get_fake_prop ro.product.model)"
}

test_apply_and_restore_round_trip
test_disable_blocks_apply
test_apply_is_idempotent_and_keeps_first_backup
test_existing_roottools_backup_is_used_as_original
test_profile_list_and_selection
printf 'PASS: device_info_guard tests\n'
