# Kebijakan Keamanan

## Melaporkan celah keamanan

Jika kamu menemukan celah keamanan di Mora Shield, **jangan** buka issue publik. Laporkan secara privat melalui fitur [GitHub Security Advisories](https://github.com/mirkov888/privacy-shild/security/advisories/new) di repo ini.

Sertakan:

- Deskripsi celah dan dampaknya
- Langkah reproduksi
- Versi Mora Shield, perangkat, dan ROM yang terdampak

Laporan akan ditinjau secepatnya dan perbaikan dirilis lewat build CI berikutnya.

## Cakupan

Mora Shield adalah aplikasi root: banyak fitur memang memerlukan akses root dan beroperasi pada level sistem (partisi, properti sistem, service init). Perilaku yang memerlukan root dan sudah dikonfirmasi pengguna melalui dialog konfirmasi bukan termasuk celah. Yang termasuk celah antara lain:

- Eksekusi perintah tanpa konfirmasi pengguna
- Kebocoran kunci API/token pengguna ke luar perangkat
- Jalur flash/partisi di luar daftar putih yang aman
- Bypass perlindungan aplikasi inti (Mora Shield sendiri dan aplikasi sistem kritis)

## Versi yang didukung

Hanya versi terbaru di branch `main` yang menerima perbaikan keamanan.
