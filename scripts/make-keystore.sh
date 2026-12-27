#!/usr/bin/env bash
# Creates the signing key for ADieu and prints what to paste into GitHub secrets.
# Usage: scripts/make-keystore.sh [keystore-file] [alias]
# Needs keytool (it ships with any JDK).
set -euo pipefail

KS="${1:-adieu-release.jks}"
ALIAS="${2:-adieu}"

if [ -e "$KS" ]; then
  echo "$KS already exists. Refusing to overwrite it." >&2
  exit 1
fi

read -r -s -p "Choose a password for the key (at least 6 characters): " PASS
echo
if [ "${#PASS}" -lt 6 ]; then
  echo "Password is too short." >&2
  exit 1
fi

keytool -genkeypair -keystore "$KS" -alias "$ALIAS" \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$PASS" -keypass "$PASS" -dname "CN=ADieu"

echo
echo "Created $KS"
echo "BACK IT UP NOW (password manager or private cloud drive). If you lose this file or its password,"
echo "nobody can update an installed ADieu without uninstalling it first."
echo
echo "Add these four secrets in your GitHub repository (Settings > Secrets and variables > Actions):"
echo "  ADIEU_KEYSTORE_PASSWORD = the password you just typed"
echo "  ADIEU_KEY_PASSWORD      = the same password"
echo "  ADIEU_KEY_ALIAS         = $ALIAS"
echo "  ADIEU_KEYSTORE_BASE64   = the long text printed between the lines below"
echo "-----"
if base64 -w0 "$KS" 2>/dev/null; then :; else base64 "$KS" | tr -d '\n'; fi
echo
echo "-----"
echo
echo "Certificate fingerprint (needed when registering the app with Google):"
keytool -list -v -keystore "$KS" -alias "$ALIAS" -storepass "$PASS" | grep -E "SHA-?256" || true
