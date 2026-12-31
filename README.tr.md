# Android için Convert Offline

[English](README.md) · [Güncel Native sürümünü indir](https://github.com/cross-blip/convert-offline-android/releases/latest) · [Özel F-Droid deposunu ekle](https://fdroid.link/#https://github.com/cross-blip/convert-offline-fdroid/releases/download/repo?fingerprint=48FF9F1CEBD7A0351572448B18EE59967B3ED9F37E3783BAB593A29289A137FD)

Android 9 ve üzerindeki cihazlarda dosyalarını çevrimdışı dönüştür. Yerel uygulama tüm motorları APK içinde taşır. Tarayıcı, WebView veya internet izni gerektirmez. Evrensel APK, ARMv7, ARM64 ve x86_64 cihazlara kurulabilir. Her mimari için ayrıca daha küçük bir APK sunulur. Native bir ön sürümdür.

GitHub’da **ARM64** (`arm64-v8a`), **ARMv7** (`armeabi-v7a`), **x86_64** ve **Universal** (adında mimari eki olmayan APK) seçenekleri var. Çevrimdışı özellikleri aynıdır. Özel F-Droid deposu aynı dört imzalı APK’yı sunar. F-Droid istemcisi cihazına uygun APK’yı seçebilir.

Dosyalarını seç, hedef biçimi belirle ve **Dönüştür** düğmesine dokun. Kayıt konumunu Android dosya seçicisinden belirleyebilirsin. Dosya yöneticisinin **Paylaş** menüsünden de dosya gönderebilirsin. **Diğer seçenekler → Uygulama dili** menüsünde **Türkçe**, **English** veya **Sistem dili** seçenekleri bulunur.

| Sürüm | Kurulum ve güncelleme |
| --- | --- |
| **Convert Offline Native** | Ana geliştirme sürümü. F-Droid’de **Convert Offline Native** adıyla bulunur. Native 0.12 ve üzeri yerinde güncellenebilir. |
| **Convert Offline 1.2.3** | Önceki WebView sürümü ayrı paket kimliğine sahiptir. İkisi aynı telefonda kurulu olabilir. [Klasik sürüm ve belgeleri](https://github.com/cross-blip/convert-offline-android/tree/v1.2.3) |

Uygulama, **p2r3 (PortalRunner)** ve katkıcılarının geliştirdiği **Convert to it!** projesinin dosya dönüştürücülerini Android’e uyarlar. HTML, sunum ve üç boyutlu sahnelerin bazı görsel ayrıntıları siteden farklı olabilir. [Motorlar, derleme ve testler](android/native/README.tr.md) · [Orijinal proje](https://github.com/p2r3/convert) · [Lisans](LICENSE) · [Bileşen bildirimleri](NOTICE.md)

Ana dala gelen yerel uygulama değişiklikleri ve Convert to it! motorunun yeni dağıtımları otomatik sürüm akışını başlatır. Motor Türkiye saatiyle her gün 04.23’te kontrol edilir. Özel F-Droid deposu iki saatte bir GitHub sürümlerini kontrol eder ve aynı imzalı APK’yı alır. [Yayın akışı](.github/workflows/native-release.yml)

Native 0.12 ve sonraki sürümler yeni imza sertifikasını kullanır. Native 0.11 veya daha eski bir sürüm kuruluysa güncel sürümü yüklemeden önce eski sürümü kaldır. Android, kaldırma sırasında uygulama ayarlarını siler.
