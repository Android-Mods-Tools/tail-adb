# Tail ADB

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · Bahasa Indonesia · [Türkçe](README.tr.md) · [Español](README.es.md)

Tail ADB membuat **listener ADB independen yang hanya dapat diakses melalui Tailscale** pada perangkat Android yang sudah di-root. Berfungsi di Wi-Fi maupun data seluler tanpa perlu mengaktifkan **Proses debug nirkabel** bawaan Android.

Tail ADB memverifikasi VPN Tailscale milik pengguna Android yang dipilih, lalu mengikat listener khusus tersebut ke antarmuka dan alamat IPv4 Tailscale perangkat sehingga tidak terbuka ke jaringan LAN.

## Persyaratan

- **Android 11 (API 30) hingga Android 18+ (API 38+), khusus ARM64 (`arm64-v8a`)**. Tail ADB memeriksa kompatibilitas daemon ADB dan pustaka autentikasi perangkat saat mulai.
- KernelSU yang mendukung `su --ksu-no-new-privs` untuk mencegah eskalasi ulang hak akses. Pengujian perangkat menggunakan kode versi `32664` dan `32680`.
- Tailscale terpasang di perangkat Android dan PC, serta perangkat dapat dijangkau PC dalam tailnet yang sama.
- Android Platform Tools (`adb`) di PC.

Tidak memerlukan Xposed, LSPosed, atau cakupan Vector. Tail ADB tidak membuka kunci bootloader, melakukan root, atau masuk ke Tailscale.

## Pemasangan dan pembaruan

