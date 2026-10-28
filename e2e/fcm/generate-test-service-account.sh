#!/usr/bin/env bash
# TEST-ONLY SERVICE ACCOUNT. Regenerates the Google service-account JSON the backend of the e2e stack sends FCM messages
# with (FCM_CREDENTIALS_FILE in infra/compose.e2e.yaml; StageKamp ADR 0008; pushes arrive with M2-32): the fields of a
# real key file, a new RSA private key, and a token_uri that points at the fake FCM of the stack (service fcm), not at
# Google.
#
# The private key is committed on purpose: it is public, so it must never be trusted anywhere but the e2e stack. It
# differs from StageKamp's: each repository generates its own.
# Run this script again to rotate it, then restart the stack (infra/bootstrap.sh --e2e).
set -euo pipefail

dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
file="$dir/test-only-service-account.json"
project_id="janaza-e2e"
client_email="test-only-fcm-sender@${project_id}.iam.gserviceaccount.com"
token_uri="http://fcm:8080/token"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$work/key.pem" 2>/dev/null
# 40 hex characters, like Google's key ids.
private_key_id="$(openssl rand -hex 20)"
client_id="$(od -An -N8 -tu8 /dev/urandom | tr -d ' \n')"
# The PEM on one JSON line, newlines escaped, as Google writes it.
private_key="$(awk '{ printf "%s\\n", $0 }' "$work/key.pem")"

cat > "$file" <<EOF
{
  "type": "service_account",
  "project_id": "${project_id}",
  "private_key_id": "${private_key_id}",
  "private_key": "${private_key}",
  "client_email": "${client_email}",
  "client_id": "${client_id}",
  "auth_uri": "http://fcm:8080/o/oauth2/auth",
  "token_uri": "${token_uri}",
  "auth_provider_x509_cert_url": "http://fcm:8080/oauth2/v1/certs",
  "client_x509_cert_url": "http://fcm:8080/robot/v1/metadata/x509/test-only-fcm-sender",
  "universe_domain": "googleapis.com"
}
EOF

echo "Wrote the test-only service account ${client_email} to ${file}."
