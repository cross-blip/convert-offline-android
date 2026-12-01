# Katkı sahipleri ve dağıtım

## Android uyarlaması

1 Aralık 2026 tarihli 1.2.1 sürümünde Android köprüsünün toplu kayıt, iptal, dosya izinleri, kurtarma ve motor doğrulama kodu güncellendi. Uyarlamanın kodu GNU GPL sürüm 2 veya sonraki bir sürüm kapsamındadır. [Lisans](LICENSE)

JavaScript bağlantısında kullanılan **fflate 0.8.2** (Arjun Barrett) ve **nanotar 0.3.0** (Pooya Parsa) MIT lisanslıdır. Kaynak ve derlenmiş bağlantı kodu dağıtılırken ilgili telif ve izin bildirimleri korunur. [fflate bildirimi](android/source/licenses/fflate.txt) · [nanotar bildirimi](android/source/licenses/nanotar.txt)

## Orijinal dönüştürücü

**Convert to it!**, p2r3 (PortalRunner) ve katkıcılarının projesidir. 1.2 APK'sı `ea2d70e4111939bf691e8e4950d56e420de66b37` sürümünün web dağıtımını kullanır. Android kodu sayfa yüklenirken kendi arayüz bağlantısını ekler. Projenin paket bildirimi `GPL-2.0-or-later` lisansını belirtir. [Sürümün kaynakları](https://github.com/p2r3/convert/tree/ea2d70e4111939bf691e8e4950d56e420de66b37) · [Lisans bildirimi](https://github.com/p2r3/convert/blob/ea2d70e4111939bf691e8e4950d56e420de66b37/package.json)

## 1.2, 1.2.1 ve 1.2.2 APK’larını yeniden dağıtmak

Kaynak deposundaki Android dosyalarına ek olarak, derlenen APK çok sayıda üçüncü taraf bileşeni taşır. İndirilebilir bir APK yayımlayan kişi, o sürümdeki bileşenlerin kendi bildirimlerini ve kaynak sunma koşullarını da karşılamalıdır. GPL kapsamında dağıtılan değiştirilmiş dosyalarda değişiklik ve tarihi belirtilir. APK ile eşleşen kaynaklara, yamalara ve derleme betiklerine aynı sürüm sayfasından erişim sağlamak pratik bir yoldur. [GNU GPL v2, maddeler 1–3](https://www.gnu.org/licenses/old-licenses/gpl-2.0.html)

1.2, 1.2.1 ve 1.2.2 aynı web motorunu taşır. 1.2.2, Android uygulamasında motor güncelleme sonuçlarını ve ağ tercihini değiştirir. 1.2 etiketindeki eski MuPDF 1.28.1 bildiriminin düzeltilmiş karşılığı aşağıdadır.

| Bileşen | 1.2 sürümündeki kullanım | Kaynak |
| --- | --- | --- |
| MuPDF 1.28.6 | APK’daki PDF motorunun WebAssembly dosyası, yayımlanan MuPDF.js 1.28.6 paketindeki dosyayla bayt bayt eşleşir. Açık kaynak sürümünün lisansı `AGPL-3.0-or-later`’dır. | [Artifex kaynak arşivi](https://github.com/ArtifexSoftware/mupdf-downloads/releases/download/1.28.6/mupdf-1.28.6-source.tar.gz) · [MuPDF.js paket bildirimi](https://registry.npmjs.org/mupdf/1.28.6) |
| FFmpeg | APK'daki WebAssembly modülünün derleme ayarları `--enable-gpl` ve `--enable-version3` içerir. Bu yapılandırma GPLv3 koşullarını kullanır. | [Sürüme ait derleme tarifi ve yamalar](https://github.com/p2r3/convert/tree/ea2d70e4111939bf691e8e4950d56e420de66b37/recipe/ffmpeg) · [FFmpeg lisans açıklaması](https://ffmpeg.org/doxygen/trunk/md_LICENSE.html) |

Bu depodaki kod Android katmanını kapsar. Önceden derlenmiş dönüştürücülerin tümüne ait kaynak ve lisans bildirimleri ayrıca hazırlanmalıdır. Ana projenin sabit sürümü, paket kilidi ve derleme tarifleri bu eşleştirme için başlangıç noktasıdır. [Paket kilidi](https://github.com/p2r3/convert/blob/ea2d70e4111939bf691e8e4950d56e420de66b37/bun.lock) · [Derleme tarifleri](https://github.com/p2r3/convert/tree/ea2d70e4111939bf691e8e4950d56e420de66b37/recipe)
