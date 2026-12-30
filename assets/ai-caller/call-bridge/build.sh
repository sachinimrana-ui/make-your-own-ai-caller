#!/bin/sh
# Builds out/bridge.jar, run on the phone with app_process. Needs JDK 17+ on PATH and ANDROID_HOME.
set -e
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK folder}"
command -v cygpath >/dev/null && ANDROID_HOME="$(cygpath -m "$ANDROID_HOME")"
B="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"; J="$(ls -d "$ANDROID_HOME"/platforms/*/android.jar | sort -V | tail -1)"
rm -rf out; mkdir -p out/classes
javac -nowarn -source 17 -target 17 -classpath "$J" -d out/classes src/dev/aicaller/bridge/*.java
java -cp "$B/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 33 --lib "$J" --output out/bridge.jar $(find out/classes -name '*.class')
