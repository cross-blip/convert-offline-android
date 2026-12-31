# Convert Offline Native

Android 9 ve üzeri için çevrimdışı dosya dönüştürücü. Dosya seçimi, dönüşüm adımları, ayarlar, kaydetme ve paylaşma ekranları Android bileşenleriyle çalışır. Motorlar APK içindedir. Android internet izni gerekmez. Paket kimliği `org.offlineconvert.android.nativeapp` olduğu için Convert Offline 1.2.3 ile birlikte kurulabilir.

[English](README.md)

ARMv7 (32 bit), ARM64 ve x86_64 aynı APK içindedir. Üst menüdeki **Uygulama dili** ile **Sistem dili**, **English** veya **Türkçe** seçilebilir.

## Kullanım

1. **Dosya seç** ile bir veya daha fazla dosya ekle.
2. **Çıktı biçimini seç** ile hedefi bul. Birden çok dosyada **Tümüne aynı biçimi seç** seçeneğini kullanabilirsin.
3. **Dönüştür** ile kaydetme konumunu seç. Birden çok çıktı için klasör veya ZIP seçebilirsin.

Her dosyanın **Diğer seçenekler** düğmesinden giriş biçimini, çıktı ayarlarını ve dönüşüm adımlarını düzenleyebilirsin. **Toplu işlem ve arşiv** bölümünde seçili dosyaları birlikte dönüştürebilir veya orijinalleri tek arşivde toplayabilirsin. Panodan ekleme ve motor seçimi uygulamanın üst menüsündedir.

PowerPoint grafiklerinde yığılmış seriler ve değer etiketleri yerel SVG çizicisiyle işlenir. HTML dönüşümünde temel iç içe Grid ve Flex düzenleri desteklenir. Birden çok sayfaya yayılan içerik, tek SVG içinde vektör olarak saklanır.

## Motorlar

Güncel kapsamı [sabitlenmiş Convert to it! revizyonu](engine.lock.json) ve [katalog eşlik denetimi](../../tests/site_parity.py) belirler. Bağımsız çalışabilen TypeScript/JavaScript işleyicilerinin dağıtılan kodu Static Hermes ile C'ye çevrilir ve Android NDK ile makine koduna derlenir. Görsel, ses, video, derleme ve belge araçları cihazda çalışır. İlk çalıştırmada derleyici başlıkları gibi gereken veri dosyaları APK'dan açılır. Çalıştırılabilir kod indirilmez.

ZIP dönüşümü ve çıkarma işlemi sıfır baytlık dosyaları korur. ZIP çıkarma yinelenen yolları reddeder, toplam çıktıyı 512 MiB ve 10.000 girdiyle sınırlar. BRUH ve JPEG XR çözme 8 bit RGB çıktı üretir. BRUH alfa saklamaz ve JPEG XR, PNG oluşturulmadan önce çözücünün 24 bit BMP çıktısını kullanır.

| Alan | Örnekler |
| --- | --- |
| Belge ve kitap | Pandoc, Typst, MuPDF, PDFKit, EPUB bölümleri ve görselleri, Office belgeleri, sunumlar, notalar |
| Görsel ve yazı tipi | ImageMagick, JPEG XL, HEIC/AVIF, WebP, TIFF, OpenEXR, JPEG 2000, QOI, imleçler, OpenType ve WOFF2 |
| Ses ve video | FFmpeg, MIDI ve SoundFont sentezi, tracker müziği, FLO, RTTTL, MusicXML, spektrogram ve eSpeak NG sesleri |
| Kod | On C ve C++ hedefi, GopherJS, WAT/WASM, WASI program çıktısı, Sass ve Less |
| Arşiv, oyun ve 3B | 7-Zip, çizgi roman arşivleri, Scratch paketleme, Minecraft ve diğer oyun biçimleri, 3B model dönüştürme ve çizim |
| Veri | CSV, SQLite, JSON, YAML, TOML, BSON, satranç, NBT, HAR ve Unicode kodlamaları |

### Uyumluluğu değerlendirme

