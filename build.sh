#!/bin/bash
# Builds ../builds/app/EverpalTest-1.1.apk. DEBUG=1 builds a debuggable copy (test hook) as EverpalTest-1.1-debug.apk.
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-$HOME/Android/Sdk}
BT=$SDK/build-tools/36.0.0
JAR=$SDK/platforms/android-36/android.jar
CC=$SDK/ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin
OUT=../builds/app/EverpalTest-1.1${DEBUG:+-debug}.apk
B=$(mktemp -d)
trap 'rm -rf -- "$B"' EXIT
mkdir -p "$B"/{check,obj,dex} "$(dirname "$OUT")"

javac -nowarn -d "$B/check" java/dev/everpal/test/Calc.java check/CalcCheck.java
java -ea -cp "$B/check" dev.everpal.test.CalcCheck

for abi in arm64-v8a:aarch64 x86_64:x86_64; do
    mkdir -p "$B/apk/lib/${abi%:*}"
    "$CC/${abi#*:}-linux-android31-clang" -shared -fPIC -O2 -s -Wall -Wno-unused-parameter jni/native.c \
        -o "$B/apk/lib/${abi%:*}/libeverpal.so" -Wl,-z,max-page-size=16384 -lvulkan -landroid
done

"$BT/aapt2" compile --dir res -o "$B/res.zip"
"$BT/aapt2" link -o "$B/unsigned.apk" --manifest AndroidManifest.xml -I "$JAR" --java "$B/gen" -A assets -0 mp4 -0 webm ${DEBUG:+--debug-mode} "$B/res.zip"

javac -Xlint:-options -source 17 -target 17 -classpath "$JAR" -d "$B/obj" java/dev/everpal/test/*.java "$B/gen/dev/everpal/test/R.java"
"$BT/d8" --release --min-api 31 --lib "$JAR" --output "$B/dex" $(find "$B/obj" -name '*.class')
cp "$B/dex/classes.dex" "$B/apk/"
(cd "$B/apk" && zip -q ../unsigned.apk classes.dex && zip -q -0 -r ../unsigned.apk lib)
"$BT/zipalign" -f -P 16 4 "$B/unsigned.apk" "$B/aligned.apk"

KS=$HOME/.android/debug.keystore
[ -f "$KS" ] || keytool -genkeypair -keystore "$KS" -storepass android -keypass android -alias androiddebugkey \
    -dname "CN=Android Debug" -keyalg RSA -keysize 2048 -validity 10000
"$BT/apksigner" sign --ks "$KS" --ks-pass pass:android --key-pass pass:android --v4-signing-enabled false --out "$OUT" "$B/aligned.apk"
"$BT/apksigner" verify "$OUT"
ls -l "$OUT"
sha256sum "$OUT"
