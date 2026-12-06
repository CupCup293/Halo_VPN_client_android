#!/usr/bin/env bash
# Run as the repository owner on a trusted computer. Never run this on a CI runner.
set -euo pipefail
umask 077
repo=CupCup293/Halo_VPN_client_android
if [[ $# != 1 ]]; then
  printf 'Usage: %s <new local backup directory outside the checkout>\n' "$0" >&2
  exit 2
fi
root="$(git rev-parse --show-toplevel)"
backup="$(realpath -m -- "$1")"
if [[ "$backup/" == "$root/"* || -e "$backup" ]]; then
  echo 'Choose a new backup directory outside the checkout.' >&2
  exit 2
fi
for tool in gh keytool openssl base64; do command -v "$tool" >/dev/null; done
gh auth status --hostname github.com >/dev/null
existing_secrets="$(gh secret list --repo "$repo" --json name --jq '.[].name')"
existing_variables="$(gh variable list --repo "$repo" --json name --jq '.[].name')"
if grep -q '^HALO_ANDROID_SIGNING_' <<< "$existing_secrets"$'\n'"$existing_variables"; then
  echo 'Signing configuration already exists. Do not generate a replacement key.' >&2
  exit 1
fi

mkdir -m 700 -- "$backup"
alias=halo-android-release
key="$backup/halo-android-release.p12"
password="$backup/keystore-password.txt"
openssl rand -hex 32 > "$password"
keytool -genkeypair -alias "$alias" -keyalg RSA -keysize 3072 -validity 12000 \
  -dname 'CN=Halo VPN Android Release' -storetype PKCS12 \
  -keystore "$key" -storepass:file "$password"
keytool -exportcert -alias "$alias" -keystore "$key" -storepass:file "$password" \
  -file "$backup/halo-android-public.cer"
fingerprint="$(openssl dgst -sha256 -r "$backup/halo-android-public.cer" | cut -d' ' -f1)"
echo 'The local key is now created. Keep an encrypted backup; do not generate a new key if upload fails.'
# Pass secret values through standard input, not as shell arguments.
base64 < "$key" | tr -d '\r\n' | gh secret set HALO_ANDROID_SIGNING_KEYSTORE_B64 --repo "$repo"
tr -d '\r\n' < "$password" | gh secret set HALO_ANDROID_SIGNING_STORE_PASSWORD --repo "$repo"
printf '%s' "$alias" | gh secret set HALO_ANDROID_SIGNING_KEY_ALIAS --repo "$repo"
tr -d '\r\n' < "$password" | gh secret set HALO_ANDROID_SIGNING_KEY_PASSWORD --repo "$repo"
gh variable set HALO_ANDROID_SIGNING_CERT_SHA256 --body "$fingerprint" --repo "$repo"
printf 'Signing configured. Public certificate fingerprint: %s\n' "$fingerprint"
