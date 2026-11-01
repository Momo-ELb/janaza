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
#
# Safety checks, before anything is built or recreated:
#   - the host ports must not be StageKamp's (5432, 8080, 8090), neither in infra/.env nor exported in the shell: an
#     exported variable overrides infra/.env for compose commands run by hand and for the e2e tests (e2e/support/env.ts),
#     which would then target StageKamp's stack. The other variables of infra/.env exported in the shell are reported;
#   - no e2e run may hold the stack's database (advisory lock of e2e/support/run-lock.ts): rebuilding or recreating the
#     backend under a run breaks it. Checked before the build and again before the recreation;
#   - infra/.env, which holds the database password, is readable by its owner only.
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

# A random secret of 32 bytes in hexadecimal: the database password, the internal token of the public pages (M2-19).
random_secret() {
    head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n'
}
if [[ ! -f .env ]]; then
    password="$(head -c 16 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    internal_token="$(random_secret)"
    # The file holds the database password: owner only (umask in a subshell, for this file alone).
    (umask 077 && sed -e "s/^POSTGRES_PASSWORD=.*/POSTGRES_PASSWORD=${password}/" \
        -e "s/^JANAZA_INTERNAL_TOKEN=.*/JANAZA_INTERNAL_TOKEN=${internal_token}/" .env.example > .env)
    echo "Created infra/.env with a random local password and internal token."
fi
# A file created before the umask above may be readable by others.
chmod go-rwx .env
# Variables added to .env.example after infra/.env was created (SPRINGDOC_SWAGGER_UI_ENABLED, FIREBASE_PROJECT_ID...):
# copy them with their example value, since compose.yaml no longer has a local default for them. The secrets get a
# random value instead (JANAZA_INTERNAL_TOKEN, M2-19).
while IFS= read -r line; do
    key="${line%%=*}"
    if [[ "$key" != POSTGRES_PASSWORD ]] && ! grep -q "^${key}=" .env; then
        if [[ "$key" == JANAZA_INTERNAL_TOKEN ]]; then
            printf '%s=%s\n' "$key" "$(random_secret)" >> .env
            echo "Added ${key} to infra/.env (random value)."
        else
            printf '%s\n' "$line" >> .env
            echo "Added ${key} to infra/.env (value of infra/.env.example)."
        fi
    fi
done < <(grep -E '^[A-Z][A-Z0-9_]*=' .env.example)

# StageKamp's host ports (StageKamp's infra/.env.example: PostgreSQL, backend, fake FCM).
stagekamp_ports=" 5432 8080 8090 "
port_keys=(POSTGRES_PORT BACKEND_PORT FAKE_FCM_PORT)
refuse=0
exported=()
mapfile -t env_keys < <(grep -oE '^[A-Z][A-Z0-9_]*' .env | sort -u)
for key in "${env_keys[@]}"; do
    [[ -n "${!key+set}" ]] || continue
    exported+=("$key")
    if [[ " ${port_keys[*]} " == *" ${key} "* && "$stagekamp_ports" == *" ${!key} "* ]]; then
        echo "${key}=${!key} is exported in this shell: that is StageKamp's port. Compose commands run by hand and the" \
            "e2e tests would use it instead of infra/.env, and target StageKamp's stack." \
            "Unset it (unset ${key}), or run: env -u ${key} infra/bootstrap.sh" >&2
        refuse=1
    fi
done
if ((refuse)); then
    exit 1
