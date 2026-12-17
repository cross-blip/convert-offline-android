# Convert Offline Android – hazırlanan F-Droid sürümü

Paket kimliği `org.offlineconvert.android`, sürüm 1.2.2 (5). Bu tarif Android katmanını derler. İnternet ve ağ durumu izinleri manifestten çıkarılır. Uygulama her açılışta APK içindeki motoru kullanır; eski kurulumdan kalan indirilmiş motoru ve bekleyen güncellemeyi atlar. Güncelleme F-Droid istemcisi aracılığıyla gerçekleşir.

## Android paketini üretme

BUILD.md içindeki Android SDK 35, Build Tools 35.0.0 ve JDK kurulumundan sonra aşağıdaki komutlar mevcut 1.2.2 motoruyla deneme için imzasız APK üretir. Bu işlem resmî katalog için uçtan uca kaynak derlemesi sağlamaz.

```bash
bash scripts/prepare-engine.sh
export ENGINE="$PWD/build/inputs/convert"
export UPSTREAM_SOURCE="$PWD/build/inputs/upstream-source.tar.gz"
bash scripts/build-fdroid.sh
"$ANDROID_HOME/build-tools/35.0.0/aapt2" dump permissions build/Convert-Offline-fdroid-unsigned.apk
```

## Kaynak ve ikili bileşen incelemesi

Referans web kaynağı [p2r3/convert ea2d70e](https://github.com/p2r3/convert/tree/ea2d70e4111939bf691e8e4950d56e420de66b37). İncelenen motor katmanının SHA-256 değeri `a69b70e1e7b24d34d687e30ba6ec000cccac455f68c285754181ffe8dfebb46e`. Dosya düzeyinde karşılaştırma için Python 3.11+ ile `python3 fdroid/engine-inventory.py "$ENGINE" | diff fdroid/engine-1.2.2.sha256 -` çalıştırılır. Bu liste seçilmiş ikili ve arşiv dosyalarını kapsar. JavaScript içine gömülü kodu, yazı tiplerini ve arşiv içindeki her lisansı kapsamaz.

| Bileşen | Girdi veya derleme yolu | Bulgular ve açık işler |
| --- | --- | --- |
| FFmpeg 9.0.2 | `recipe/requirements.config.ts`, `recipe/ffmpeg/{build.sh,requirements.config.ts}` ve yamalar | GPLv3 yapılandırması. Emscripten ile FFmpeg ve kodek kütüphanelerini kaynaktan derleyip web paketine bağlamak gerekiyor. |
| MuPDF | APK için belirlenen 1.28.6, AGPL-3.0-or-later, kaynak bağlantısı NOTICE.md içinde | Referans web kaynağındaki bun.lock 1.28.1 içeriyor. APK ile eşleşen sürümü sabitlemek ve WASM üretmek gerekiyor. |
| Pandoc 3.13 | Upstream tarifinde doğrudan pandoc-3.13-wasm.zip indiriliyor | Haskell/WASM kaynak derlemesi gerekiyor. |
| LLVM, hedef sistem arşivleri, 7-Zip, libopenmpt | `recipe/clang`, `recipe/7z`, `recipe/libopenmpt`, `recipe/toolchains` | Araç ve hedef kütüphanelerinin kaynakları ile çıktıları birlikte doğrulanmalı. |
| ImageMagick, Typst, SQLite, reflo, PDF.js OpenJPEG ve QCMS | Npm bağımlılıkları ve bun.lock | Hazır WASM içeren paketlerin kaynak revizyonları, lisansları ve derleme adımları doğrulanmalı. |
| BAT/HTML → EXE, SH → ELF | `recipe/battoexe`, `recipe/htmltoexe`, `recipe/shtoelf` | HTML tarifinde Microsoft WebView2 NuGet SDK başlıkları kullanılıyor. Bu bağımlılık için özgür alternatif veya ilgili dönüştürücüyü hariç tutan tam bir derleme tarifi gerekli. |
| GopherJS, derlenmiş JS, fontlar ve ses bankası | `external/gopherjs`, `recipe`, `bun.lock` | ZIP içeriği, gömülü ikililer, lisans bildirimleri ve yeniden dağıtım koşulları ayrıca kontrol edilmeli. |

1.2.2 motorundaki sıkıştırılmış FFmpeg WASM dosyası upstream `prebuilt/ffmpeg.json` içindeki arşivdeki `out/ffmpeg-core.wasm.gz` ile aynı çıktı (SHA-256 `dfa4fdc2e17c615dffc611f4668df63619bdf6e43db1d35e83ad4eca6d2fb80a`). MuPDF modülü npm `mupdf@1.28.6` arşivindeki `package/dist/mupdf-wasm.wasm` ile aynı çıktı (SHA-256 `931bc5fd7bda904582289e4f1428d0c89d95a90d2bba0be99a773cdbb446e027`). Bu iki karşılaştırma dağıtılan ikililerin kimliğini doğrular; kaynak derlemesini ayrıca doğrulamak gerekir.

SH → ELF şablonu için referans kaynaktaki `recipe/shtoelf/build.sh` GCC ile çalıştırıldı. Üretilen dosyanın ve motor içindeki ELF şablonunun SHA-256 değeri aynıydı: `ad91ece3d88f659dd8e265461e2a12326051c16a26729ff67ddd054655184875`.

Ana depoya aday bir sürüm için motoru kaynaklardan üretmek, Android ve web katmanlarını aynı girdilerden paketlemek, kullanılan bileşenlerin lisans bildirimlerini sürüme eklemek ve çevrimdışı WAV → FLAC emülatör testini bu APK üzerinde geçirmek gerekiyor. [F-Droid kabul koşulları](https://f-droid.org/docs/Inclusion_Policy/) · [Başvuru kılavuzu](https://f-droid.org/docs/Submitting_to_F-Droid_Quick_Start_Guide/)