Bir kimliğin katalogda yer alması bütün çift ve seçeneklerin aynı sonucu vereceğini kanıtlamaz. RTP kayıtları çevrimdışı okunur ve yazılır. SAP çıktısı duyuru, SDP açıklaması ve ilgili RTP kaydını birlikte verir. SDP/SAP kaynağını sese veya videoya dönüştürmek için onun RTP kaydını da seç. Canlı bir ağ oturumundan paket alımı internet izni gerektirir. HTML/CSS çiziminde MuPDF, üç boyutlu sahnelerde yerel yazılım çizimi kullanılır. Gölgelendirme, yazı düzeni, bazı PowerPoint efektleri ve dosya sürümlerine özgü ayrıntılar farklı görünebilir. Arşivlerden çıkarılan sonuçlar dosya olarak kaydedilir. Gerçek dönüştürme denemeleri ile katalog karşılaştırmasını ayrı çalıştırabilirsin.

```bash
python3 tests/site_parity.py build/inputs/convert/cache.json > site-kapsami.csv
python3 tests/native_catalog.py --lib build/native/engine/lib/x86_64 --runtime build/native/runtime
python3 tests/site_native.py --lib build/native/engine/lib/x86_64 --runtime build/native/runtime --assets build/native/engine/site-assets
python3 tests/site_tools.py --help
```

ARM64 ikililerini 64 bit x86 Linux'ta sınamak için betiklerin `--qemu` seçeneğine `qemu-aarch64` yolunu ve `--runtime` seçeneğine ARM64 Android bağlayıcı/kütüphane dizinini ver. Test için gereken Python paketleri arasında Pillow ile fontTools bulunur.

## Derleme

Linux, Bash, Java 17 veya 21, Android SDK Platform 35, Build Tools 35, NDK r28c, CMake, Ninja, Make, pkg-config, curl, dpkg-deb, patchelf, Node.js/npm, Python 3.10+ (fontTools ve Brotli), Go 1.20.14 ve Android hedefleri kurulu Rust araç zinciri gerekir. `GO120` Go 1.20.14 çalıştırılabilir dosyasını göstermelidir. İmzalamak için `KEYSTORE` ve `STOREPASS_FILE` ayarlanmalıdır.

```bash
export BT="$ANDROID_HOME/build-tools/35.0.0"
export ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export GO120=/opt/go1.20.14/bin/go
bash android/native/build-engine.sh "$ANDROID_HOME/ndk/28.2.13676358" build/native/engine armeabi-v7a arm64-v8a x86_64
INCLUDE_ENGINE_SOURCES=0 bash android/native/build-apk.sh build/native/apk build/native/Convert-Offline-Native.apk build/native/engine
```

Kütüphane kaynakları, sabit sürümler ve SHA-256 doğrulamaları `android/native` altındaki betiklerde ve kilit dosyalarındadır. Tam motor arşivlerini pakete eklemek için `INCLUDE_ENGINE_SOURCES=1` kullan. Telefon için dağıtılan APK, uygulama kaynaklarını ve üçüncü taraf bildirimlerini de içerir.

Kurulu uygulamanın Android dosya dönüşüm zincirlerini çalıştıran test, uygulamayla aynı anahtarı kullanır.

```bash
bash tests/native-probe/build.sh build/native/probe
adb install -r build/native/probe/probe.apk
adb shell am instrument -w -r org.offlineconvert.android.nativeprobe/org.offlineconvert.android.ParityProbe
```

## Yayın doğrulaması

Otomatik yayın akışı imzalı dört APK'nın paket adını, sertifikasını, sürüm kodunu ve ABI'sini denetler. Android 15 x86_64 emülatörü önceki imzalı sürümü yerinde yükseltir, ayarları kontrol eder ve uçak modunda sistem dosya seçicisiyle çıktıları kaydeder. Yayında test edilen aynı APK baytları kullanılır. [Yayın akışı](../../.github/workflows/native-release.yml) ve [arayüz testleri](../../scripts/release/verify-signed-upgrade.py).

CI, arm64-v8a ve armeabi-v7a derlemelerini ve paket bilgilerini denetler. Fiziksel test için bir ARM64 telefon ve 32 bit ARM Android çalıştırabilen bir cihaz kullan. Her cihazda önceki imzalı APK'yı kurup bir ayarı değiştir, ardından uygun yeni APK ile `adb install -r yeni.apk` çalıştır. Uçak modunda ayarı doğrula, sentetik WAV veya PPTX dosyasını dönüştürüp sistem seçicisiyle kaydet. Çıktıyı denetle ve cihazı, Android sürümünü ve APK SHA-256 değerini kaydet. x86_64 emülatörü sonucu fiziksel cihaz testi kapsamına girmez.
