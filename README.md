<p align="center">
  <img src="assets/banner.svg" alt="Mora Shield" width="100%">
</p>

<p align="center">
  <a href="https://github.com/mirkov888/privacy-shild/actions/workflows/build.yml"><img src="https://github.com/mirkov888/privacy-shild/actions/workflows/build.yml/badge.svg" alt="Build Mora Shield APK"></a>
  <a href="https://github.com/mirkov888/privacy-shild/actions/workflows/android-build.yml"><img src="https://github.com/mirkov888/privacy-shild/actions/workflows/android-build.yml/badge.svg" alt="Mora Shield Android CI"></a>
  <img src="https://img.shields.io/badge/versi-3.10.0-e8a33d" alt="Versi 3.10.0">
  <a href="LICENSE"><img src="https://img.shields.io/github/license/mirkov888/privacy-shild" alt="Lisensi MIT"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3ddc84" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/root-KernelSU%20%7C%20Magisk%20%7C%20APatch-orange" alt="Root">
</p>

# Mora Shield

Suite root & privasi untuk Android: anti-tracking, kontrol aplikasi dan modul, jaringan, audio, asisten AI, sampai alat flash dan Linux chroot — semua dalam satu aplikasi berbahasa Indonesia, dibangun dengan Kotlin + Jetpack Compose (Material 3) dan inti Rust (JNI).

## Fitur

### Privasi & Keamanan
- **Monitor & Keamanan** — pantau aktivitas aplikasi, deteksi risiko jaringan, audit izin, ekspor laporan.
- **Lokasi per Aplikasi** — profil lokasi statis, acak, radius, dan interval untuk tiap aplikasi.
- **Identitas Perangkat per Aplikasi** — profil Manufacturer/Brand/Model/Device/Product per aplikasi.
- **Kontrol Izin & Sensor per Aplikasi** — izin sensitif, clipboard, sensor, aktivitas latar, firewall per aplikasi.
- **Mora Identity Studio** — katalog profil Android/iOS/Windows/macOS/Linux dan pengujian User-Agent.
- **Mora Core** — registri aplikasi ekosistem Mora, konektor, kebijakan per aplikasi, dan audit perintah.

### Jaringan
- **Jaringan & WiFi** — kecepatan real-time (termasuk Ethernet via adaptor USB-C RJ45), info koneksi, pengaturan WiFi (nyala/mati, pindai, sambung, lupakan), dan speed test aktif dengan riwayat.
- **Statistik Jaringan** — riwayat penggunaan data total dan per aplikasi.

### Sistem & Root
- **Kontrol Aplikasi** — bekukan/aktifkan aplikasi, debloat aplikasi sistem, jadikan aplikasi sistem (dan kembalikan), detail & ekspor inventaris.
- **Manajer Modul** — pasang, aktifkan, nonaktifkan, hapus modul KernelSU/Magisk/APatch, tombol Action, dan pembuka WebUI modul.
- **Pusat Sistem** — status baterai/thermal, editor properti (`persist.*`/`debug.*`), pengelola service init, backup/pulihkan konfigurasi root.
- **Terminal** — shell Android dan perintah root.
- **Statistik Aplikasi** — waktu layar dan penggunaan per aplikasi.

### Audio
- **Mora Audio** — kontrol penuh modul Mora Audio Suite: mode dengar, BassBoost, AutoEQ 28 model headphone, convolver IRS, codec Bluetooth, spektrum live, statistik mendengarkan persisten.

### AI
- **Asisten AI (Lokal Chat)** — satu layar chat dua mode: **Mode API** (Gemini, Claude/Anthropic, atau OpenAI-compatible seperti OpenRouter/DeepSeek — kunci API sendiri, tersimpan lokal, tidak pernah tertanam di APK) dan **Mode Lokal** (model GGUF berjalan 100% offline di HP via llama.cpp: katalog model siap unduh + impor `.gguf`, cek RAM, streaming, telemetri, statistik per jawaban, panel parameter, riwayat per hari). Tab Terjemah & Jelaskan tetap memakai Gemini.

