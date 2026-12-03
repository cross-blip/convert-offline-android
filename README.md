# Convert Offline Android

**[Android için APK’yı indir (1.2.3)](https://github.com/cross-blip/convert-offline-android/releases/download/v1.2.3/Convert-Offline-1.2.3.apk)** · [Tüm sürümler](https://github.com/cross-blip/convert-offline-android/releases)

**F-Droid ile kur veya güncelle.** [İmzalı geliştirici deposunu ekle](https://fdroid.link/#https://cross-blip.github.io/convert-offline-fdroid/repo?fingerprint=48FF9F1CEBD7A0351572448B18EE59967B3ED9F37E3783BAB593A29289A137FD) veya [QR kodunu okut](https://cross-blip.github.io/convert-offline-fdroid/repo/index.png). Ardından F-Droid’de **Convert Offline** uygulamasını ara.

Android 9 ve üzeri. Telefonda APK dosyasını açıp **Yükle** veya **Güncelle** seçeneğine dokun. İlk dönüşüm için internet gerekmez.

Convert Offline, **Convert to it!** projesini Android'de internet bağlantısı olmadan kullanmak için geliştirilmiş bağımsız bir uyarlamadır. Dosya biçimlerini dönüştüren web motorunu **p2r3 (PortalRunner) ve ana projenin katkıcıları** geliştirdi. Bu depo Android uygulamasını ve web arayüzünü Android'e bağlayan kodu içerir. [Convert to it! kaynak kodu](https://github.com/p2r3/convert)

## Android'de kullanım

Uygulama içinden dosya seçebilir veya Galeri ve Dosyalar'ın **Paylaş** menüsünden bir ya da birden fazla dosya gönderebilirsin. Hedef biçimi seçip dönüşümü başlat. Birden fazla sonuç için tek bir klasör seçebilir veya sonuçları ZIP ya da TAR olarak kaydedebilirsin.

- **Çevrimdışı çalışma** — APK dönüştürme motorunu içerir. Dosyalar cihazda işlenir.
- **Kurtarma** — Uygulama kapanırsa son dönüşüm aynı kaynaklar ve ayarlarla baştan çalıştırılabilir. Dosya erişimi sona ermişse kaynakları yeniden seçmen istenir.
- **Motor güncellemeleri** — Uygulama açıldığında en fazla 12 saatte bir güncellemeleri denetler. Varsayılan olarak mobil veri de kullanılabilir. **Çevrimdışı ayarlar** ekranından otomatik denetimi kapatabilir veya elle ve otomatik yapılan tüm motor denetimlerini ve indirmelerini **yalnızca Wi-Fi** ile sınırlayabilirsin.
- **Elle denetim** — **Güncellemeleri şimdi denetle** düğmesi otomatik denetim kapalıyken de çalışır. Sonuç ve zamanı ekranda kalır. Yeni motor indirilip doğrulanınca **Güncellemeyi uygulamak için yeniden başlat** düğmesi görünür. Yeniden açılışta yeni motorun çalıştığı doğrulanınca başarı mesajı gösterilir. Android uygulamasının yeni sürümleri APK ile kurulur.
- **Yedek görsel dönüştürücü** — Sistem WebView'ı açılamazsa Android'in kendi görsel araçlarıyla PNG, JPEG veya WebP çıktısı alınabilir.

## Sürüm ve derleme

**1.2.3** · Paket kimliği `org.offlineconvert.android`

`android/java/` Android etkinliklerini, dosya erişimini ve güncelleme kodunu içerir. Web arayüzü bağlantısının düzenlenebilir kaynakları `android/source/ui/` dizinindedir. Derleme betiği web motorunu sabitlenmiş sürümden alır. [Derleme ve test adımları](BUILD.md)

Sürüm sayfasındaki **Kaynaklar.zip** paketi Android kaynaklarını, derleme betiklerini ve üçüncü taraf bileşenlerinin envanterini içerir. 1.2, 1.2.1 ve 1.2.2 APK’ları aynı MuPDF **1.28.6** motorunu kullanır. 1.2 etiketindeki eski bildirimde ve küçük `GitHub-Kaynak-1.zip` arşivinde bu sürüm yanlışlıkla 1.28.1 olarak yazılmıştır. [1.2.2 sürüm dosyaları](https://github.com/cross-blip/convert-offline-android/releases/tag/v1.2.2)

## Lisans

Android uyarlamasının kaynak kodu **GNU GPL sürüm 2 veya sonraki bir sürüm** kapsamında yayımlanır (`GPL-2.0-or-later`). Diğer geliştiricilerin bileşenleri kendi lisanslarını korur. [Lisans metni](LICENSE) · [Katkı sahipleri ve APK dağıtımı](NOTICE.md)

## Convert Offline Native 0.7

[Convert Offline Native](android/native/README.md) sitenin dosya dönüştürme modüllerini Android bileşenleri, makine koduna derlenmiş site işleyicileri ve cihazda çalışan dönüştürücülerle sunar. Ayrı bir Android paketi olarak kurulabilir.
