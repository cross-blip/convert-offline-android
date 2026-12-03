#!/usr/bin/env bash
set -euo pipefail
dir="$RUNNER_TEMP/clipboard-paste-check"
mkdir -p "$dir/classes"
javac --release 8 -classpath "$ANDROID_JAR" -d "$dir/classes" tests/clipboard/*.java
"$BT/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$dir" "$dir/classes/test/clipboard/"*.class
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest tests/clipboard/AndroidManifest.xml -o "$dir/test.apk"
(cd "$dir" && zip -q test.apk classes.dex)
"$BT/zipalign" -f 4 "$dir/test.apk" "$dir/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$STOREPASS_FILE" "$dir/aligned.apk"
adb install --no-incremental "$dir/aligned.apk"
