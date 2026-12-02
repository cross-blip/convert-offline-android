set -eu
d="$RUNNER_TEMP/picker-test"
mkdir -p "$d/classes"
echo '<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="test.picker"><uses-sdk android:minSdkVersion="28" android:targetSdkVersion="35"/><application/><instrumentation android:name=".Save" android:targetPackage="test.picker"/></manifest>' > "$d/AndroidManifest.xml"
javac --release 8 -classpath "$ANDROID_JAR" -d "$d/classes" tests/ffmpeg-worker/picker/Save.java
"$BT/d8" --min-api 28 --lib "$ANDROID_JAR" --output "$d" "$d/classes/test/picker/Save.class"
"$BT/aapt2" link -I "$ANDROID_JAR" --manifest "$d/AndroidManifest.xml" -o "$d/test.apk"
(cd "$d" && zip -q test.apk classes.dex)
"$BT/zipalign" -f 4 "$d/test.apk" "$d/aligned.apk"
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-pass "file:$STOREPASS_FILE" "$d/aligned.apk"
adb install --no-incremental "$d/aligned.apk"
