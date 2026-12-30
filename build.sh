#!/bin/sh
# SPDX-License-Identifier: Apache-2.0
# Build without an AOSP tree. Needs a JDK, Android build-tools and platforms/android-28.
#   ANDROID_HOME=... KEY=platform.pk8 CERT=platform.x509.pem ./build.sh
set -eu
: "${ANDROID_HOME:?}" "${KEY:?}" "${CERT:?}"
BT="${BUILD_TOOLS:-$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)}"
JAR="$ANDROID_HOME/platforms/android-28/android.jar"
rm -rf out && mkdir -p out/gen out/stubs out/classes out/dex

"$BT/aapt2" compile --dir res -o out/res.zip
"$BT/aapt2" link -I "$JAR" --manifest AndroidManifest.xml --java out/gen -o out/unsigned.apk out/res.zip

javac --release 8 -cp "$JAR" -d out/stubs $(find stubs -name '*.java')
javac --release 8 -cp "$JAR:out/stubs" -d out/classes $(find src out/gen -name '*.java')
# Only our classes go into the dex; the stubs come from the device.
"$BT/d8" --min-api 28 --lib "$JAR" --classpath out/stubs --output out/dex $(find out/classes -name '*.class')

python3 -c 'import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], "a"); z.write(sys.argv[2], "classes.dex"); z.close()' out/unsigned.apk out/dex/classes.dex
"$BT/zipalign" -f 4 out/unsigned.apk out/aligned.apk
"$BT/apksigner" sign --key "$KEY" --cert "$CERT" --out out/HiRMService.apk out/aligned.apk
echo out/HiRMService.apk
