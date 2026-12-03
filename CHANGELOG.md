# Changelog

Semua perubahan penting Mora Shield dicatat di file ini.
Format mengikuti [Keep a Changelog](https://keepachangelog.com/id/1.1.0/) dan [Semantic Versioning](https://semver.org/lang/id/).

## [Unreleased]

### Ditambahkan
- **Asisten AI dua mode (Lokal Chat)**: Mode API dengan penyedia Gemini / Claude (Anthropic) / OpenAI-compatible (kunci pengguna, streaming SSE) dan Mode Lokal dengan mesin llama.cpp on-device (Llamatik) — katalog GGUF (SmolLM2 360M, Qwen2.5 0.5B/1.5B, Llama 3.2 1B/3B) + impor `.gguf`, cek RAM, streaming dengan kursor berkedip, blok kode + Salin, statistik per jawaban, telemetri RAM/konteks, panel parameter, riwayat chat per hari + pencarian. Kotlin dinaikkan ke 2.1.21 (syarat metadata Llamatik); APK kini arm64-v8a saja.
- **Kernel & Performa**: governor + frekuensi min/maks CPU per cluster, tuning GPU (KGSL), ZRAM (ukuran + algoritma), parameter VM, kontrol refresh rate, profil Hemat/Seimbang/Performa, terapkan saat boot via `/data/adb/service.d`.
- **Game Space**: deteksi game otomatis + tambah manual, main dengan profil Performa, pemulihan Seimbang.
- **Log Sistem**: penampil logcat/dmesg dengan filter kata kunci, salin, simpan ke `/sdcard/MoraBackup`, bersihkan logcat.
- **Peluncur Aktivitas**: buka activity apa pun (termasuk non-exported) lewat root `am start`.
- Tiga widget layar utama (Performa, Aksi Cepat, Statistik Live) dan pintasan aplikasi (tekan lama ikon).

## [3.10.0] - 2026-12-03

### Ditambahkan
- **Jaringan & WiFi**: kecepatan real-time (termasuk Ethernet via adaptor USB-C RJ45), info koneksi, pengaturan WiFi (nyala/mati, pindai, sambung, lupakan, jaringan tersimpan), speed test aktif dengan riwayat.
- **Asisten AI**: terjemah, penjelasan, dan chat berbasis Gemini dengan kunci API sendiri yang tersimpan lokal di perangkat.
- **Mora Audio**: layar kontrol penuh modul Mora Audio Suite — mode dengar, BassBoost, AutoEQ 28 model, convolver IRS, codec Bluetooth, spektrum live, statistik mendengarkan persisten.
- **Manajer Modul**: pasang/aktifkan/nonaktifkan/hapus modul KernelSU/Magisk/APatch, tombol Action, pembuka WebUI modul.
- **Pusat Sistem**: status baterai/thermal, editor properti `persist.*`/`debug.*`, pengelola service init, backup/pulihkan konfigurasi root.
- **Sistem Kedua (DSU)**: pasang GSI sebagai sistem kedua tanpa menghapus ROM utama, pengecek virtualisasi (KVM/Gunyah/AVF), kartu unduh GSI populer.
- **Flash & Recovery**: flash image (termasuk kernel `boot.img`) ke partisi lewat root, backup partisi, pasang zip otomatis lewat recovery, menu reboot lengkap.
- **Fastboot via OTG**: HP menjadi host fastboot untuk HP lain — getvar, download+flash/erase/boot, reboot, unlock/lock, perintah manual.
- **Linux (chroot)**: katalog distro (Alpine, Ubuntu, Debian, Arch Linux ARM), impor rootfs sendiri, shell chroot, SSH, panduan VNC.
- Kustomisasi tema aplikasi.

### Diubah
- **Kontrol Aplikasi** didesain ulang: pencarian, filter berlabel, chip status, menu overflow per aplikasi.
- README repo ditulis ulang dengan banner, badge, dan daftar fitur lengkap; lisensi MIT ditambahkan.

## [3.9.0] dan sebelumnya

Riwayat pengembangan fase awal (Phase 1–16: Mora Core, monitor aktivitas, kontrol per aplikasi, Identity Studio, integrasi konektor) tercatat di folder [`docs/`](docs/) dan dokumen fase di root repo.
