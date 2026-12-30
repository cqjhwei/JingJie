#!/usr/bin/env bash
# The key and store use the same password. Never generate a replacement key.
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/android-env.sh
: "${JJ_KEY_PASSWORD:?Set the signing password in the environment}"
key=${1:?Expected path to the existing PKCS12 keystore}
[[ -r "$key" ]]
cert=8b847e2e861bbedf00b27f3dc49da5c024eafce1c1c6f3bd9c9ef030910ed15c
identity() {
  "$BT/apksigner" verify --verbose --print-certs "$1" > "$2"
  grep -Fxq 'Number of signers: 1' "$2"
  grep -Fxq "Signer #1 certificate SHA-256 digest: $cert" "$2"
  grep -Eq '^Verified using v2 scheme .*: true$' "$2"
  grep -Eq '^Verified using v3 scheme .*: true$' "$2"
  "$BT/aapt2" dump badging "$1" > "$2.pkg"
  grep -q "^package: name='com.az.skipad' " "$2.pkg"
  grep -Fxq "application-label:'净界'" "$2.pkg"
  grep -Fxq "native-code: 'arm64-v8a'" "$2.pkg"
  ! grep -q '^application-debuggable' "$2.pkg" || exit 1
}
meta(){
  sed -n "1s/.* $1='\([^']*\)'.*/\1/p" "$2"
}
baseline=49
if [[ -n "${2:-}" ]]; then
  identity "$2" build/previous.txt
  baseline=$(meta versionCode build/previous.txt.pkg)
  [[ $baseline =~ ^[0-9]+$ && $baseline -ge 48 ]]
fi
unsigned=out/JingJie-unsigned.apk
"$BT/aapt2" dump badging "$unsigned" > build/unsigned.txt
code=$(meta versionCode build/unsigned.txt)
version=$(meta versionName build/unsigned.txt)
[[ $version =~ ^[0-9]+(\.[0-9]+){1,2}$ && $code =~ ^[0-9]+$ && $code -gt 49 && $code -gt $baseline ]]
target="out/JingJie-$version-arm64.apk"
rm -f "$target"
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
"$BT/apksigner" sign --ks "$key" --ks-key-alias androiddebugkey --ks-pass env:JJ_KEY_PASSWORD \
  --key-pass env:JJ_KEY_PASSWORD --v4-signing-enabled false --out "$temp/check.apk" "$unsigned"
identity "$temp/check.apk" build/verified.txt
"$BT/zipalign" -c -P 16 4 "$temp/check.apk"
[[ $(meta versionCode build/verified.txt.pkg) == "$code" && $(meta versionName build/verified.txt.pkg) == "$version" ]]
mv "$temp/check.apk" "$target"
echo "com.az.skipad | 净界 $version | $baseline -> $code | signing certificate SHA-256 $cert"
sha256sum "$target"
