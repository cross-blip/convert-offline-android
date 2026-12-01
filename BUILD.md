# Android 1.2.2 derlemesi

Linux'ta Bash, Python 3, curl, GNU tar, sha256sum, flock, JDK 17 veya 21 ve Android SDK gerekir. SDK Manager'dan **Android SDK Platform 35** ve **Android SDK Build-Tools 35.0.0** paketlerini kur. Komutları bu deponun kök dizininde çalıştır.

## Web motorunu hazırla

İlk çalıştırma yaklaşık 240 MB veri indirir. Betik sabitlenmiş web katmanının ve kaynak arşivinin SHA-256 değerlerini doğrular. Sonraki derlemeler yerel girdileri kullanır.

```bash
bash scripts/prepare-engine.sh
```

Web dağıtımı `build/inputs/convert/`, ana projenin kaynak arşivi `build/inputs/upstream-source.tar.gz` altında oluşur. Bu sürümün web katmanı özeti `sha256:a69b70e1e7b24d34d687e30ba6ec000cccac455f68c285754181ffe8dfebb46e` değeridir.

## Yerel deneme APK'sı üret

`ANDROID_HOME` değişkenini SDK'nın kurulu olduğu dizine ayarla. Aşağıdaki komutlar proje klasörünün dışında, geçici bir dizinde yeni bir deneme imzası oluşturur. Android mevcut uygulamayı güncellerken aynı imzayı arar. Bu deneme derlemesini boş bir emülatöre kurabilirsin.

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
export BT="$ANDROID_HOME/build-tools/35.0.0"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export ENGINE="$PWD/build/inputs/convert"
export UPSTREAM_SOURCE="$PWD/build/inputs/upstream-source.tar.gz"
export ENGINE_LICENSE="$PWD/LICENSE"

sign_dir="$(mktemp -d)"
export KEYSTORE="$sign_dir/test.p12"
export STOREPASS_FILE="$sign_dir/test-password"
python3 -c 'import secrets; print(secrets.token_hex(24))' >"$STOREPASS_FILE"
keytool -genkeypair -keystore "$KEYSTORE" -storetype PKCS12 \
  -storepass:file "$STOREPASS_FILE" -keypass:file "$STOREPASS_FILE" \
  -alias test -keyalg RSA -keysize 3072 -validity 3650 \
  -dname "CN=Local Android Test"

mkdir -p build/out
bash android/build.sh "$PWD/build/android" "$PWD/build/out/Convert-Offline-1.2.2.apk"
```

Betiğin son adımı APK imzasını doğrular. Javac yerine Eclipse derleyicisi kullanılacaksa derlemeden önce `ECJ` değişkenine derleyici JAR dosyasının mutlak yolunu ver.

## Android arayüz bağlantısını değiştirmek

JavaScript kaynakları `android/source/ui/` altındadır. Bu dosyalarda değişiklik yaptıktan sonra Node.js ve npm ile bağlantı dosyasını yeniden üret. Ardından aynı Android derleme komutunu tekrar çalıştır.

```bash
(cd android/source/ui && npm ci && npm run build)
bash android/build.sh "$PWD/build/android" "$PWD/build/out/Convert-Offline-1.2.2.apk"
```

## Dönüşüm testleri

Tarayıcı testleri iptalin hemen ardından dosya paylaşmayı, toplu kaydı aynı veya farklı klasörde sürdürmeyi ve aynı adlı dosyalardan kurtarmayı sınar. Motoru hazırladıktan sonra Chrome çalıştırılabilir dosyasının yolunu ver.

```bash
npm ci --prefix tests
CHROME_BIN="$(command -v google-chrome)" npm test --prefix tests
```

Android testi, İngilizce ayarlı, uçak modunda ve Wi-Fi bağlantısı kapalı bir emülatörde çalışır. Yeni kurulumda yalnızca Wi-Fi seçeneğinin kapalı olduğunu, elle denetimin otomatik denetimden bağımsız çalıştığını ve çevrimdışı sonucun ayarlar yeniden açıldığında korunduğunu sınar. Ardından sistem dosya seçicisinden WAV açar, tam WebView arayüzünden FLAC biçimini seçer ve kaydedilen dosyayı doğrular. APK’yı kurduktan sonra `adb` komutunu içeren dizini `PATH` değişkenine ekleyerek çalıştır.

```bash
python3 tests/android_webview.py
```
