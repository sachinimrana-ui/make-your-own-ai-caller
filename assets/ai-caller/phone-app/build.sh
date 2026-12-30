#!/bin/sh
# Builds ai-caller.apk without Gradle. Needs JDK 17+ on PATH and ANDROID_HOME with build-tools and a platform (API 36).
# Keep the keystore: updates must be signed with the same key. It is made on the first run and must never be published.
set -e
cd "$(dirname "$0")"
: "${ANDROID_HOME:?Set ANDROID_HOME to your Android SDK folder}"
command -v cygpath >/dev/null && ANDROID_HOME="$(cygpath -m "$ANDROID_HOME")"
B="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"; J="$(ls -d "$ANDROID_HOME"/platforms/*/android.jar | sort -V | tail -1)"
rm -rf out; mkdir -p out/classes
K="${KEYSTORE:-$HOME/.ai-caller/release.keystore}"; P="${KEYSTORE_PASSWORD:-android}"
"$B/aapt2" link -o out/app.apk -I "$J" --manifest AndroidManifest.xml
javac -nowarn -source 17 -target 17 -classpath "$J" -d out/classes src/dev/aicaller/app/*.java
java -cp out/classes dev.aicaller.app.Guard
java -cp "$B/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 33 --lib "$J" --output out $(find out/classes -name '*.class')
(cd out && jar uf app.apk classes.dex)
"$B/zipalign" -f 4 out/app.apk out/aligned.apk
mkdir -p "$(dirname "$K")"
[ -f "$K" ] || keytool -genkeypair -keystore "$K" -storepass "$P" -alias aicaller -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=AI Caller"
java -jar "$B/lib/apksigner.jar" sign --ks "$K" --ks-pass "pass:$P" --out ai-caller.apk out/aligned.apk
ls -l ai-caller.apk
