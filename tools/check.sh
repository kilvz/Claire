#!/usr/bin/env bash
# Shared check commands for CI and local use: every CI job runs one section; locally, no arguments runs them all.
#   tools/check.sh            # everything
#   tools/check.sh core cli   # only these sections: core | cli | app | relay
# Requires: JDK 17 for core and app; the app also needs the Android SDK and Go (the APK carries the program built from companions/tailscale); Python 3.10+ for cli; Go for relay.
set -euo pipefail
cd "$(dirname "$0")/.."
PY="${PYTHON:-python3}"

core() {
  ./gradlew :core:test --stacktrace
}

cli() {
  # cliTest first runs cliContractTest (calling the Python CLI through a real subprocess), then the unittest suite under companions/mika/tests.
  ./gradlew :core:cliTest -PmikaPython="$PY" --stacktrace
  "$PY" -m unittest discover -s tools/i18n -v
  "$PY" tools/i18n/translations.py check
  "$PY" -m unittest discover -s tools -p 'test_pull_logs.py' -v
  "$PY" -m unittest discover -s tools/voice-models -v
  "$PY" -m unittest discover -s plugins -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/mcp/tests -p 'test_*.py' -v
  "$PY" tools/mcp/build_catalog.py --check
  "$PY" -m unittest discover -s tools/sandbox -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/release -p 'test_*.py' -v
  "$PY" -m unittest discover -s tools/models -p 'test_*.py' -v
}

app() {
  (cd companions/tailscale && go vet ./... && go test ./...)
  # assembleDebug verifies the packaging paths unit tests cannot touch; device tests are compiled but not run.
  ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:compileDebugAndroidTestKotlin --stacktrace
  # Existing problems are frozen in app/lint-baseline.xml; only new error-level problems fail.
  ./gradlew :app:lintDebug --stacktrace
}

relay() {
  (cd companions/relay && go test ./...)
  # relayTest first builds the real gateway with go build, then runs the full Kotlin -> gateway -> tunnel chain over loopback.
  ./gradlew :core:relayTest --stacktrace
}

steps=("$@")
[ ${#steps[@]} -eq 0 ] && steps=(core cli app relay)
for s in "${steps[@]}"; do
  case "$s" in
    core|cli|app|relay) echo "== $s"; "$s" ;;
    *) echo "Unknown check section: $s (choose core, cli, app or relay)" >&2; exit 2 ;;
  esac
done
