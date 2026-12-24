#!/usr/bin/env bash
# Lancé par ci.yml une fois l'émulateur démarré : parcours E2E (debug), puis contrôle de l'APK de release.
set -euo pipefail

./gradlew connectedDebugAndroidTest --stacktrace
python3 .github/scripts/release_smoke.py apk/apk/release/app-release.apk
