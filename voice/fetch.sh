#!/bin/sh
# Fetches the engine the DJ's downloadable voice runs on (sherpa-onnx, Apache-2.0, with ONNX Runtime, MIT) and keeps
# only what is used. Run once before building the Android app. ABIS adds processors, e.g. ABIS="arm64-v8a x86_64"
# for an emulator.
set -eu
cd "$(dirname "$0")"
VERSION=1.12.40 # 2.0 no longer reads these voices.
SHA=a7699d6a2e638a38791b2459cb0099c7577e6e5fca6b8ae916742c872a618b82
mkdir -p libs cache
AAR="cache/sherpa-onnx-$VERSION.aar"
[ -f "$AAR" ] || curl -fsSL -o "$AAR" "https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/sherpa-onnx-$VERSION.aar"
echo "$SHA  $AAR" | sha256sum -c - >/dev/null
work=$(mktemp -d)
unzip -q "$AAR" AndroidManifest.xml classes.jar -d "$work"
for abi in ${ABIS:-arm64-v8a}; do
    unzip -q "$AAR" "jni/$abi/libonnxruntime.so" "jni/$abi/libsherpa-onnx-jni.so" -d "$work"
done
rm -f libs/sherpa-onnx.aar
(cd "$work" && zip -qr "$OLDPWD/libs/sherpa-onnx.aar" .)
rm -rf "$work"
echo "voice/libs/sherpa-onnx.aar: ${ABIS:-arm64-v8a}"
