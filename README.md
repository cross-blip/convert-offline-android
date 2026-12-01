# Convert Offline Android

Convert Offline, **Convert to it!** projesini Android'de internet bağlantısı olmadan kullanmak için geliştirilmiş bağımsız bir uyarlamadır. Dosya biçimlerini dönüştüren web motorunu **p2r3 (PortalRunner) ve ana projenin katkıcıları** geliştirdi. Bu depo Android uygulamasını ve web arayüzünü Android'e bağlayan kodu içerir. [Convert to it! kaynak kodu](https://github.com/p2r3/convert)

## Android'de kullanım

Uygulama içinden dosya seçebilir veya Galeri ve Dosyalar'ın **Paylaş** menüsünden bir ya da birden fazla dosya gönderebilirsin. Hedef biçimi seçip dönüşümü başlat. Birden fazla sonuç için tek bir klasör seçebilir veya sonuçları ZIP ya da TAR olarak kaydedebilirsin.

- **Çevrimdışı çalışma** — 1.2 APK'sı dönüştürme motorunu içerir. Dosyalar cihazda işlenir.
- **Kurtarma** — Uygulama kapanırsa son dönüşüm aynı kaynaklar ve ayarlarla baştan çalıştırılabilir. Dosya erişimi sona ermişse kaynakları yeniden seçmen istenir.
- **Motor güncellemeleri** — Uygulama açıldığında Wi-Fi üzerinden en fazla 12 saatte bir yeni motoru denetler. Güncelleme ayarı **Çevrimdışı ayarlar** ekranındadır. Android uygulamasının yeni sürümleri APK ile kurulur.
- **Yedek görsel dönüştürücü** — Sistem WebView'ı açılamazsa Android'in kendi görsel araçlarıyla PNG, JPEG veya WebP çıktısı alınabilir.

## Sürüm ve derleme

**1.2** · Android 9 ve üzeri · Paket kimliği `org.offlineconvert.android`

`android/java/` Android etkinliklerini, dosya erişimini ve güncelleme kodunu içerir. Web arayüzü bağlantısının düzenlenebilir kaynakları `android/source/ui/` dizinindedir. Derleme betiği 1.2'de kullanılan web motorunu sabitlenmiş sürümden alır. [Derleme adımları](BUILD.md)

Android 16 emülatöründe 1.1'den yükseltme ve uçak modunda Android paylaşım menüsünden gelen bir PNG'nin yedek dönüştürücüyle WebP olarak kaydedilmesi sınandı. Tam web motorunda toplu WebP ve WAV → FLAC dönüşümleri masaüstü Chromium'da denendi.

## Lisans

Android uyarlamasının kaynak kodu **GNU GPL sürüm 2 veya sonraki bir sürüm** kapsamında yayımlanır (`GPL-2.0-or-later`). Diğer geliştiricilerin bileşenleri kendi lisanslarını korur. [Lisans metni](LICENSE) · [Katkı sahipleri ve APK dağıtımı](NOTICE.md)
