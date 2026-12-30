#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
source scripts/android-env.sh
[[ -d build/classes ]] || bash build.sh
mkdir -p build/robo
python3 scripts/deps.py test
cp="build/annotations.jar:build/classes:build/robo:$(printf '%s:' build/testlibs/*.jar build/libs/*.jar)"
compile_java -encoding UTF-8 -proc:none -classpath "$cp" -d build/robo tests/*.java
java -Xmx1900m -Drobolectric.offline=true -Drobolectric.dependency.dir="$PWD/build/testlibs" \
 -cp "$cp" org.junit.runner.JUnitCore com.az.skipad.AndroidBootTest com.az.skipad.RecoveryTest
