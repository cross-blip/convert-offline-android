#!/usr/bin/env bash
set -euo pipefail
root="$RUNNER_TEMP/fdroid-abi"
mkdir -p "$root/repo"
export ADB="$ANDROID_HOME/platform-tools/adb"
bt="$ANDROID_HOME/build-tools/35.0.0"
sdk="$ANDROID_HOME/cmdline-tools/latest/bin"
image='system-images;android-32;google_apis;x86_64'
# Provision Android SDK licenses before installing the emulator image.
(yes || true) | "$sdk/sdkmanager" --licenses >/dev/null
"$sdk/sdkmanager" emulator platform-tools "$image" 'build-tools;35.0.0'
export ANDROID_USER_HOME="$root/android-home" ANDROID_EMULATOR_HOME="$root/android-home" ANDROID_AVD_HOME="$root/android-home/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/avdmanager" create avd -n abi-smoke -k "$image"
# This migration must hold the old 1-GiB app, the new download and the
# package installer's staging copy at once. Do not use the AVD default.
config="$ANDROID_AVD_HOME/abi-smoke.avd/config.ini"
sed -i '/^disk.dataPartition.size[[:space:]]*=/d' "$config"
printf '\ndisk.dataPartition.size=12288M\n' >> "$config"
sudo chmod a+rw /dev/kvm
"$ADB" start-server
"$ANDROID_HOME/emulator/emulator" -avd abi-smoke -wipe-data -partition-size 12288 -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader -accel on > "$root/emulator.log" 2>&1 &
trap 'kill $(jobs -pr) 2>/dev/null || true' EXIT

curl -fsSL --retry 2 -o "$root/droidify.apk" https://github.com/Droid-ify/client/releases/download/v0.7.8/app-release.apk
echo "3e7934ff9b811c2f77794793381241095a02bac2d163bf922cb5a5a0ed25ca82  $root/droidify.apk" | sha256sum -c -
python3 -m venv "$root/tools"
"$root/tools/bin/pip" -q install fdroidserver==2.4.6
export PATH="$bt:$root/tools/bin:$PATH"
for alias in fixture repo; do
  keytool -genkeypair -keystore "$root/$alias.p12" -storepass testing-only -keypass testing-only -alias "$alias" -dname "CN=Local test $alias" -keyalg RSA -keysize 2048 -validity 3650
done
fingerprint=$(keytool -exportcert -keystore "$root/repo.p12" -storepass testing-only -alias repo | sha256sum | cut -d' ' -f1)
# Generate a CA trusted only inside the throwaway emulator and an IP TLS certificate.
openssl req -x509 -nodes -newkey rsa:2048 -days 2 -subj /CN=DisposableAbiSmoke -keyout "$root/ca.key" -out "$root/ca.pem"
openssl req -new -nodes -newkey rsa:2048 -subj /CN=10.0.2.2 -keyout "$root/tls.key" -out "$root/tls.csr"
printf '%s\n' 'subjectAltName=IP:10.0.2.2' 'extendedKeyUsage=serverAuth' > "$root/cert.ext"
openssl x509 -req -in "$root/tls.csr" -days 2 -CA "$root/ca.pem" -CAkey "$root/ca.key" -CAcreateserial -extfile "$root/cert.ext" -out "$root/tls.pem"
timeout 420 bash -c 'until [ "$("$ADB" shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done'
"$ADB" root
"$ADB" wait-for-device
"$ADB" shell df -k /data | tee "$root/data-space.log"
awk 'END { if ($4 < 6291456) exit 1 }' "$root/data-space.log"
cert="$(openssl x509 -subject_hash_old -noout -in "$root/ca.pem").0"
cp "$root/ca.pem" "$root/$cert"
"$ADB" push "$root/$cert" /data/local/tmp/"$cert"
"$ADB" shell "mkdir -p /data/local/tmp/abi-trust; cp /system/etc/security/cacerts/* /data/local/tmp/abi-trust/; cp /data/local/tmp/$cert /data/local/tmp/abi-trust/; chmod 755 /data/local/tmp/abi-trust; chmod 644 /data/local/tmp/abi-trust/*; chcon -R u:object_r:system_file:s0 /data/local/tmp/abi-trust; mount --bind /data/local/tmp/abi-trust /system/etc/security/cacerts"
"$ADB" shell input keyevent 82
"$ADB" install "$root/droidify.apk"

pk=org.offlineconvert.android.nativeapp
for code in 12 1300 1301 1302 1303; do
  python3 tests/fdroid-abi/prepare.py Convert-Offline-Native-0.12.apk "$root/raw.apk" "$code"
  zipalign -P 16 -f 4 "$root/raw.apk" "$root/aligned.apk"
  target="$root/repo/${pk}_${code}.apk"
  if [[ "$code" == 12 ]]; then target="$root/old-universal.apk"; fi
  apksigner sign --ks "$root/fixture.p12" --ks-pass pass:testing-only --out "$target" "$root/aligned.apk"
  apksigner verify "$target"
  aapt dump badging "$target" > "$root/$code.txt"
  grep -F "package: name='$pk' versionCode='$code' versionName='0.12'" "$root/$code.txt"
  rm "$root/raw.apk" "$root/aligned.apk"
done

cat > "$root/config.yml" <<EOF
repo_name: Native ABI test only
repo_description: Disposable catalog for automated tests
repo_url: https://10.0.2.2:8443/repo
repo_icon: icon.png
repo_keyalias: repo
keystore: $root/repo.p12
keystorepass: testing-only
keypass: testing-only
archive_older: 0
EOF
chmod 600 "$root/config.yml"
mkdir -p "$root/metadata"
echo 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jY1sAAAAASUVORK5CYII=' | base64 -d > "$root/icon.png"
printf 'AutoName: Native ABI test\nCurrentVersion: "0.12"\nCurrentVersionCode: 1303\n' > "$root/metadata/$pk.yml"
(cd "$root" && fdroid update --pretty)
python3 tests/fdroid-abi/verify-index.py "$root/repo/index-v2.json"
python3 tests/fdroid-abi/https.py "$root" > "$root/https.log" 2>&1 &
python3 tests/fdroid-abi/smoke.py "$root" "$fingerprint"
