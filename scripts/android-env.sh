#!/usr/bin/env bash
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-${ANDROID_SDK:-$HOME/Android/Sdk}}}"
BT="$SDK/build-tools/35.0.1"
AJAR="$SDK/platforms/android-34/android.jar"
for f in "$BT"/{aapt2,zipalign,apksigner,lib/d8.jar} "$AJAR"; do
  [[ -f "$f" ]] || { echo "Missing $f" >&2; exit 1; }
done
compile_java() { java -m jdk.compiler/com.sun.tools.javac.Main "$@"; }
