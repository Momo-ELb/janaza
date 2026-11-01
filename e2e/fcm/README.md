# Fake FCM and test-only service account

> **TEST-ONLY SERVICE ACCOUNT. Never use it outside the Janaza end-to-end tests.**
> The private key of `test-only-service-account.json` is committed to git, so it is public: anyone can sign with it.
> It belongs to no Google project. Only the fake FCM of the e2e stack trusts it. Never configure this file, or a copy
> of its key, in any other environment. It is Janaza's own: generated for this repository, it differs from
> StageKamp's.

The e2e stack sends the pushes to a fake FCM instead of Google (StageKamp ADR 0008). The backend sends its first pushes
with M2-32 (data messages with the announcement id only, ADR 0004); until then the tests check the fake on its own
(`tests/api/fake-fcm.spec.ts`).

- `server.ts`: the fake, a Node server without npm dependency. Node runs the TypeScript file as is (type stripping).
- `test-only-service-account.json`: a Google service-account key file (same fields as a real one) for the project
  `janaza-e2e`, whose `token_uri` is the fake's, `http://fcm:8080/token`.
- `generate-test-service-account.sh`: regenerates it (OpenSSL). Restart the stack afterwards.

`infra/compose.e2e.yaml` runs the fake as the service `fcm` (image `docker.io/library/node:24.21.0-alpine`), mounts
the service account read-only into the backend, and sets `FCM_CREDENTIALS_FILE` and `FCM_API_URL=http://fcm:8080`. The
fake listens on `127.0.0.1:8091` on the host (`FAKE_FCM_PORT`; StageKamp's fake keeps 8090), where the tests read the
messages it received. Start the stack with `infra/bootstrap.sh --e2e`.

## Endpoints

| Request                                                                                      | Answer                                                                                          |
| -------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------- |
| `POST /token`, form `grant_type=urn:ietf:params:oauth:grant-type:jwt-bearer&assertion=<JWT>` | `200 {"access_token": "ya29.e2e-…", "expires_in": 3600, "token_type": "Bearer"}`                |
| `POST /v1/projects/janaza-e2e/messages:send`, `Authorization: Bearer <access token>`         | `200 {"name": "projects/janaza-e2e/messages/0:…"}`, or the error of a test device token (below) |
| `GET /test/messages?token=<device token>`                                                    | `200`, the JSON array of the bodies received for this device token, oldest first                |
| `GET /test/all-messages`                                                                     | `200`, the JSON array of every body received, whatever its device token, grouped by token       |
| `GET /health`                                                                                | `200 {"status": "UP"}` (healthcheck)                                                            |

**Token exchange.** The fake checks the assertion as Google does: an RS256 JWT signed by the key of the service
account, `iss` its `client_email`, `scope` with `https://www.googleapis.com/auth/firebase.messaging`, `aud` its
`token_uri`, `iat` not in the future (60 s of skew), `exp` in the future and at most one hour after `iat`. Otherwise it
answers `400 {"error": "invalid_grant", "error_description": "Invalid JWT: …"}`, or `unsupported_grant_type` for
another grant type. Access tokens start with `ya29.e2e-`, so the log check of the e2e workflow finds one written to
the backend's logs.

**Send.** Without a valid access token: `401` with `status: UNAUTHENTICATED`. Every message received with a valid
token is recorded, whatever the answer. A body that is not JSON, or without `message.token`, gets `400
INVALID_ARGUMENT`. The fake does not check the rest of the body: the tests compare it with the contract.

## Test device tokens

The answer depends on the prefix of `message.token`. Errors use the format of FCM's HTTP v1 API
(`google.rpc.Status` with an `FcmError` detail):

| Prefix                    | Status | `error.status`      | `details[].errorCode`                                                     | Effect in the backend (from M2-32) |
| ------------------------- | ------ | ------------------- | ------------------------------------------------------------------------- | ---------------------------------- |
| `e2e-unregistered-`       | 404    | `NOT_FOUND`         | `UNREGISTERED`                                                            | device deleted                     |
| `e2e-invalid-argument-`   | 400    | `INVALID_ARGUMENT`  | `INVALID_ARGUMENT`, and a `BadRequest` field violation on `message.token` | device deleted                     |
| `e2e-sender-id-mismatch-` | 403    | `PERMISSION_DENIED` | `SENDER_ID_MISMATCH`                                                      | device deleted                     |
| `e2e-unavailable-`        | 503    | `UNAVAILABLE`       | `UNAVAILABLE`                                                             | transient error, retried           |
| any other                 | 200    |                     |                                                                           | device accepted                    |

For example, the answer to an `e2e-unregistered-…` token:

```json
{
  "error": {
    "code": 404,
    "message": "Requested entity was not found.",
    "status": "NOT_FOUND",
    "details": [{ "@type": "type.googleapis.com/google.firebase.fcm.v1.FcmError", "errorCode": "UNREGISTERED" }]
  }
}
```

The tests give every device a token of its own (`e2e-<uuid>`, after the prefix if any) and read only the messages of
their tokens, so tests and workers never see each other's messages. The fake keeps the messages until it restarts.
