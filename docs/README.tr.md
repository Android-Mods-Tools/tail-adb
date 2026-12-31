# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · Türkçe · [Español](README.es.md)

Tail ADB, root yetkili Android cihazda **yalnızca Tailscale üzerinden erişilebilen bağımsız bir ADB dinleyicisi** oluşturur. Android'in yerleşik **Kablosuz hata ayıklama** özelliği kapalıyken hem Wi-Fi hem de mobil veri üzerinden çalışır.

Tail ADB seçilen Android kullanıcısının Tailscale VPN bağlantısını doğrular ve dinleyiciyi o arayüze ve cihazın Tailscale IPv4 adresine bağlayarak yerel ağa (LAN) kapatır.

## Gereksinimler

- **Android 11 (API 30) — Android 18+ (API 38+), yalnızca ARM64 (`arm64-v8a`)**. Başlangıçta cihazın ADB arka plan programı ve kimlik doğrulama kütüphanesinin uyumluluğu kontrol edilir.
- Yeniden yetki yükseltmeyi önleyen `su --ksu-no-new-privs` destekli KernelSU. Cihaz testlerinde `32664` ve `32680` sürüm kodları kullanılmıştır.
- Hem Android cihazda hem bilgisayarda kurulu Tailscale ve aynı tailnet içinde PC'den cihaza erişim.
- Bilgisayarda Android Platform Tools (`adb`).

Xposed, LSPosed veya Vector kapsam ayarı gerekmez. Tail ADB bootloader kilidi açmaz, cihazı rootlamaz veya Tailscale oturumu açmaz.

## Kurulum ve güncelleme

- [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases) üzerinden özel yayın anahtarıyla imzalanmış APK'yı indirip kurun.
- Android 15 ve sonrasında [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) üzerinden de kurulum ve güncelleme yapabilirsiniz.

Bilgisayarınızdan halihazırda ADB bağlantısı varsa şu komutla da kurup güncelleyebilirsiniz:

```sh
adb install -r TailAdb-<version>-release.apk
```

İlk açılışta Tail ADB otomatik olarak root izni ister. Reddederseniz hata bildirimine dokunup **Ayrıntılar** bölümündeki adımları izleyerek root yöneticisinde izin verin ve uygulamaya dönüp **ADB'yi başlat** düğmesine basın.

## İlk bağlantı

1. Android cihazı ve bilgisayarı Tailscale'e bağlayın.
2. Tail ADB varsayılan olarak geçerli Android kullanıcısını kullanır. Tailscale iş profili gibi farklı bir kullanıcıda çalışıyorsa **Ayarlar → Tailscale VPN kullanıcısı** altından seçin.
3. **Bağlantı** sekmesinde **ADB'yi başlat** seçeneğine dokunun. Varsayılan port `5555` olup dinleyici durduruluyken `1024`–`65535` aralığında değiştirilebilir.
4. **Komutu kopyala** ile komutu kopyalayıp bilgisayarda çalıştırın (örnek değerler yerine uygulamadaki adres ve portu kullanın):

```sh
adb connect 100.64.0.10:5555
```

Onaylanmamış ana bilgisayarlardan gelen bağlantılar anında kapatılır. Başka bağlı ana bilgisayar yoksa uygulama PC'nin Tailscale IP adresini ve **shell onayı bekleniyor** durumunu gösterir. IP adresini doğrulayıp **ADB shell erişimine izin ver** anahtarını açın, dinleyici yeniden başladıktan sonra komutu tekrar çalıştırın. Başka bir PC eklemek için önce aktif ana bilgisayarların bağlantısını kesin.

Uygulama arayüzünü kapattığınızda kalıcı bildirim göstermeden dinlemeye devam eder. Kapatmak için **Durdur** seçeneğine dokunun.

### ADB boştayken pil tasarrufu yapın (önerilir)

Bilgisayarınız ağ üzerinden ADB'ye bağlı kalırsa komut çalıştırmadığınız zamanlarda bile bağlantıyı sürdürmek için veri göndermeye devam edebilir. Özellikle Windows'ta görülen bu durum, Android cihazınızın uyku moduna geçmesini engelleyerek pilin daha hızlı tükenmesine neden olabilir.

