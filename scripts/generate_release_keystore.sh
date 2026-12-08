#!/usr/bin/env bash
# Mobile-friendly permanent Android upload keystore generator for BizChefs One.
# Works in Termux on Android (pkg install openjdk-17 openssl-tool) or Google Cloud Shell
# so no laptop or desktop computer is required.
set -euo pipefail

OUT_DIR="${1:-./keystore-out}"
mkdir -p "$OUT_DIR"
KEYSTORE_FILE="$OUT_DIR/my-upload-key.jks"
RECOVERY_FILE="$OUT_DIR/my-upload-key.jks.enc"
B64_FILE="$OUT_DIR/RELEASE_KEYSTORE_BASE64.txt"

if [ -f "$KEYSTORE_FILE" ]; then
  echo "Refusing to overwrite existing keystore at $KEYSTORE_FILE" >&2
  exit 1
fi

read -rsp "Enter permanent keystore & key password (min 12 chars): " PASS1
echo
read -rsp "Confirm password: " PASS2
echo
if [ "$PASS1" != "$PASS2" ] || [ ${#PASS1} -lt 12 ]; then
  echo "Passwords must match and be at least 12 characters." >&2
  exit 1
fi

keytool -genkeypair -v \
  -keystore "$KEYSTORE_FILE" \
  -storetype JKS \
  -storepass "$PASS1" \
  -alias upload \
  -keypass "$PASS1" \
  -keyalg RSA \
  -keysize 4096 \
  -validity 10000 \
  -dname "CN=BizChefs One Owner,OU=Mobile,O=BizChefs,C=EG"

base64 -w 0 "$KEYSTORE_FILE" > "$B64_FILE" 2>/dev/null || base64 "$KEYSTORE_FILE" | tr -d '\n' > "$B64_FILE"

echo "Creating AES-256 encrypted offline recovery copy at $RECOVERY_FILE ..."
openssl enc -aes-256-cbc -pbkdf2 -iter 210000 -salt -in "$KEYSTORE_FILE" -out "$RECOVERY_FILE"

keytool -list -v -keystore "$KEYSTORE_FILE" -storepass "$PASS1" | grep -E 'Alias name:|SHA256:' || true

echo
echo "Done. Next steps on GitHub Mobile/Web:"
echo "1. Add GitHub Actions secrets in repo Settings -> Secrets and variables -> Actions:"
echo "   - RELEASE_KEYSTORE_BASE64 = contents of $B64_FILE"
echo "   - RELEASE_KEYSTORE_PASSWORD = your password"
echo "   - RELEASE_KEY_PASSWORD = your password"
echo "2. Store $RECOVERY_FILE safely in an encrypted drive/USB offline backup."
echo "3. Delete plaintext $KEYSTORE_FILE and $B64_FILE once GitHub Secrets are saved."
