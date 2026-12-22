# NOTICE

## DevShell (konsep)

Fitur **DevShell** di Mora Shield terinspirasi konsep DevShell yang
berlisensi GNU General Public License (GPL). Implementasi DevShell di
Mora Shield ditulis mandiri dan tidak menyalin kode sumber DevShell.
Atribusi konsep ini dicantumkan sebagai penghargaan kepada proyek
DevShell dan lisensi GPL-nya.

## Kali Linux / NetHunter (rootfs resmi)

Fitur **Kali NetHunter** di Mora Shield mengunduh rootfs Kali NetHunter
Generic arm64 resmi dari `kali.download` saat pengguna menekan install,
memverifikasi SHA256 dari `SHA256SUMS` resmi Kali, dan menjalankannya di
chroot. Mora Shield tidak membundel, mengubah, atau mendistribusikan ulang
rootfs tersebut. Kali Linux dan NetHunter adalah proyek/merek OffSec dan
tim Kali; paket di dalam rootfs tunduk pada lisensi masing-masing.
