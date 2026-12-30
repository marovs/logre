#!/usr/bin/env bash
# Builds and signs the app for real phones. README.md, "Install on real phones", says how to use it.
set -euo pipefail
cd "$(dirname "$0")/.."

stop() {
  printf 'STOPPED: %s\n' "$@" >&2
  exit 1
}

export LOGRE_RELEASE_DIR=${LOGRE_RELEASE_DIR:-$HOME/logre-release}
services=$LOGRE_RELEASE_DIR/google-services.json
key=$LOGRE_RELEASE_DIR/logre-key.p12
built=$LOGRE_RELEASE_DIR/built
sdk=${ANDROID_HOME:-$(sed -n 's/^sdk.dir=//p' local.properties 2> /dev/null || true)}
export ANDROID_HOME=${sdk:-$HOME/Android/Sdk}
tools=$ANDROID_HOME/build-tools/37.0.0
is_jdk_25() { [[ $(javac -version 2>&1) == "javac 25"* ]]; }
if ! is_jdk_25 && command -v brew > /dev/null; then
  export JAVA_HOME=$(brew --prefix openjdk@25)
  PATH=$JAVA_HOME/bin:$PATH
fi

missing=()
[[ -f $services ]] || missing+=("google-services.json is missing. Download it from Firebase, and put it here: $services")
[[ -f $key ]] || missing+=("The signing key is missing. It should be here: $key. If there is a backup, use that. Never make a new one after the first install")
[[ -x $tools/apksigner ]] || missing+=("Android's build tools 37.0.0 are missing. They should be here: $tools")
is_jdk_25 || missing+=("JDK 25 is missing. Set JAVA_HOME to it, and put its bin folder first in PATH")
((${#missing[@]} == 0)) || stop "${missing[@]}"

[[ -z $(git status --porcelain) ]] || stop "This folder has changes that aren't in main. Build from a clean copy of main"
git fetch --quiet origin main
[[ $(git rev-parse HEAD) == $(git rev-parse origin/main) ]] || stop "This isn't the newest main. Run: git switch --detach origin/main"

version=$(sed -n 's/^logre.version=//p' gradle.properties)
mkdir -p "$built"
last=$(find "$built" -name 'logre-*.apk' -printf '%f\n' | sed -n 's/^logre-\([0-9]*\)\.apk$/\1/p' | sort -n | tail -1)
[[ $version =~ ^[1-9][0-9]*$ ]] || stop "logre.version in gradle.properties must be a whole number"
((version > ${last:-0})) || stop "Version $last is already built, and this is $version. Raise logre.version in gradle.properties, through a PR"

project=$(python3 -c 'import json, sys; print(json.load(open(sys.argv[1]))["project_info"]["project_id"])' "$services") ||
  stop "$services can't be read. Download it again"
[[ -d firebase/node_modules ]] || npm ci --prefix firebase
npm run --silent --prefix firebase rules:check -- "$project" || stop "The rules must be sent before the app is built. The line above says how"

read -rsp "Password for the signing key (nothing shows while you type): " password < /dev/tty
echo
[[ -n $password ]] || stop "The password for the signing key is missing"
printf '%s\n' "$password" | keytool -list -keystore "$key" &> /dev/null || stop "That isn't the password for $key"

echo "Building. This takes a few minutes."
./gradlew --quiet --console=plain :app:assembleRelease
apk=app/build/outputs/apk/release/app-release-unsigned.apk
python3 release/check_apk.py "$apk" "$services" gradle.properties "$tools/aapt2"

new=$built/new.apk
trap 'rm -f "$new"' EXIT
printf '%s\n' "$password" | "$tools/apksigner" sign --ks "$key" --ks-pass stdin --v4-signing-enabled false --out "$new" "$apk" \
  &> "$built/signing.log" || stop "Signing failed. The reason is in $built/signing.log"
unset password
signer() { "$tools/apksigner" verify --print-certs "$1" 2> /dev/null | sed -n 's/^.*certificate SHA-256 digest: //p'; }
now=$(signer "$new")
[[ -n $now ]] || stop "The signature can't be read"
[[ -z $last || $now == $(signer "$built/logre-$last.apk") ]] ||
  stop "This is another key than version $last was signed with. The phones would refuse it. Find the right key"
mv "$new" "$built/logre-$version.apk"

echo
echo "Version $version is ready. Connect one phone, and run:"
echo "  $ANDROID_HOME/platform-tools/adb install -r $built/logre-$version.apk"
echo "It should say Success. If it doesn't, don't uninstall Logre: that loses the phone's place in the household."
