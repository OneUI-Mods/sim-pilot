# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | [Bahasa Indonesia](README.id.md) | **Türkçe** | [Español](README.es.md)

Çift SIM’li cihazlarda mobil veri, aramalar ve mesajlar için varsayılan SIM’leri ayrı ayrı yönetin. Sinyal gücünü ve bağlantı kalitesini karşılaştırarak veri SIM’ini otomatik olarak değiştirin.

## Cihaz açılışında otomatik başlatma

**Ayarlar** bölümündeki **Cihaz açıldıktan sonra otomatik başlat** seçeneği varsayılan olarak açıktır. Daha önce kapattıysanız kapalı kalmaya devam eder. Cihaz açıldıktan sonra SIM Pilot yalnızca etkinleştirdiğiniz izleme ve Wi-Fi geri yükleme özelliklerini sürdürür; özellik anahtarlarını, izinleri veya kilit ekranı kısıtlamalarını değiştirmez. Otomatik başlatma kapalı olsa bile uygulamayı açarak bu özellikleri yeniden başlatabilirsiniz.

## Öne çıkan özellikler

- Elle geçiş ve bağlantı kalitesi düştüğünde otomatik geçiş.
- Wi-Fi’ye bağlanıldığında veri, arama ve mesajlar için ayrı ayrı tercih edilen SIM’e geri dönme.
- Her SIM için sinyal, hücre ve bağlantı kalitesi bilgileri (Android 16 ve One UI 7/8/9 ortamlarında `SignalStrength` yedek okuma desteği dâhil).
- Aylık paketler, özel dönemler, birden fazla ek paket ve elle girilen kalan kullanım hakkı için veri paketi yönetimi.
- Arama sırasında geçişin bastırılması; ardışık kontroller, bekleme süresi (cooldown), histerezis, pinpon önleme, aday başına geri çekilme (backoff) ve elle geçiş sonrasında geçici tutma gibi koruma mekanizmaları.
- Geçici bir geçişten önce gerçek bağlantı kalitesini doğrular; böylece yalnızca sinyal çubuğunun düşmesi gereksiz geçişi tetiklemez. İşletim sisteminin ağ doğrulama sonucu geç güncellenirse SIM Pilot takılmayan sınırlı yoklamalarla bağlantıyı doğrudan test eder.
- Hız ölçümlerinde yeterli veri toplandığında, ilk bağlantı gecikmesi hariç tutularak kararlı aktarım aşamasındaki hız önceliklendirilir.
- **Güç Tasarrufu Modu (5G Otomatik benzeri akıllı 4G denetimi)**: Shizuku / Sui üzerinden yalnızca Android’in `ALLOWED_NETWORK_TYPES_REASON_POWER` ayarını kullanarak kullanıcının tercih ettiği ağ türünü (`REASON_USER`) bozmadan Wi-Fi bağlıyken, ekran kapalıyken (15 sn gecikme), hızlı yolculukta (hücre değişim sıklığı algılama ve 3 dk koruma) ve düşük pilde (≤%20; ≥%25 veya şarjda kalkar) 5G NR’ı otomatik olarak sınırlar ve geri yükler; hedef SIM seçimi, arama sırasında koruma ve garantili otomatik geri yükleme sunar.
- Pil ve veri optimizasyonu: ekran kapalıyken izlemenin duraklatılması, otomatik geçiş kapalıyken (yalnızca Wi-Fi geri yükleme modunda) gereksiz uyanmaların önlenmesi, Güç Tasarrufu Modu ve hızlı yolculuk sırasında düzenli hız testleri, yedek SIM kontrolleri ve radyo taramalarının seyrekleştirilmesi, kararlı Wi-Fi bağlantısında 5 dakikalık aralığa geçilip hücresel tetikleyicilerin bastırılması ve cihaz yeniden başlatıldıktan veya uygulama güncellendikten sonra otomatik devam.
- Cihazda yerel olarak saklanan tanılama günlüklerini görüntüleme ve dışa aktarma.
- **Ana sayfa**, **Radyo** ve **Ayarlar** ekranları Jetpack Compose ve Material 3 ile geliştirilmiştir. **Ayarlar** içindeki **Material You** (varsayılan olarak açık), Dynamic Color ile tema renklerini duvar kağıdınıza uyarlar; kapatıldığında standart mavi temaya dönülür.
- **Ayarlar** → **Lisanslar** üzerinden SIM Pilot’ı ve tüm açık kaynak kütüphaneleri tek bir tam ekran listede görüntüleyebilirsiniz. Ad, lisans veya kimliğe göre arama yapabilir; bir öğeyi açarak tam lisans metnini okuyabilir veya panoya kopyalayabilirsiniz.
- **Tam 10 dil desteği**: Japonca, İngilizce, Korece, Basitleştirilmiş Çince, Geleneksel Çince, Rusça, Portekizce (Brezilya), Endonezce, Türkçe ve İspanyolca dillerini ve Android 13+ uygulama bazlı dil ayarlarını (`locales_config.xml`) destekler.

