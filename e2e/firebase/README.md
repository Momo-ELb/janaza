# Test-only Firebase keys

> **TEST-ONLY KEYS. Never use them outside the Janaza end-to-end tests.**
> The private keys in `test-only-keys/` are committed to git, so they are public: anyone can sign a token with them.
> Only the e2e stack trusts them. Never configure these keys or their certificates in any other environment.
> They are Janaza's own: generated for this repository, they differ from StageKamp's.

The e2e tests sign fake Firebase ID tokens (RS256) with these keys (StageKamp ADR 0006, spec M1-08 section 5):

- `test-only-keys/<kid>.pem`: the RSA private keys (PKCS#8), named by their key id (`kid`).
- `public/x509.json`: their self-signed X.509 certificates, `kid` → PEM, in the format of Google's
  `https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com`.
- `nginx.conf`: the key server of the e2e stack. `infra/compose.e2e.yaml` runs it (service `firebase-keys`, no host
  port) and gives the backend
  `FIREBASE_PUBLIC_KEYS_URL=http://firebase-keys/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com` and
  `FIREBASE_PROJECT_ID=janaza-e2e`. The backend accepts another key list than Google's for the test projects only
  (`janaza-local`, `janaza-test`, `janaza-e2e`).

`support/firebase.ts` signs the tokens of the tests with these keys, for the project `janaza-e2e`.

Start the e2e stack with `infra/bootstrap.sh --e2e`. To rotate the keys, run `./generate-test-keys.sh` (OpenSSL), then
restart the stack.
