#!/usr/bin/env bash
# Starts the full local stack (PostgreSQL + PostGIS, backend) in one command.
# Works with Docker Compose or Podman (podman compose / podman-compose).
#
#   infra/bootstrap.sh         local stack (compose.yaml)
#   infra/bootstrap.sh --e2e   stack of the end-to-end tests: compose.yaml + compose.e2e.yaml, whose key server
#                              publishes the test-only Firebase keys of e2e/firebase/ (Firebase project janaza-e2e),
#                              and whose fake FCM receives the pushes (e2e/fcm/, test-only service account)
#
# The host ports (infra/.env: 5433, 8081, 8091) differ from StageKamp's, so that both stacks run side by side.
# Switching from one to the other recreates the backend with the configuration of the chosen stack. After the e2e
# stack, the local one leaves the key server running, unused: stop both with the files of the e2e stack (printed below).
set -euo pipefail

compose_files=(-f compose.yaml)
case "${1:-}" in
    "") ;;
    --e2e) compose_files+=(-f compose.e2e.yaml) ;;
    *)
        echo "Usage: infra/bootstrap.sh [--e2e]" >&2
        exit 2
        ;;
esac

infra_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$infra_dir"

if docker compose version >/dev/null 2>&1; then
    compose=(docker compose)
elif command -v docker-compose >/dev/null 2>&1; then
    compose=(docker-compose)
elif podman compose version >/dev/null 2>&1; then
    compose=(podman compose)
elif command -v podman-compose >/dev/null 2>&1; then
    compose=(podman-compose)
else
    echo "No compose tool found. Install Docker Compose, or podman-compose (Fedora: sudo dnf install podman-compose)." >&2
    exit 1
fi

if [[ ! -f .env ]]; then
    password="$(head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    sed "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=${password}/" .env.example > .env
    echo "Created infra/.env with a random local password."
fi

set -a
# shellcheck source=/dev/null
source .env
set +a

# No --remove-orphans: podman-compose 1.6 removes every container of the project with it, and then hangs.
"${compose[@]}" "${compose_files[@]}" up -d --build
# podman-compose 1.6 rebuilds the backend image but keeps the old container running: recreate the backend alone, so
# that PostgreSQL and the key server keep their connections (an e2e run or a psql session in progress).
"${compose[@]}" "${compose_files[@]}" up -d --force-recreate --no-deps backend

health_url="http://127.0.0.1:${BACKEND_PORT:-8081}/actuator/health"
echo "Waiting for the backend on ${health_url} ..."
for _ in $(seq 1 90); do
    if curl -fsS "$health_url" 2>/dev/null | grep -q '"status":"UP"'; then
        echo "Stack is up:"
        echo "  backend   http://127.0.0.1:${BACKEND_PORT:-8081}"
        echo "  postgres  127.0.0.1:${POSTGRES_PORT:-5433} (db ${POSTGRES_DB}, user ${POSTGRES_USER})"
        if [[ ${#compose_files[@]} -gt 2 ]]; then
            echo "  firebase  test-only keys of e2e/firebase/, Firebase project janaza-e2e (e2e tests only)"
            echo "  fcm       fake FCM on http://127.0.0.1:${FAKE_FCM_PORT:-8091}, test-only service account of e2e/fcm/"
        fi
        echo "Stop it with: (cd infra && ${compose[*]} ${compose_files[*]} down)"
        exit 0
    fi
    sleep 2
done

echo "The backend did not become healthy. Logs: (cd infra && ${compose[*]} ${compose_files[*]} logs backend)" >&2
exit 1
