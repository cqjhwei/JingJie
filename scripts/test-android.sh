#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/android-env.sh
[[ -d build/classes ]] || bash build.sh
mkdir -p build/robo
python3 scripts/deps.py test
# Compile against the app SDK. The API 34 sandbox may need types referenced by
# newer shadows (VirtualDeviceListener); keep the newer API last for those types.
support=(build/testlibs/android-all-instrumented-17-*.jar)
cp="build/annotations.jar:build/classes:build/robo"
for jar in build/testlibs/*.jar build/libs/*.jar; do
  [[ "$jar" == */android-all-instrumented-* ]] || cp="$cp:$jar"
done
compile_java -encoding UTF-8 -proc:none -classpath "$AJAR:$cp" -d build/robo tests/*.java
for api in 34 37; do
  echo "Robolectric Android API $api"
  java -Xmx1900m -Drobolectric.offline=true -Drobolectric.dependency.dir="$PWD/build/testlibs" \
    -Drobolectric.enabledSdks="$api" -Djj.testSdk="$api" -cp "$cp:$AJAR:${support[0]}" org.junit.runner.JUnitCore \
    com.az.skipad.AndroidBootTest com.az.skipad.BootOrderingTest com.az.skipad.RecoveryTest \
    com.az.skipad.SkipBaselineTest com.az.skipad.SkipSafetyTest com.az.skipad.SplashRulesTest
done
