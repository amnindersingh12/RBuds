#!/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Builds the app with only a JDK and the Android SDK. Set BT and JAR to your SDK paths.
# To sign it, set KEY to your keystore file and KEY_PASS to its password. Keep both out of this folder.
set -e
cd "$(dirname "$0")"
BT=${BT:-$ANDROID_HOME/build-tools/35.0.1}; JAR=${JAR:-$ANDROID_HOME/platforms/android-35/android.jar}
rm -rf out; mkdir -p out/classes out/test
javac -d out/test src/app/budscontrol/Proto.java test/ProtoTest.java; java -cp out/test app.budscontrol.ProtoTest
"$BT/aapt2" compile --dir res -o out/res.zip
"$BT/aapt2" link -o out/base.apk -I "$JAR" --manifest AndroidManifest.xml --java out/gen out/res.zip
javac -Xlint:-deprecation -nowarn --release 11 -cp "$JAR" -d out/classes out/gen/app/budscontrol/R.java src/app/budscontrol/*.java
"$BT/d8" --release --min-api 29 --lib "$JAR" --output out $(find out/classes -name '*.class')
(cd out && zip -q base.apk classes.dex)
"$BT/zipalign" -f 4 out/base.apk out/aligned.apk
if [ -z "$KEY" ]; then echo "built out/aligned.apk, not signed. Set KEY and KEY_PASS to sign it."; exit 0; fi
export KEY_PASS
"$BT/apksigner" sign --ks "$KEY" --ks-pass env:KEY_PASS --out app.apk out/aligned.apk
echo built app.apk
