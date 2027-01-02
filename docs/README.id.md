# SIM Pilot

[![GitHub stars](https://img.shields.io/github/stars/OneUI-Mods/sim-pilot?style=flat-square&color=e0a500)](https://github.com/OneUI-Mods/sim-pilot/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/OneUI-Mods/sim-pilot/total?style=flat-square&color=007ec6)](https://github.com/OneUI-Mods/sim-pilot/releases)
[![GitHub release](https://img.shields.io/github/v/release/OneUI-Mods/sim-pilot?style=flat-square&color=2da44e)](https://github.com/OneUI-Mods/sim-pilot/releases/latest)
![One UI 7, 8, 9](https://img.shields.io/badge/One_UI-7%20%7C%208%20%7C%209-6750a4?style=flat-square)

[日本語](../README.md) | [English](../README.en.md) | [한국어](README.ko.md) | [简体中文](README.zh-CN.md) | [繁體中文](README.zh-TW.md) | [Русский](README.ru.md) | [Português (BR)](README.pt-BR.md) | **Bahasa Indonesia** | [Türkçe](README.tr.md) | [Español](README.es.md)

Kelola SIM default untuk data seluler, panggilan, dan pesan secara terpisah pada perangkat dual-SIM. Bandingkan kekuatan sinyal dan kualitas koneksi untuk mengalihkan SIM data secara otomatis.

## Mulai otomatis setelah perangkat menyala

Di **Pengaturan**, opsi **Mulai otomatis setelah perangkat menyala** aktif secara default. Jika sebelumnya sudah Anda matikan, pengaturan tersebut akan tetap nonaktif. Setelah perangkat menyala, SIM Pilot hanya melanjutkan pemantauan dan pemulihan Wi-Fi yang telah Anda aktifkan tanpa mengubah sakelar fitur, izin, atau pembatasan di layar kunci. Meskipun mulai otomatis dimatikan, Anda tetap dapat melanjutkan fitur-fitur ini dengan membuka aplikasi.

## Fitur utama

- Pengalihan manual serta pengalihan otomatis saat kualitas koneksi menurun.
- Menentukan SIM pilihan untuk dipulihkan secara terpisah bagi data, panggilan, dan pesan saat terhubung ke Wi-Fi.
- Menampilkan informasi sinyal, sel, dan kualitas koneksi per SIM (termasuk dukungan fallback `SignalStrength` di Android 16 dan One UI 7/8/9).
- Pengelolaan paket data yang mendukung paket bulanan, periode kustom, beberapa paket tambahan (top-up), dan input sisa kuota secara manual.
- Penahanan pengalihan saat panggilan berlangsung, disertai pengaman seperti pemeriksaan beruntun, cooldown, histeresis, pencegahan ping-pong, backoff per kandidat, dan penahanan sementara setelah pengalihan manual.
- Memeriksa kualitas koneksi terlebih dahulu sebelum pengalihan sementara agar penurunan indikator sinyal saja tidak memicu perpindahan yang tidak perlu. Jika pembaruan hasil validasi jaringan dari OS lambat, SIM Pilot langsung menjalankan probe konektivitas terbatas yang tidak macet untuk memastikan koneksi aktif.
- Saat pengujian kecepatan, jika data yang terkumpul mencukupi, kecepatan pada fase transfer stabil akan diprioritaskan dengan mengecualikan jeda koneksi awal.
- **Mode Hemat Daya (kontrol 4G otomatis bergaya 5G Auto)**: hanya menggunakan `ALLOWED_NETWORK_TYPES_REASON_POWER` melalui Shizuku / Sui tanpa menimpa jenis jaringan pilihan pengguna (`REASON_USER`), secara otomatis membatasi dan memulihkan 5G NR saat terhubung ke Wi-Fi, layar mati (jeda 15 detik), perjalanan cepat (deteksi perpindahan sel dengan penahanan 3 menit), dan baterai lemah (≤20%, dilepas saat ≥25% atau mengisi daya), lengkap dengan pemilihan SIM target, perlindungan saat panggilan, dan pemulihan otomatis yang terjamin.
- Pengoptimalan baterai dan kuota data: menjeda pemantauan saat layar mati, mencegah bangun latar yang tidak perlu saat pengalihan otomatis nonaktif (mode pemulihan Wi-Fi saja), mengurangi frekuensi tes kecepatan berkala, pemeriksaan SIM cadangan, dan pembaruan radio saat Mode Hemat Daya maupun perjalanan cepat, menggunakan interval 5 menit serta menahan pemicu seluler saat Wi-Fi stabil, dan melanjutkan fitur secara otomatis setelah perangkat dimulai ulang atau aplikasi diperbarui.
- Melihat dan mengekspor log diagnostik yang tersimpan secara lokal di perangkat.
- Tiga layar utama — **Beranda**, **Radio**, dan **Pengaturan** — dibangun menggunakan Jetpack Compose dan Material 3. Opsi **Material You** di **Pengaturan** (aktif secara default) menyesuaikan warna tema dengan wallpaper menggunakan Dynamic Color; matikan untuk kembali ke tema biru standar.
- Buka **Pengaturan** → **Lisensi** untuk melihat satu daftar layar penuh yang memuat SIM Pilot dan seluruh pustaka sumber terbuka. Anda dapat mencari berdasarkan nama, lisensi, atau ID, lalu membuka entri untuk membaca teks lisensi lengkap atau menyalinnya ke papan klip.
- **Dukungan penuh 10 bahasa**: tersedia dalam bahasa Jepang, Inggris, Korea, Mandarin Sederhana, Mandarin Tradisional, Rusia, Portugis (Brasil), Indonesia, Turki, dan Spanyol, serta mendukung pengaturan bahasa per aplikasi pada Android 13+ (`locales_config.xml`).

## Persyaratan dan pengaturan awal

Diperlukan perangkat DSDV berarsitektur `arm64-v8a` dengan Android 12 (API 31) atau lebih baru, serta Shizuku atau Shizuku Plus. Android 16 dan One UI 7/8/9 turut didukung, dan hanya fitur yang metode pengalihannya terdeteksi kompatibel di perangkat yang akan diaktifkan.

Rilis stabil `v1.12.2` menargetkan target SDK API 37. Untuk menjaga ukuran APK tetap kecil, build rilis mengecilkan kode dengan R8, menghapus resource yang tidak digunakan, dan hanya menyertakan 10 lokal yang didukung (`en`, `ja`, `ko`, `zh-CN`, `zh-TW`, `ru`, `pt-BR`, `id`, `tr`, `es`).

1. Pasang APK dari [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) atau [GitHub Releases](https://github.com/OneUI-Mods/sim-pilot/releases/latest).
2. Jalankan Shizuku dan berikan izin akses ke SIM Pilot.
3. Berikan izin telepon dan lokasi, lalu kecualikan aplikasi dari pengoptimalan baterai jika diperlukan.
4. Periksa ambang batas kualitas, perilaku saat terhubung ke Wi-Fi, dan paket data di **Pengaturan**.
5. Aktifkan **Alihkan SIM data secara otomatis**.

## Penggunaan data dan batasan

Pengukuran kualitas menggunakan kuota jaringan. Failover otomatis dan pemicu seluler dihentikan saat tersambung ke Wi-Fi, sedangkan pemantauan dan pengukuran jaringan dihentikan saat layar mati. Proses pengalihan atau perbandingan dapat memutus koneksi sesaat. Pengalihan selama panggilan memang ditahan, namun kelancaran tanpa jeda pada semua aplikasi komunikasi tidak dapat dijamin.

Penghitungan sisa kuota oleh OS dapat mengalami keterlambatan. Periksa informasi dari operator Anda untuk tagihan dan sisa kuota yang akurat, lalu gunakan fitur sisa kuota manual bila perlu. Meskipun pemulihan otomatis aktif, pengalihan akan menunggu hingga Shizuku berjalan.

## Privasi dan penonaktifan

Log diagnostik disimpan secara lokal di perangkat. Nomor telepon, ICCID, dan IMEI tidak dicatat. Karena log berisi nama operator, nilai sinyal, identitas sel, penggunaan data, dan riwayat pengalihan, tinjau isinya terlebih dahulu sebelum membagikannya. Pemeriksaan konektivitas menggunakan endpoint pemeriksaan koneksi Android, dan pengukuran kecepatan menggunakan Cloudflare Speed Test.

Untuk menghentikan pengalihan otomatis, matikan sakelarnya. Jika diperlukan, kembalikan SIM default untuk data, panggilan, dan pesan secara manual.

## Pengembangan dan lisensi

Lihat [panduan pengembang (bahasa Jepang)](development.md) untuk petunjuk build, arsitektur internal, dan verifikasi, serta [lingkungan build](build-environment.md) untuk versi alat yang digunakan. Laporkan masalah melalui [Issues](https://github.com/OneUI-Mods/sim-pilot/issues) dengan menyertakan model perangkat, versi OS dan aplikasi target, serta langkah reproduksi.

SIM Pilot sendiri berstatus **All rights reserved** sebagaimana tercantum pada [LICENSE](../LICENSE). Ketersediaan repositori publik tidak memberikan izin redistribusi. Untuk komponen pihak ketiga, lihat [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).

[Daftar aplikasi OneUI Mods](https://github.com/OneUI-Mods)

## Dukung pengembangan

Jika proyek ini bermanfaat bagi Anda, Anda bisa mendukung pengembangannya melalui [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Dukung pengembangan](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
