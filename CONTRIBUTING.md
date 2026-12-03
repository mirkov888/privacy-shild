# Panduan Kontribusi

Terima kasih sudah tertarik berkontribusi ke Mora Shield! Proyek ini adalah suite root & privasi Android berbahasa Indonesia (Kotlin + Jetpack Compose + inti Rust via JNI).

## Melaporkan bug

Gunakan template **Laporan Bug** saat membuat issue. Sertakan:

- Versi Mora Shield dan versi Android/ROM
- Perangkat dan metode root (KernelSU/Next, Magisk, APatch)
- Langkah reproduksi yang jelas
- Log atau tangkapan layar bila ada

## Mengusulkan fitur

Gunakan template **Usulan Fitur**. Jelaskan masalah yang ingin diselesaikan, bukan hanya solusinya.

## Mengirim perubahan kode

1. Fork repo ini dan buat branch dari `main`.
2. Pastikan build lolos: `./gradlew :app:assembleDebug` (butuh JDK 17 dan Android SDK 35; inti Rust diambil dari commit yang dipin di workflow).
3. Ikuti gaya kode yang ada: Kotlin idiomatik, Compose Material 3, teks UI berbahasa Indonesia.
4. Fitur yang menyentuh root/partisi **wajib** punya dialog konfirmasi dan tidak boleh melewati daftar putih (whitelist) partisi yang aman.
5. Jangan pernah menanam kunci API, token, atau kredensial apa pun di kode — kunci pengguna hanya boleh disimpan lokal di perangkat.
6. Buka Pull Request dengan template yang tersedia; jelaskan perubahan dan cara mengujinya.

## Keamanan

Untuk celah keamanan, ikuti [SECURITY.md](SECURITY.md) — jangan buka issue publik.

## Lisensi

Dengan berkontribusi, kamu setuju kontribusimu dilisensikan di bawah [Lisensi MIT](LICENSE).
