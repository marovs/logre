#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
adb reverse tcp:8787 tcp:8787
adb reverse tcp:9787 tcp:9787
adb uninstall "$(sed -n 's/^logre.applicationId=//p' gradle.properties).debug" > /dev/null || true
started=$(adb shell date "+%m-%d_%H:%M:%S.000" | tr _ " ")
timeout 10m ./gradlew :app:connectedDebugAndroidTest || {
  adb logcat -d -T "$started" > app/build/device-log.txt
  exit 1
}
