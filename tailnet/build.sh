#!/bin/sh
# Builds tailnet.aar, which the Android app is built with. Needs Go, gomobile and the Android NDK:
#   go install golang.org/x/mobile/cmd/gomobile@latest golang.org/x/mobile/cmd/gobind@latest
set -e
cd "$(dirname "$0")"
: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"
export ANDROID_NDK_HOME="${ANDROID_NDK_HOME:-$ANDROID_HOME/ndk/28.2.13676358}"
gomobile bind -target=android/arm64,android/arm,android/amd64 -androidapi 24 -trimpath \
    -ldflags='-s -w -checklinkname=0' -javapkg org.spotube.spotube.spottyfly -o tailnet.aar .
rm -f tailnet-sources.jar