fi
if ((${#exported[@]})); then
    echo "Warning: ${exported[*]} exported in this shell. This script uses infra/.env, but compose commands run by" \
        "hand and the e2e tests use the shell's values. Unset them unless that is intended." >&2
fi

set -a
# shellcheck source=/dev/null
source .env
set +a

for key in "${port_keys[@]}"; do
    if [[ "$stagekamp_ports" == *" ${!key:-} "* ]]; then
        echo "infra/.env sets ${key}=${!key}: that is StageKamp's port. Use Janaza's ports (infra/.env.example)." >&2
        exit 1
    fi
done

# Commit baked into the backend image (build argument of compose.yaml) and recorded by the content import
# (content_import.git_commit, M2-12): HEAD of the repository, empty outside a git repository. Uncommitted changes are
# built too: locally, the commit is a hint, not a proof.
GIT_COMMIT="$(git -C "$infra_dir/.." rev-parse --verify --quiet HEAD 2>/dev/null || true)"
export GIT_COMMIT

# Lock of the e2e runs (e2e/support/run-lock.ts): PostgreSQL advisory lock on the key pair "JNZ", "E2E" (0x4a4e5a,
# 0xe2e), held by the runner from global setup to global teardown.
e2e_lock_query="select a.application_name || ' (since ' || to_char(a.backend_start, 'YYYY-MM-DD HH24:MI:SS') || ')'
    from pg_locks l join pg_stat_activity a on a.pid = l.pid
    where l.locktype = 'advisory' and l.granted and l.classid = $((0x4a4e5a)) and l.objid = $((0xe2e))
      and l.objsubid = 2"

# Refuses to go on ($1: what would happen) while an e2e run holds the lock. A stopped stack, or a database that does
# not accept connections yet, has no run. The output is matched anywhere in a line: "podman compose" prefixes it with
# terminal escapes.
refuse_during_e2e_run() {
    local out holder
    # shellcheck disable=SC2016 # expanded by the shell of the container
    out="$("${compose[@]}" "${compose_files[@]}" exec -T postgres sh -c '
        pg_isready -q -U "$POSTGRES_USER" -d "$POSTGRES_DB" || { echo "e2e-lock-state=down"; exit 0; }
        holders="$(psql -X -qtA -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c "$1")" \
            || { echo "e2e-lock-state=error"; exit 0; }
        echo "e2e-lock-state=up"
        printf "%s\n" "$holders" | sed "/^\$/d; s/^/e2e-lock-holder=/"' sh "$e2e_lock_query" 2>/dev/null)" || true
    case "$out" in
        *e2e-lock-state=error*)
            echo "Cannot check whether an e2e run uses the stack (query on pg_locks failed): not going to $1 the" \
                "backend. Retry, or inspect: (cd infra && ${compose[*]} ${compose_files[*]} logs postgres)" >&2
            exit 1
            ;;
        *e2e-lock-state=up*)
            holder="$(printf '%s\n' "$out" | sed -n 's/.*e2e-lock-holder=//p')"
            if [[ -n "$holder" ]]; then
                echo "An e2e run holds the stack's database: ${holder//$'\n'/; }." >&2
                echo "Not going to $1 the backend under it. Wait for the end of the run (or stop it), then rerun" \
                    "infra/bootstrap.sh." >&2
                exit 1
            fi
            ;;
    esac
}

refuse_during_e2e_run rebuild
"${compose[@]}" "${compose_files[@]}" build
refuse_during_e2e_run recreate
# No --remove-orphans: podman-compose 1.6 removes every container of the project with it, and then hangs.
"${compose[@]}" "${compose_files[@]}" up -d
# podman-compose 1.6 keeps the old backend container running on a rebuilt image: recreate the backend alone, so that
# PostgreSQL and the key server keep their connections (a psql session in progress).
"${compose[@]}" "${compose_files[@]}" up -d --force-recreate --no-deps backend

health_url="http://127.0.0.1:${BACKEND_PORT:-8081}/actuator/health"
echo "Waiting for the backend on ${health_url} ..."
for _ in $(seq 1 90); do
    if curl -fsS "$health_url" 2>/dev/null | grep -q '"status":"UP"'; then
        echo "Stack is up:"
        echo "  backend   http://127.0.0.1:${BACKEND_PORT:-8081}"
        echo "  postgres  127.0.0.1:${POSTGRES_PORT:-5433} (db ${POSTGRES_DB}, user ${POSTGRES_USER})"
        drafts="${JANAZA_CONTENT_SERVE_DRAFTS:-false}"
        [[ ${#compose_files[@]} -gt 2 ]] && drafts="true (compose.e2e.yaml)"
        echo "  content   commit ${GIT_COMMIT:-unknown}, drafts served: ${drafts}"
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