- Unduh dan pasang APK bertanda tangan kunci rilis khusus dari [GitHub Releases](https://github.com/Android-Mods-Tools/tail-adb/releases).
- Pada Android 15 ke atas, Tail ADB juga dapat dipasang dan diperbarui melalui [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

Jika PC sudah terhubung lewat ADB, Anda juga dapat memasang atau memperbarui dengan perintah berikut:

```sh
adb install -r TailAdb-<version>-release.apk
```

Saat pertama kali dibuka, Tail ADB meminta akses root secara otomatis. Jika ditolak, ketuk pesan kesalahan untuk melihat petunjuk di **Detail**, berikan izin root di pengelola root Anda, kembali ke aplikasi, lalu ketuk **Mulai ADB**.

## Koneksi pertama

1. Hubungkan perangkat Android dan PC ke Tailscale.
2. Secara bawaan Tail ADB memakai pengguna Android saat ini. Jika Tailscale berjalan di profil lain seperti profil kerja, pilih di **Pengaturan → Pengguna VPN Tailscale**.
3. Pada tab **Koneksi**, ketuk **Mulai ADB**. Port bawaan adalah `5555` dan dapat diubah ke rentang `1024`–`65535` saat listener berhenti.
4. Ketuk **Salin perintah** lalu jalankan di PC. Contoh berikut hanya ilustrasi; gunakan alamat dan port yang tampil di aplikasi:

```sh
adb connect 100.64.0.10:5555
```

Koneksi dari host yang belum disetujui langsung diputus. Bila tidak ada host lain yang terhubung, aplikasi menampilkan IP Tailscale PC dan status **menunggu persetujuan shell**. Periksa IP, aktifkan **Izinkan shell ADB**, lalu jalankan ulang perintah setelah listener dimulai ulang. Untuk mendaftarkan PC lain, putuskan dulu host yang sedang terhubung.

Listener tetap berjalan tanpa notifikasi menetap saat antarmuka aplikasi ditutup. Ketuk **Hentikan** untuk mematikannya.

### Hemat baterai saat ADB tidak digunakan (disarankan)

Jika PC terus terhubung ke ADB melalui jaringan, PC bisa tetap mengirim data untuk mempertahankan koneksi meski Anda tidak menjalankan perintah apa pun. Hal ini terutama terjadi di Windows dan dapat membuat perangkat Android sulit masuk ke mode tidur sehingga baterai lebih cepat habis.

Instal [ADB Idle Guard](https://github.com/Android-Mods-Tools/adb-idle-guard) di PC yang menjalankan macOS, Debian, Ubuntu, atau Windows. Alat ini otomatis memutus koneksi hanya saat ADB tidak digunakan dan menyambungkannya kembali saat Anda menjalankan perintah `adb` berikutnya. Anda bisa menghemat baterai tanpa mengubah perintah yang biasa digunakan.

Di ponsel, ketuk **Koneksi → Salin tautan** di Tail ADB untuk menyalin tautan GitHub, lalu kirimkan ke PC.

## Izin per host dan autentikasi

Memberikan akses root ke Tail ADB tidak otomatis membuka shell bagi host tak disetujui. Setiap sesi ADB dimulai sebagai pengguna `shell` Android (UID 2000), bahkan untuk PC yang diizinkan eskalasi root:

```text
uid=2000(shell) ... context=u:r:shell:s0
```

Operasi jaringan di dalam shell ADB berjalan dalam network namespace terpisah dari lalu lintas aplikasi biasa.

Kelola izin tiap IP Tailscale asal di **Pengaturan → Host diizinkan** (maksimal 32 host). Mengubah izin saat aktif akan memulai ulang listener dan memutus semua koneksi. **Shell baru hanya dapat memakai `su` jika semua host yang sedang terhubung memiliki izin root.** Setelah host khusus-shell terputus, buka shell baru agar izin terbaru berlaku.

| Tindakan | Hasil |
| --- | --- |
| Aktifkan **Izinkan eskalasi root** dan konfirmasi dialog | Mengizinkan akses shell sekaligus eskalasi root. |
| Nonaktifkan **Izinkan eskalasi root** | Akses shell tetap aktif. |
| Nonaktifkan **Izinkan shell ADB** | Akses root ikut dicabut. |

Secara bawaan, Tail ADB memverifikasi izin berdasarkan IP Tailscale asal. Agar juga mewajibkan kunci ADB yang terdaftar di Android, hentikan listener lalu aktifkan **Pengaturan → Wajibkan juga kunci ADB yang disetujui Android**.

Untuk memasangkan via kode atau kode QR, buka **Diagnostik → Buka opsi pengembang** dan pilih **Proses debug nirkabel**. Koneksi dan izin bawaan dikelola terpisah oleh Android.

## Proses debug nirkabel Android

Demi menghemat baterai, secara bawaan Tail ADB mematikan Proses debug nirkabel Android satu kali saat listener mulai atau pulih. **Sesi ADB Wi-Fi bawaan Android akan terputus.** Jika ingin memakai keduanya bersamaan, matikan penonaktifan otomatis di **Pengaturan** sebelum memulai. Mengubah opsi ini saat aktif akan memulai ulang listener; setelah memperbarui dari versi lama, hentikan lalu mulai ulang listener sekali.

Buka **Koneksi → Proses debug nirkabel** untuk mengecek atau mengubah statusnya. Pengaktifan manual bertahan selama sesi mendengarkan yang sama dan akan dimatikan lagi saat Tail ADB dimulai ulang atau pulih dari putusnya Tailscale. Menghentikan Tail ADB tidak pernah menyalakannya kembali secara otomatis.

Dari PC yang terhubung ke Tail ADB dengan **eskalasi root diizinkan**, jalankan salah satu perintah berikut memakai Python 3.10+ dan `tailadb_watch.py`:

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555 --wireless-adb-status
python3 tailadb_watch.py --device 100.64.0.10:5555 --enable-wireless-adb
python3 tailadb_watch.py --device 100.64.0.10:5555 --disable-wireless-adb
```

Tambahkan `--server-port <port>` jika memakai server pemulihan khusus. Perintah berjalan lewat koneksi ADB terautentikasi dan menampilkan nilai `adb_wifi_enabled` serta port TLS Android bila tersedia.

## Pemeriksaan kompatibilitas dan diagnostik

Saat mulai, Tail ADB memeriksa daemon ADB Mainline atau bawaan (`adbd`) bersama `libadbd_auth.so`. **Diagnostik → Jalankan diagnostik** menampilkan hash SHA-256 keduanya, status root, koneksi Tailscale terpilih, status listener, dan alasan kegagalan tanpa memulai ulang listener.

### Syarat mulai normal

Jika kedua SHA-256 dan level API cocok dengan profil terdaftar, profil tetap diprioritaskan. Contoh terverifikasi mencakup [arrows We2 Plus M08](compatibility/arrows-m08.md) pada Android 16 (`W1VH36H.80-34-2-2-1-12-4`) serta Mainline ADB `373041180` dan `373041560` pada SM-S948Q Android 17.

Bila pasangan belum terdaftar atau level API berbeda, pemeriksaan berikut dijalankan sejak API 30 (termasuk API 38+):

1. **Audit ABI autentikasi ELF64 dinamis** — Memastikan kedua berkas adalah biner ELF64 valid, `adbd` bergantung pada `libadbd_auth.so` dan `libc.so`, mengimpor 6 fungsi wajib, dan seluruh impor `adbd_auth_*` tercakup dalam 16 fungsi yang dicegat `libtailadb_policy.so`.
2. **Pemeriksaan versi terisolasi** — Hanya bila audit dinamis lolos, Tail ADB menjalankan `adbd --version` sebagai UID/GID 2000 tanpa izin membuat soket. Jika versi terbaca dalam 1,5 detik, mulai normal diizinkan dengan hasil `ABI_AUDITED` dan profil seperti `API 38 / Mainline ABI audited`.

**Audit ELF dan pemeriksaan versi saja tidak menjamin kecocokan tipe argumen atau koneksi di perangkat fisik.** Dukungan hingga Android 18 Beta 1 didasarkan pada analisis citra ARM64 resmi; isolasi proses dan autentikasi diperiksa terpisah saat listener dimulai.

### Notifikasi framework pada versi ADB terbaru

Pada Android 17.2, Canary, dan Android 18 Beta 1, `libadbd_auth.so` mengekspor `adbd_auth_send_message`. `libtailadb_policy.so` mencegat referensi global maupun weak, memvalidasi proses pemanggil, konteks autentikasi, dan konsistensi pointer/panjang data, lalu membuang notifikasi satu arah ke framework agar konteks autentikasi khusus Tail ADB tidak masuk ke `libadbd_auth.so` asli. [Kompatibilitas dan pengujian perangkat (Jepang)](compatibility/android17.md)

### Mulai dengan mengabaikan peringatan

Jika gagal mulai karena kompatibilitas atau diagnostik menampilkan peringatan pasangan belum terverifikasi, Anda dapat mencoba **Koneksi → Mulai dengan mengabaikan peringatan**. **Autentikasi dapat gagal atau daemon dapat crash.** Proses hanya berlanjut setelah memilih **Tetap mulai**, dan tidak tersedia bila berkas gagal dibaca (`READ_FAILED`).

Pengikatan khusus Tailscale, isolasi shell UID 2000, dan pembatasan host tetap berlaku. Persetujuan hanya berlaku untuk sesi ini (termasuk restart akibat perubahan izin host) dan tidak terbawa ke mulai otomatis saat boot.

## Mulai otomatis dan pemulihan koneksi

**Pengaturan → Mulai otomatis** aktif secara bawaan dan mempertahankan pilihan nonaktif yang disimpan. Saat hitungan boot Android berubah, Tail ADB mencoba mulai sekali dengan pengaturan tersimpan. Penghentian manual pada boot yang sama tidak memicu mulai otomatis lagi; jika root tidak tersedia, aplikasi menampilkan galat dan berhenti tanpa meminta berulang di latar belakang.

- **Koneksi → Periksa koneksi Tailscale pengguna terpilih** membedakan koneksi pada pengguna lain, tidak terhubung, dan gagal periksa tanpa mengubah konfigurasi.
- Host yang disetujui dapat memakai hingga 8 sesi ADB bersamaan; koneksi tambahan menunggu slot kosong. Koneksi dari IP Tailscale ponsel sendiri ditolak.
- Saat kondisi terhubung maupun terputus stabil, interval pemeriksaan VPN dan status berkala (`dumpsys`) diperpanjang bertahap hingga 5 menit untuk menghemat baterai. Perubahan jaringan mempercepat pemeriksaan VPN, dan listener tetap aktif selama koneksi Tailscale yang sama masih valid.
- Jika VPN pengguna terpilih tak lagi terverifikasi, listener ditutup dan dicoba ulang dengan jeda meningkat hingga koneksi kembali terverifikasi. Perintah yang sedang berjalan saat putus tidak dijamin berlanjut.

### Pemulihan otomatis sisi PC (opsional)

Jika TCP tersambung tetapi ADB tidak merespons, jalankan `tailadb_watch.py` di PC (perlu Python 3.10+ dan Android Platform Tools terbaru):

1. Simpan `tailadb_watch.py` dari lampiran rilis atau `tools/tailadb_watch.py`.
2. Putuskan perangkat dari server ADB biasa.
3. Pilih **Koneksi → Salin perintah pemulihan PC** dan jalankan di direktori skrip:

```sh
python3 tailadb_watch.py --device 100.64.0.10:5555
```

Skrip menjalankan server ADB lokal khusus, menampilkan awalan `adb -P <port> -s <device>`, lalu hanya memulai ulang server khusus tersebut jika penyambungan ulang gagal memulihkan. Server ADB reguler tidak dihentikan; tekan Ctrl+C untuk keluar.

Port TCP status adalah satu angka di atas port ADB (`65534` jika ADB memakai `65535`) dan hanya dapat dibaca via Tailscale oleh host dengan izin shell. Jika port ini gagal dibuka, ADB tetap berjalan tetapi pemulihan PC dinonaktifkan.

## Bahasa yang didukung dan tampilan

Tail ADB mendukung semua 10 bahasa. Anda dapat mengikuti bahasa sistem atau memilih bahasa khusus untuk Tail ADB melalui **pemilih bahasa di dalam aplikasi** (**Pengaturan → Bahasa aplikasi**) maupun **pengaturan bahasa per aplikasi Android 13+** (`android:localeConfig`):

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

Aktifkan **Pengaturan → Material You** agar tampilan Material 3 mengikuti warna wallpaper (Dynamic Color). Jika nonaktif atau tidak didukung, tema biru standar digunakan.

## Lisensi dan pengembangan

Tail ADB dirilis di bawah [MIT License](../LICENSE) dan bukan aplikasi resmi Tailscale.

**Pengaturan → Lisensi** menampilkan aplikasi beserta pustaka sumber terbuka dengan pencarian berdasarkan nama, lisensi, atau ID serta penyalinan teks lisensi dan pemberitahuan. Informasi dependensi juga tersedia di [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

Untuk memperkecil ukuran APK, build rilis menerapkan optimasi dan pengecilan sumber daya R8, hanya menyertakan pustaka native `arm64-v8a`, dan hanya mempertahankan 10 lokal yang didukung (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`).

[Panduan pengembang (Jepang)](development.md) · [Lingkungan build](build-environment.md) · [Gaya kode (Jepang)](source-style.md)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
