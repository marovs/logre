#!/usr/bin/env bash
# Needs fonttools 4 (pip install fonttools).
set -euo pipefail
cd "$(dirname "$0")"
weights="$(mktemp --suffix .ttf)"
trap 'rm -f "$weights"' EXIT
fonttools varLib.instancer Rubik.ttf wght=400:800 -o "$weights" -q
fonttools subset "$weights" --layout-features='*' --name-IDs='*' --notdef-outline \
  --unicodes="U+0000-00FF,U+0100-017F,U+018F,U+0192,U+0218-021B,U+02BB-02BC,U+02C6,U+02DA,U+02DC,U+0300-0304,U+0306-030C,U+0327-0328,U+1E80-1E85,U+1E9E,U+1EF2-1EF3,U+2000-206F,U+2070-209F,U+20A0-20C0,U+2113,U+2122,U+2190-2193,U+2212,U+2215,U+2248,U+2260,U+2264-2265,U+FEFF,U+FFFD" \
  --output-file=../app/src/main/res/font/rubik.ttf
