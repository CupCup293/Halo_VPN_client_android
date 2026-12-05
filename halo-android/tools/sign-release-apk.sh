#!/usr/bin/env bash
set -euo pipefail
umask 077

tools=$1
apk=$2
: "${HALO_KEYSTORE_B64:?Configure the original signing keystore in GitHub Actions secrets}"
: "${HALO_KEYSTORE_PASSWORD:?Configure the keystore password in GitHub Actions secrets}"
: "${HALO_KEY_ALIAS:?Configure the signing alias in GitHub Actions secrets}"
: "${HALO_KEY_PASSWORD:?Configure the key password in GitHub Actions secrets}"
: "${HALO_EXPECTED_CERT_SHA256:?Set the expected signing certificate fingerprint}"
if [[ ! "$HALO_EXPECTED_CERT_SHA256" =~ ^[0-9a-f]{64}$ ]]; then
  echo "Expected signing fingerprint must be 64 lowercase hexadecimal characters." >&2
  exit 1
fi

tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
printf '%s' "$HALO_KEYSTORE_B64" | base64 --decode > "$tmp/release.keystore"
unset HALO_KEYSTORE_B64
"$tools/zipalign" -P 16 -f 4 "$apk" "$tmp/aligned.apk"
"$tools/apksigner" sign --ks "$tmp/release.keystore" --ks-key-alias "$HALO_KEY_ALIAS" \
  --ks-pass env:HALO_KEYSTORE_PASSWORD --key-pass env:HALO_KEY_PASSWORD \
  --v4-signing-enabled false --out "$tmp/signed.apk" "$tmp/aligned.apk"
"$tools/zipalign" -P 16 -c 4 "$tmp/signed.apk"
report=$("$tools/apksigner" verify --verbose --print-certs "$tmp/signed.apk")
actual=$(awk -F': ' '/^Signer #[0-9]+ certificate SHA-256 digest: / { print tolower($2) }' <<< "$report")
if [[ "$actual" != "$HALO_EXPECTED_CERT_SHA256" ]]; then
  echo "Signing certificate mismatch for $(basename "$apk"); refusing to publish an incompatible update." >&2
  exit 1
fi
mv -- "$tmp/signed.apk" "$apk"
