#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
adb reverse tcp:8787 tcp:8787
adb reverse tcp:9787 tcp:9787
app="$(sed -n 's/^logre.applicationId=//p' gradle.properties).debug"
limit=20m
args=()

# CI splits the tests over several machines, such as "2/3". Without a shard, all of them run.
if [[ -n ${ANDROID_SHARD:-} ]]; then
  [[ $ANDROID_SHARD =~ ^([1-9][0-9]*)/([1-9][0-9]*)$ ]] && ((BASH_REMATCH[1] <= BASH_REMATCH[2])) || {
    echo "Invalid ANDROID_SHARD: $ANDROID_SHARD" >&2
    exit 1
  }
  part=${BASH_REMATCH[1]} parts=${BASH_REMATCH[2]}
  limit=10m
  runner=android.testInstrumentationRunnerArguments
  args=("-P$runner.numShards=$parts" "-P$runner.shardIndex=$((part - 1))")
  # Otherwise the emulator's own apps can put "isn't responding" in front of every test.
  adb shell settings put global hide_error_dialogs 1
  adb shell am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS > /dev/null
  results=app/build/shard
  rm -rf "$results" app/build/outputs/androidTest-results/connected
  mkdir -p "$results"
  echo "$ANDROID_SHARD" > "$results/shard.txt"
  ./gradlew :app:installDebug :app:installDebugAndroidTest
  adb shell am instrument -w -r -e log true "$app.test/androidx.test.runner.AndroidJUnitRunner" > "$results/all-tests.txt"
  adb uninstall "$app.test" > /dev/null
fi

adb uninstall "$app" > /dev/null || true
# On a shard the emulator is new, and what went wrong while it started can matter too.
since=()
[[ -n ${ANDROID_SHARD:-} ]] || since=(-T "$(adb shell date "+%m-%d_%H:%M:%S.000" | tr _ " ")")
status=0
timeout "$limit" ./gradlew :app:connectedDebugAndroidTest "${args[@]}" || status=$?
# Shows in the log of every run how often a test had to sign in again.
adb logcat -d "${since[@]}" -s TestBackend:W | grep "Signs in again" || true
if [[ -n ${ANDROID_SHARD:-} ]]; then
  find app/build/outputs/androidTest-results/connected -name 'TEST-*.xml' -exec cp {} "$results" \; || ((status)) || status=1
fi
if ((status)); then
  if ((status == 124)); then
    echo "The time limit stopped the tests. They had not finished after $limit, which is the limit in firebase/android-test.sh." >&2
    echo "Look in app/build/device-log.txt for what the phone was doing." >&2
  fi
  adb logcat -d "${since[@]}" > app/build/device-log.txt
  adb shell dumpsys window >> app/build/device-log.txt
  # Stopping Gradle doesn't stop the tests on the phone.
  adb shell am force-stop "$app"
  exit 1
fi
