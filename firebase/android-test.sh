#!/usr/bin/env bash
set -euo pipefail
adb reverse tcp:8787 tcp:8787
adb reverse tcp:9787 tcp:9787
cd "$(dirname "$0")/.."
./gradlew :app:uninstallDebug
./gradlew :app:connectedDebugAndroidTest
