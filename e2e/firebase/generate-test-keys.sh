#!/usr/bin/env bash
# TEST-ONLY KEYS. Regenerates the RSA key pairs the end-to-end tests sign fake Firebase ID tokens with, and the key
# list the e2e stack serves to the backend (infra/compose.e2e.yaml), in the format of Google's
# https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com:
# a JSON object mapping each key id (kid) to a self-signed X.509 certificate in PEM.
#
# The private keys are committed on purpose (StageKamp ADR 0006, spec M1-08 section 5): they are public, so they must
# never be trusted anywhere but the e2e stack. They differ from StageKamp's: each repository generates its own.
# Run this script again to rotate them, then restart the stack (infra/bootstrap.sh --e2e).
set -euo pipefail

dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
keys_dir="$dir/test-only-keys"
key_list="$dir/public/x509.json"
# Two keys, as Google publishes during a rotation: the tests check that the backend picks the key named by the kid.
key_count=2
# The certificates outlive the project; nothing checks them but the backend of the e2e stack.
validity_days=36500

warning="TEST-ONLY KEY. DO NOT USE IT OUTSIDE THE JANAZA END-TO-END TESTS.
This RSA private key is committed to git, so it is public. It signs the fake Firebase ID tokens of e2e/,
which only the e2e stack accepts (infra/compose.e2e.yaml, Firebase project janaza-e2e).
Never configure it, or its certificate, in any other environment. Regenerate: e2e/firebase/generate-test-keys.sh"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

rm -rf "$keys_dir"
mkdir -p "$keys_dir" "$(dirname "$key_list")"

entries=()
for n in $(seq 1 "$key_count"); do
    openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$work/key.pem" 2>/dev/null
    openssl req -x509 -new -key "$work/key.pem" -sha256 -days "$validity_days" \
        -subj "/CN=Janaza e2e test key ${n} - TEST ONLY" -out "$work/cert.pem"
    # 40 hex characters, like Google's key ids.
    kid="$(openssl x509 -in "$work/cert.pem" -outform DER | openssl dgst -sha1 -r | cut -c1-40)"
    { printf '%s\n\n' "$warning"; cat "$work/key.pem"; } > "$keys_dir/$kid.pem"
    # The PEM on one JSON line, newlines escaped, as Google serves it.
    certificate="$(awk '{ printf "%s\\n", $0 }' "$work/cert.pem")"
    entries+=("  \"$kid\": \"$certificate\"")
done

{
    echo "{"
    for i in "${!entries[@]}"; do
        separator=","
        [[ $i -eq $((${#entries[@]} - 1)) ]] && separator=""
        echo "${entries[$i]}${separator}"
    done
    echo "}"
} > "$key_list"

echo "Wrote ${key_count} test-only keys to ${keys_dir} and their certificates to ${key_list}."
