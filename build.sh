#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
source scripts/android-env.sh
export LC_ALL=C.UTF-8 TZ=UTC
rm -rf build
mkdir -p build/{classes,dex} out
rm -f out/JingJie-unsigned.apk
python3 scripts/deps.py
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/resources.apk -I "$AJAR" --manifest AndroidManifest.xml build/res.zip
find src -name '*.java' | sort > build/sources.txt
compile_java -encoding UTF-8 -source 8 -target 8 -Xlint:-options -bootclasspath "$BT/core-lambda-stubs.jar:$AJAR" \
 -classpath "build/annotations.jar:$(printf '%s:' build/libs/*.jar)" -d build/classes @build/sources.txt
(cd build/classes && find . -name '*.class' | sort | zip -q -X ../app.jar -@)
java -Xmx1800m -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$AJAR" --output build/dex build/app.jar build/libs/*.jar
cp build/resources.apk build/packed.apk
touch -t 200001010000 build/dex/*.dex build/native/lib/arm64-v8a/*.so
(cd build/dex && zip -q -X ../packed.apk classes*.dex)
(cd build/native && zip -q -X -0 ../packed.apk lib/arm64-v8a/lib{conscrypt_jni,spake2}.so)
"$BT/zipalign" -f -P 16 4 build/packed.apk out/JingJie-unsigned.apk
"$BT/zipalign" -c -P 16 4 out/JingJie-unsigned.apk
"$BT/aapt2" dump badging out/JingJie-unsigned.apk > build/badging.txt
head -1 build/badging.txt
sha256sum out/JingJie-unsigned.apk