### Flash, Sistem Kedua & Linux
- **Sistem Kedua (DSU)** — pasang GSI sebagai sistem kedua tanpa menghapus ROM utama, plus pengecek virtualisasi (KVM/Gunyah/AVF).
- **Flash & Recovery** — flash image (termasuk kernel `boot.img`) ke partisi HP ini lewat root, backup partisi, pasang zip otomatis lewat recovery, menu reboot lengkap.
- **Fastboot via OTG** — HP ini menjadi host fastboot untuk HP lain lewat kabel OTG: getvar, flash/erase/boot, reboot, unlock/lock bootloader, perintah manual.
- **Linux (chroot)** — jalankan Debian, Ubuntu, Alpine, atau Arch Linux ARM di HP ini lewat chroot (kecepatan native), lengkap dengan shell, SSH, dan panduan VNC.
- **Kernel & Performa** — tuning CPU (governor + frekuensi min/maks per cluster), GPU Adreno/KGSL, ZRAM, parameter VM, refresh rate, profil sekali ketuk (Hemat/Seimbang/Performa), dan terapkan saat boot.
- **Game Space** — daftar game dengan mode Performa sekali ketuk dan pemulihan profil setelah bermain.
- **Log Sistem** — penampil logcat & dmesg dengan filter, salin, dan simpan.
- **Peluncur Aktivitas** — buka activity apa pun dari aplikasi terpasang lewat root.
- **Widget & pintasan** — widget Performa, Aksi Cepat, dan Statistik Live di layar utama; pintasan tekan-lama ikon untuk Game Space, Kernel & Performa, Bersihkan RAM, dan Mode Performa.

## Pratinjau

<p align="center">
  <img src="assets/Beranda.png" alt="Beranda" width="24%">
  <img src="assets/Jaringan%20%26%20WiFi.png" alt="Jaringan & WiFi" width="24%">
  <img src="assets/Mora%20Audio.png" alt="Mora Audio" width="24%">
  <img src="assets/Linux%20(chroot).png" alt="Linux (chroot)" width="24%">
</p>

<p align="center"><i>Ilustrasi antarmuka Mora Shield.</i></p>

## Unduh

APK terbaru dibangun otomatis oleh GitHub Actions pada setiap push ke `main`:

1. Buka tab [Actions](https://github.com/mirkov888/privacy-shild/actions).
2. Pilih run **Build Mora Shield APK** terbaru yang sukses.
3. Unduh artifact **Mora-Shield-Phase16-APK** (release, ter-sign) atau **MoraShield-debug-apk** dari workflow Android CI.

> Artifact Actions memiliki masa simpan terbatas. Jika sudah kedaluwarsa, picu ulang workflow atau build dari source.

## Build dari source

Persyaratan: JDK 17, Android SDK (platform 35, build-tools 35).

```bash
git clone https://github.com/mirkov888/privacy-shild.git
cd privacy-shild
./gradlew :app:assembleRelease
```

Inti Rust (Mora Rust Core) diambil dari repo `mirkov888/mora-rust-android` pada commit yang dipin di workflow; CI membangun `jniLibs` (arm64-v8a, armeabi-v7a, x86_64) secara otomatis. Untuk build lokal, hasilkan `app/src/main/jniLibs` dari source Rust yang sama terlebih dahulu.

## Persyaratan

- Android 8.0 (API 26) atau lebih baru.
- Root (KernelSU/Next, Magisk, atau APatch) untuk fitur root; sebagian fitur tetap berfungsi tanpa root.
- Bootloader unlocked untuk fitur flash/DSU.

## Dokumen pengembangan

Catatan per fase pengembangan tersedia di folder [`docs/`](docs/), termasuk [integrasi konektor](INTEGRATION.md) dan [roadmap](ROADMAP-PHASE13-16.md). Riwayat perubahan tercatat di [CHANGELOG.md](CHANGELOG.md); panduan kontribusi ada di [CONTRIBUTING.md](CONTRIBUTING.md).

## Lisensi

[MIT](LICENSE) — bebas dipakai, dimodifikasi, dan disebarluaskan dengan mencantumkan pemberitahuan hak cipta.

## Kredit

Dikembangkan oleh **Mora** ([mirkov888](https://github.com/mirkov888)).
