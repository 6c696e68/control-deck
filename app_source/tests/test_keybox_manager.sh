#!/bin/sh
set -eu

ROOT=$(CDPATH='' cd -- "$(dirname -- "$0")/.." && pwd)
REPO=$(CDPATH='' cd -- "$ROOT/.." && pwd)
JAVA_DIR="$ROOT/src/com/local/ctrldeck"
SERVICE="$ROOT/module/service.sh"
MAIN="$JAVA_DIR/MainActivity.java"
SOURCES="$JAVA_DIR/SourcesActivity.java"
STRINGS="$ROOT/res/values/strings.xml"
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

# ---------- contract checks ----------
need "$SERVICE" "KBXCMD=" "daemon keybox command file"
need "$SERVICE" "KBXSTAT=" "daemon keybox status file"
need "$SERVICE" "kbx_cmd" "daemon keybox trigger"
need "$SERVICE" "kbx_status" "daemon keybox result"
need "$SERVICE" "keybox_backups" "keybox backup directory"
need "$SERVICE" "kbx_install" "atomic keybox install function"
need "$SERVICE" "kbx_rollback" "keybox rollback function"
need "$SERVICE" "kbx_sha" "keybox sha verification"
need "$SERVICE" 'sed '\''1,8d'\''' "keep 8 keybox backups"
need "$SERVICE" "chmod 600" "keybox mode 600"
need "$SERVICE" "chcon u:object_r:adb_data_file:s0" "keybox selinux context"
need "$SERVICE" "mv -f \"\$tmp\" \"\$KBX_DST\"" "atomic keybox replace"
need "$SERVICE" "am force-stop com.google.android.gms" "gms reload after keybox"
need "$SERVICE" "am force-stop com.android.vending" "vending reload after keybox"
need "$SERVICE" "install) kbx_install" "daemon install command"
need "$SERVICE" "rollback) kbx_rollback" "daemon rollback command"
sh -n "$SERVICE" || fail "service.sh syntax"

need "$MAIN" "maybeAutoCheck()" "auto check on open"
need "$SOURCES" "k.getConfig()" "sources screen loads config"
need "$SOURCES" "k.saveConfig(" "sources screen saves config"
need "$SOURCES" "k.checkNow(false)" "check now"
need "$SOURCES" "k.getStatus()" "sources screen polls status"
need "$SOURCES" "KeyboxManager::installBest" "install best"
need "$SOURCES" "KeyboxManager::rollback" "rollback"
need "$SOURCES" "k.setAuto(" "auto settings"
need "$STRINGS" "Nguồn keybox" "keybox sources label"

need "$MANIFEST" 'android.permission.INTERNET' "internet permission for keybox download"

for f in KeyboxDownloader.java KeyboxValidator.java KeyboxCodec.java KeyboxManager.java; do
  [ -f "$JAVA_DIR/$f" ] || fail "missing $f"
