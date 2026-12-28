#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
adb reverse tcp:8787 tcp:8787
adb reverse tcp:9787 tcp:9787
adb uninstall "$(sed -n 's/^logre.applicationId=//p' gradle.properties).debug" > /dev/null || true
adb logcat -c || true
./gradlew :app:connectedDebugAndroidTest || {
  adb logcat -d > app/build/device-log.txt
  exit 1
}