macOS, Debian, Ubuntu veya Windows kullanan bilgisayarınıza [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) kurun. Bu araç yalnızca ADB boştayken bağlantıyı otomatik olarak keser ve bir sonraki `adb` komutunu çalıştırdığınızda yeniden bağlanır. Böylece alıştığınız komutları değiştirmeden pil tasarrufu yapabilirsiniz.

Telefonunuzda Tail ADB'yi açıp **Bağlantı → Bağlantıyı kopyala** seçeneğine dokunun. Ardından kopyaladığınız GitHub bağlantısını bilgisayarınıza gönderebilirsiniz.

## Ana bilgisayar izinleri ve kimlik doğrulama

Tail ADB'nin kendisine root verilmesi onaylanmamış ana bilgisayarlara shell açmaz. Root yükseltme izni olan PC'ler dahil tüm ADB oturumları Android'in `shell` kullanıcısı (UID 2000) ile başlar:

```text
uid=2000(shell) ... context=u:r:shell:s0
```

ADB shell içindeki ağ işlemleri, normal uygulama trafiğinden yalıtılmış ayrı bir ağ ad alanında yürütülür.

**Ayarlar → Yetkili ana bilgisayarlar** bölümünden her kaynak Tailscale IP adresi için izinleri inceleyip değiştirebilirsiniz (en fazla 32 ana bilgisayar). Çalışırken izin değiştirmek dinleyiciyi yeniden başlatır ve tüm bağlantıları keser. **Yeni bir shell oturumu yalnızca o anda bağlı tüm ana bilgisayarların root izni varsa `su` kullanabilir.** Yalnızca shell iznine sahip bir ana bilgisayar ayrıldıktan sonra yeni izinlerin geçerli olması için yeni bir shell açın.

| İşlem | Sonuç |
| --- | --- |
| **Root yükseltmeye izin ver** seçeneğini açıp onaylayın | Hem shell erişimini hem de root isteme iznini verir. |
| **Root yükseltmeye izin ver** seçeneğini kapatın | Shell erişimi açık kalır. |
| **ADB shell erişimine izin ver** seçeneğini kapatın | Root erişimi de iptal edilir. |

Varsayılan olarak izin kaynak Tailscale IP'sine göre kontrol edilir. Android'de kayıtlı bir ADB anahtarını da zorunlu kılmak için dinleyiciyi durdurup **Ayarlar → Android tarafından onaylı ADB anahtarı da iste** seçeneğini açın.

Kod veya QR kodla eşleştirmek için **Tanılama → Geliştirici seçeneklerini aç** yolundan **Kablosuz hata ayıklama** bölümüne girin. Standart bağlantı ve izinler Android tarafından ayrı yönetilir.

## Android kablosuz hata ayıklama

Pil tasarrufu için Tail ADB varsayılan olarak dinleyici başlatıldığında veya devam ettirildiğinde Android kablosuz hata ayıklamayı bir kez kapatır. **Bu işlem Android'in yerleşik Wi-Fi ADB oturumlarını keser.** İkisini birlikte kullanmak için başlatmadan önce **Ayarlar** altında otomatik kapatmayı devre dışı bırakın. Çalışırken bu ayarı değiştirmek dinleyiciyi yeniden başlatır; eski sürümden güncelleme sonrası mevcut dinleyiciyi bir kez durdurup başlatın.

**Bağlantı → Kablosuz hata ayıklama** kısmından durumu kontrol edip manuel olarak açıp kapatabilirsiniz. Manuel açılan ayar aynı dinleme oturumu boyunca açık kalır; otomatik kapatma etkinse Tailscale kopması sonrası kurtarma veya Tail ADB yeniden başlatmasında tekrar kapanır. Tail ADB'yi durdurmak bunu otomatik olarak geri açmaz.

Tail ADB'ye bağlı ve **root yükseltme izni olan** bir PC'den Python 3.10+ ve `tailadb_watch.py` ile aşağıdaki komutları çalıştırabilirsiniz:

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

Özel kurtarma sunucusu kullanıyorsanız `--server-port <port>` ekleyin. İstekler doğrulanmış ADB bağlantısı üzerinden çalışır ve mevcut `adb_wifi_enabled` değeri ile (varsa) Android TLS portunu gösterir.

