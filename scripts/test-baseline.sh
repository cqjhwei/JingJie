#!/usr/bin/env bash
# Replay only the tests shared by 6.7, 6.8 and 6.9 using an already compiled project.
set -euo pipefail
project="$(cd "${1:-.}" && pwd)"
cd "$(dirname "$0")/.."
source scripts/android-env.sh
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
test -f "$project/build/classes/com/az/skipad/SkipAdService.class"
test -d "$project/build/testlibs"
cp="$tmp:$project/build/annotations.jar:$project/build/classes"
for jar in "$project"/build/testlibs/*.jar "$project"/build/libs/*.jar; do
  [[ "$jar" == */android-all-instrumented-* ]] || cp="$cp:$jar"
done
support=("$project"/build/testlibs/android-all-instrumented-*.jar)
compile_java -encoding UTF-8 -proc:none -classpath "$AJAR:$cp" -d "$tmp" tests/SkipBaselineTest.java
java -Drobolectric.enabledSdks=34 -DpaceBaseline=true -Xmx1600m -Drobolectric.offline=true \
  -Drobolectric.dependency.dir="$project/build/testlibs" -cp "$cp:$AJAR:${support[-1]}" \
  org.junit.runner.JUnitCore com.az.skipad.SkipBaselineTest