## Gereksinimler ve ilk kurulum

Android 12 (API 31) veya üzerini çalıştıran `arm64-v8a` destekli bir DSDV cihaz ile Shizuku veya Shizuku Plus gereklidir. Android 16 ve One UI 7/8/9 desteklenir; yalnızca cihazda uyumlu geçiş yöntemi algılanan özellikler etkinleştirilir.

Kararlı `v1.12.2` sürümü API 37 hedef SDK’sını kullanır. Yayın APK’sını küçük tutmak için R8 ile kod küçültme ve kullanılmayan kaynakların kaldırılması uygulanır ve yalnızca desteklenen 10 yerel ayar (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`) paketlenir.

1. APK’yı [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest) üzerinden yükleyin.
2. Shizuku’yu başlatın ve SIM Pilot’a erişim izni verin.
3. Telefon ve konum izinlerini verin; gerekirse uygulamayı pil optimizasyonundan hariç tutun.
4. **Ayarlar** bölümünde kalite eşiklerini, Wi-Fi davranışını ve veri paketlerini gözden geçirin.
5. **Veri SIM’ini otomatik değiştir** seçeneğini açın.

## Veri kullanımı ve sınırlamalar

Kalite ölçümleri ağ verisi kullanır. Wi-Fi bağlıyken otomatik yük devretme ve hücresel tetikleyiciler durdurulur; ekran kapalıyken izleme ve ağ ölçümleri durdurulur. Geçiş veya karşılaştırma sırasında bağlantı kısa süreli kesilebilir. Arama sırasında geçiş bastırılır ancak her iletişim uygulamasının kesintisiz çalışacağı garanti edilmez.

İşletim sisteminin kalan veri hesabı gecikmeli güncellenebilir. Faturalandırma ve kesin kalan kullanım hakkı için operatörünüzün bilgilerini kontrol edin ve gerekirse elle kalan hak girişini kullanın. Otomatik geri yükleme açık olsa bile geçiş işlemi Shizuku çalışana kadar bekler.

## Gizlilik ve devre dışı bırakma

Tanılama günlükleri yalnızca cihaz içinde saklanır. Telefon numaraları, ICCID ve IMEI bilgileri kaydedilmez. Günlükler operatör adlarını, sinyal değerlerini, hücre kimliklerini, veri kullanımını ve geçiş geçmişini içerdiğinden paylaşmadan önce içeriğini inceleyin. Bağlantı denetimleri için Android’in bağlantı denetim uç noktaları, hız ölçümleri için Cloudflare Speed Test kullanılır.

Otomatik geçişi durdurmak için ilgili anahtarı kapatın. Gerekirse veri, arama ve mesajlar için varsayılan SIM’leri elle geri yükleyin.

## Geliştirici bilgileri ve lisans

Derleme adımları, iç mimari ve doğrulama yöntemleri için [geliştirici kılavuzuna (Japonca)](development.md), kullanılan araç sürümleri için [derleme ortamına](build-environment.md) bakın. Sorun bildirimlerini cihaz modeli, işletim sistemi ve hedef uygulama sürümleri ile yeniden oluşturma adımlarını ekleyerek [Issues](https://github.com/OneUI-Mods/sim-pilot/issues) üzerinden iletin.

SIM Pilot’ın kendisi [LICENSE](../LICENSE) dosyasında belirtildiği üzere **All rights reserved** (tüm hakları saklıdır) kapsamındadır. Deponun herkese açık olması yeniden dağıtım izni vermez. Üçüncü taraf bileşenler için [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) dosyasına bakın.

[OneUI Mods uygulama kataloğu](https://github.com/OneUI-Mods)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