## Uyumluluk kontrolleri ve tanılama

Başlangıçta etkin Mainline veya stok ADB arka plan programı (`adbd`) ile kimlik doğrulama kütüphanesi (`libadbd_auth.so`) kontrol edilir. **Tanılama → Tanılamayı çalıştır** dinleyiciyi yeniden başlatmadan her iki SHA-256 özetini, root erişimini, seçili Tailscale bağlantısını, dinleyici durumunu ve hata nedenini gösterir.

### Normal başlatma koşulları

İki dosyanın SHA-256 değerleri ve cihazın API düzeyi kayıtlı bir profille eşleşirse sabit profil öncelik kazanır. Doğrulanmış örnekler arasında Android 16'daki [arrows We2 Plus M08](compatibility/arrows-m08.md) (`W1VH36H.80-34-2-2-1-12-4`) ve Android 17 SM-S948Q üzerindeki Mainline ADB `373041180`, `373041560` bulunur.

Çift kayıtlı değilse veya API düzeyi farklıysa API 30 ve sonrasında (API 38+ dahil) şu iki kontrol çalıştırılır:

1. **Dinamik ELF64 kimlik doğrulama ABI denetimi** — Her iki dosyanın cihaza uygun ELF64 ikili dosyası olduğu, `adbd`'nin `libadbd_auth.so` ve `libc.so` kütüphanelerine bağlı olduğu, zorunlu 6 fonksiyonu içe aktardığı ve tüm `adbd_auth_*` içe aktarımlarının `libtailadb_policy.so` tarafından yakalanan 16 fonksiyon içinde bulunduğu doğrulanır.
2. **Yalıtılmış sürüm kontrolü** — Yalnızca dinamik denetim geçildiğinde soket oluşturması engellenmiş UID/GID 2000 sürecinde `adbd --version` çalıştırılır. 1,5 saniye içinde sürüm alınırsa normal başlatmaya izin verilir (`ABI_AUDITED`) ve `API 38 / Mainline ABI audited` gibi bir profil adı gösterilir.

**ELF denetimi ve sürüm kontrolü tek başına fonksiyon argüman türlerini veya fiziksel cihaz bağlantısını garanti etmez.** Android 18 Beta 1'e kadar destek resmi ARM64 imajlarının analizine dayanır; süreç yalıtımı ve kimlik doğrulama dinleyici başlarken ayrıca doğrulanır.

### Yeni ADB sürümlerinde framework bildirimleri

Android 17.2, Canary ve Android 18 Beta 1 gibi sürümlerde `libadbd_auth.so`, `adbd_auth_send_message` fonksiyonunu dışa aktarır. `libtailadb_policy.so` hem global hem weak başvuruları yakalayarak çağıran süreci, kimlik doğrulama bağlamını ve veri işaretçisi/uzunluk tutarlılığını kontrol eder ve tek yönlü framework bildirimini düşürür; böylece Tail ADB'nin özel kimlik doğrulama bağlamı gerçek `libadbd_auth.so`'ya ulaşmaz. [Uyumluluk ve cihaz testleri (Japonca)](compatibility/android17.md)

### Uyarıyı yok sayarak başlatma

Uyumluluk hatasıyla durdurulursa veya tanılama doğrulanmamış çift uyarısı verirse **Bağlantı → Uyarıyı yok sayarak başlat** seçeneğini deneyebilirsiniz. **Kimlik doğrulama başarısız olabilir veya arka plan programı çökebilir.** Yalnızca **Riski anlıyorum, yine de başlat** onaylandığında çalışır; dosyalardan biri okunamıyorsa (`READ_FAILED`) kullanılamaz.

Yalnızca Tailscale bağlaması, UID 2000 shell yalıtımı ve ana bilgisayar kısıtlamaları korunur. Onay yalnızca geçerli oturum için geçerlidir (ana bilgisayar izni değişiklikleriyle tetiklenen yeniden başlatmalar dahil) ve açılıştaki otomatik başlatmaya aktarılmaz.

## Otomatik başlatma ve bağlantı kurtarma

