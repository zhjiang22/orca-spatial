#!/usr/bin/env bash
# One locally signed installer. VibeLab builds the unsigned Gradle target separately.
set -euo pipefail
cd "$(dirname "$0")/.."

config="$HOME/.config/orca-spatial/keystore.env"
if [[ ! -r "$config" ]]; then
    echo "Missing $config. See README.md for the local signing setup." >&2
    exit 1
fi
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
bt="$sdk/build-tools/35.0.0"
export ORCA_WEB_DIR="${ORCA_WEB_DIR:-/Applications/Orca.app/Contents/Resources/app.asar.unpacked/out/renderer}"
if [[ ! -r "$ORCA_WEB_DIR/.orca-web-client-files.json" ]]; then
    echo "Missing Orca Web. Set ORCA_WEB_DIR to Orca's unpacked renderer directory." >&2
    exit 1
fi
./gradlew assembleRelease

mkdir -p dist
tmp=$(mktemp -d dist/.sign.XXXXXXXX)
trap 'rm -r "$tmp"' EXIT
unsigned=app/build/outputs/apk/release/app-release-unsigned.apk
output=dist/OrcaSpatial.apk
unzip -tq "$unsigned" assets/orca-web/web-index.html
"$bt/zipalign" -P 16 -f 4 "$unsigned" "$tmp/aligned.apk"
(
    set +x
    source "$config"
    export STORE_PASS KEY_PASS
    "$bt/apksigner" sign --ks "$KEYSTORE_PATH" --ks-key-alias "$KEY_ALIAS" \
        --ks-pass env:STORE_PASS --key-pass env:KEY_PASS \
        --out "$tmp/signed.apk" "$tmp/aligned.apk"
)

signer_digest() {
    "$bt/apksigner" verify --print-certs "$1" | awk '/certificate SHA-256 digest:/ {print $NF}'
}
digest=$(signer_digest "$tmp/signed.apk")
if [[ -z "$digest" || ( -f "$output" && "$digest" != "$(signer_digest "$output")" ) ]]; then
    echo "Signing certificate mismatch. Keeping the previous installer." >&2
    exit 1
fi
mv "$tmp/signed.apk" "$output"
echo "Installer ready at $output"