done
KM="$JAVA_DIR/KeyboxManager.java"
need "$KM" "https://keybox.hzzmonet.io.vn/api/download?profile=rkp" "default source Keybox Hub RKP"
need "$KM" "https://keybox.hzzmonet.io.vn/api/download" "default source Keybox Hub"
need "$KM" "https://evoker.qzz.io/keys.json" "default source Evoker index"
need "$KM" "https://evoker.qzz.io/key" "default source Evoker direct"
need "$KM" "https://raw.githubusercontent.com/Yurii0307/yurikey/main/key" "default source Yurikey"
need "$KM" "evaluateEvoker" "evoker JSON index parser"
need "$SOURCES" "\"evoker\"" "UI format switch for evoker index"
if grep -nE 'Log\.[dviwe]\(.*(privateKey|PrivateKey|BEGIN PRIVATE)' "$JAVA_DIR"/*.java >/dev/null 2>&1; then
  fail "private key logged"
fi

# ---------- host JVM tests for pure classes ----------
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT

cat > "$W/ca.ext" <<'EOF'
basicConstraints=critical,CA:TRUE
keyUsage=critical,keyCertSign,cRLSign
EOF
cat > "$W/leaf.ext" <<'EOF'
basicConstraints=CA:FALSE
keyUsage=digitalSignature
EOF

openssl ecparam -name prime256v1 -genkey -noout -out "$W/root.key"
openssl req -new -x509 -key "$W/root.key" -out "$W/root.pem" -days 3650 -sha256 \
  -subj "/C=US/O=Google LLC/CN=Key Attestation CA1" \
  -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign" >/dev/null 2>&1

openssl ecparam -name prime256v1 -genkey -noout -out "$W/inter.key"
openssl req -new -key "$W/inter.key" -out "$W/inter.csr" \
  -subj "/C=US/O=Google LLC/CN=Droid CA2" >/dev/null 2>&1
openssl x509 -req -in "$W/inter.csr" -CA "$W/root.pem" -CAkey "$W/root.key" -CAcreateserial \
  -out "$W/inter.pem" -days 1800 -sha256 -extfile "$W/ca.ext" >/dev/null 2>&1

openssl ecparam -name prime256v1 -genkey -noout -out "$W/leaf.key"
openssl req -new -key "$W/leaf.key" -out "$W/leaf.csr" \
  -subj "/O=TEE/CN=testdevice" >/dev/null 2>&1
openssl x509 -req -in "$W/leaf.csr" -CA "$W/inter.pem" -CAkey "$W/inter.key" -CAcreateserial \
  -out "$W/leaf.pem" -days 365 -sha256 -extfile "$W/leaf.ext" >/dev/null 2>&1

openssl ecparam -name prime256v1 -genkey -noout -out "$W/other.key"

openssl ecparam -name prime256v1 -genkey -noout -out "$W/swroot.key"
openssl req -new -x509 -key "$W/swroot.key" -out "$W/swroot.pem" -days 3650 -sha256 \
  -subj "/C=US/O=Android/CN=Android Keystore Software Root CA" \
  -addext "basicConstraints=critical,CA:TRUE" -addext "keyUsage=critical,keyCertSign,cRLSign" >/dev/null 2>&1

python3 - "$W" <<'PY' >/dev/null
import sys
w = sys.argv[1]
def rd(n): return open(f"{w}/{n}").read().strip()
def xml(priv, leaf, inter, root):
    return f"""<?xml version="1.0"?>
<AndroidAttestation>
  <NumberOfKeyboxes>1</NumberOfKeyboxes>
  <Keybox DeviceID="testdevice">
    <Key algorithm="ecdsa">
      <PrivateKey format="pem">
{priv}
      </PrivateKey>
      <CertificateChain>
        <NumberOfCertificates>3</NumberOfCertificates>
        <Certificate format="pem">
{leaf}
        </Certificate>
        <Certificate format="pem">
{inter}
        </Certificate>
        <Certificate format="pem">
{root}
        </Certificate>
      </CertificateChain>
    </Key>
  </Keybox>
</AndroidAttestation>
"""
valid = xml(rd("leaf.key"), rd("leaf.pem"), rd("inter.pem"), rd("root.pem"))
open(f"{w}/valid.xml","w").write(valid)
open(f"{w}/mismatch.xml","w").write(xml(rd("other.key"), rd("leaf.pem"), rd("inter.pem"), rd("root.pem")))
open(f"{w}/software.xml","w").write(xml(rd("leaf.key"), rd("leaf.pem"), rd("inter.pem"), rd("swroot.pem")))
PY

base64 < "$W/valid.xml" | tr -d '\n' > "$W/valid.b64"
gzip -c "$W/valid.xml" > "$W/valid.gz"
(cd "$W" && zip -q valid.zip valid.xml)

PIN=$(openssl x509 -in "$W/root.pem" -noout -pubkey | openssl pkey -pubin -outform der | openssl dgst -sha256 | awk '{print $NF}')
[ -n "$PIN" ] || fail "could not compute fixture root pin"

JOUT="$W/classes"
mkdir -p "$JOUT"
javac -d "$JOUT" \
  "$JAVA_DIR/KeyboxDownloader.java" \
  "$JAVA_DIR/KeyboxValidator.java" \
  "$JAVA_DIR/KeyboxCodec.java" \
  "$ROOT/tests/KeyboxHostTest.java"
java -cp "$JOUT" com.local.ctrldeck.KeyboxHostTest "$W" "$PIN"

if [ -f "$ZIP" ]; then
  unzip -p "$ZIP" service.sh | grep -F "kbx_install" >/dev/null 2>&1 || fail "module zip service.sh missing keybox install"
  unzip -p "$ZIP" Deck.apk >/dev/null 2>&1 || fail "module zip missing Deck.apk"
fi

printf 'PASS: keybox manager contract + host validation\n'