**Ayarlar → Otomatik başlat** varsayılan olarak açıktır ve kapatıldığında tercih korunur. Cihaz yeniden başlatıldığında kayıtlı ayarlar ve izinlerle bir kez başlatmayı dener. Aynı açılışta manuel durdurulduysa tekrar otomatik başlamaz; root kullanılamıyorsa hata gösterip durur ve arka planda tekrar tekrar izin istemez.

- **Bağlantı → Seçili kullanıcının Tailscale bağlantısını kontrol et** başka kullanıcıdaki bağlantıyı, bağlantı olmamasını ve kontrol hatasını ayarları değiştirmeden ayırt eder.
- Onaylı PC'ler aynı anda en fazla 8 ADB oturumu açabilir; ek bağlantılar boş yuva bekler. Telefonun kendi Tailscale IP'sinden gelen bağlantılar reddedilir.
- Bağlı veya bağlantısız kararlı durumda pil tasarrufu için periyodik VPN ve durum kontrollerinin (`dumpsys`) aralığı kademeli olarak 5 dakikaya kadar uzatılır. Ağ değişiklikleri kontrolü hızlandırır ve aynı Tailscale bağlantısı geçerliyken dinleyici kesilmez.
- Seçili kullanıcının VPN bağlantısı doğrulanamazsa dinleyici kapatılır ve artan aralıklarla yeniden denenir; bağlantı doğrulandığında dinleyici yeniden oluşturulur. Kesinti sırasında çalışan komutların devam edeceği garanti edilmez.

### İsteğe bağlı PC tarafı kurtarma

TCP bağlandığı halde ADB yanıt vermiyorsa PC'de `tailadb_watch.py` çalıştırabilirsiniz (Python 3.10+ ve güncel Android Platform Tools gerekir):

1. Sürüm eklerinden veya `tools/tailadb_watch.py` yolundan `tailadb_watch.py` dosyasını PC'ye kaydedin.
2. Normal ADB sunucusunun bu cihazla bağlantısını kesin.
3. **Bağlantı → PC kurtarma komutunu kopyala** ile kopyalanan komutu betik dizininde çalıştırın:

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

Betik özel bir yerel ADB sunucusu başlatır, kullanılacak `adb -P <port> -s <device>` önekini gösterir ve yeniden bağlanma sorunu çözmezse yalnızca kendi özel sunucusunu yeniden başlatır. Normal ADB sunucusu durdurulmaz; çıkmak için Ctrl+C kullanın.

Durum TCP portu ADB portunun bir fazlasıdır (ADB `65535` ise `65534`) ve Tailscale üzerinden yalnızca shell onaylı ana bilgisayarlar okuyabilir. Bu port açılamazsa ADB çalışmaya devam eder ancak PC kurtarma komutu devre dışı kalır.

## Desteklenen diller ve görünüm

Tail ADB 10 dilin tamamını destekler. Sistem dilini izlemek veya yalnızca Tail ADB için farklı bir dil seçmek üzere **hem uygulama içi dil seçiciyi** (**Ayarlar → Uygulama dili**) hem de **Android 13+ işletim sistemi uygulama bazlı dil ayarlarını** (`android:localeConfig`) kullanabilirsiniz:

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

Material 3 arayüzünü duvar kağıdı renklerine uyarlamak için **Ayarlar → Material You** seçeneğini açın. Kapalıysa veya cihaz desteklemiyorsa standart mavi tema kullanılır.

## Lisanslar ve geliştirme

Tail ADB [MIT License](../LICENSE) ile yayınlanır ve resmi bir Tailscale uygulaması değildir.

**Ayarlar → Lisanslar** uygulamayı ve açık kaynak kütüphanelerini listeler; ad, lisans veya kimliğe göre arama yapıp lisans metni ile bildirimleri kopyalayabilirsiniz. Bağımlılık bilgileri [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) dosyasında da yer alır.

APK boyutunu küçültmek için yayın derlemeleri R8 optimizasyonu ve kaynak küçültme uygular, yalnızca `arm64-v8a` yerel kütüphanelerini içerir ve yalnızca desteklenen 10 dili (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`) korur.

[Geliştirici kılavuzu (Japonca)](development.md) · [Derleme ortamı](build-environment.md) · [Kod stili (Japonca)](source-style.md)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
