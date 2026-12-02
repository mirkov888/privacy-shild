package com.mora.shield

/**
 * Mengubah keluaran shell mentah menjadi pesan kesalahan Bahasa Indonesia yang jelas
 * beserta saran pemulihan. Keluaran yang tidak dikenali dikembalikan apa adanya (dipotong).
 */
fun humanizeError(raw: String): String {
    val t = raw.trim()
    if (t.isEmpty()) return "Perintah gagal tanpa keterangan. Coba lagi."
    val low = t.lowercase()
    return when {
        "permission denied" in low || "operation not permitted" in low || "permission denial" in low ->
            "Akses ditolak. Pastikan akses root diberikan untuk Mora Shield."
        "timeout" in low || "timed out" in low ->
            "Perintah root kehabisan waktu. Coba lagi."
        "su tidak tersedia" in low || "su: not found" in low || "cannot run program \"su\"" in low ->
            "Root tidak tersedia. Pastikan perangkat sudah di-root dan akses root diizinkan."
        "no such file" in low || "not found" in low ->
            "Berkas atau perintah tidak ditemukan. Modul mungkin belum terpasang lengkap."
        "unknown package" in low ->
            "Aplikasi tidak ditemukan di perangkat."
        "read-only file system" in low ->
            "Sistem berkas hanya-baca. Partisi tidak bisa diubah dari sini."
        "no space left" in low ->
            "Penyimpanan penuh. Kosongkan ruang lalu coba lagi."
        "unknown operation" in low || "unknown command" in low ->
            "Perintah tidak dikenali perangkat/ROM ini."
        "invalid argument" in low ->
            "Argumen perintah tidak valid untuk perangkat ini."
        "connection refused" in low || "network is unreachable" in low || "no route to host" in low ->
            "Koneksi jaringan gagal. Periksa koneksi lalu coba lagi."
        "broken pipe" in low ->
            "Koneksi ke proses root terputus. Coba lagi."
        "input/output error" in low ->
            "Kesalahan baca/tulis pada penyimpanan."
        "resource busy" in low ->
            "Sumber daya sedang dipakai. Coba lagi sebentar."
        "syntax error" in low ->
            "Perintah tidak bisa dijalankan di shell perangkat ini."
        "securityexception" in low || "not allowed" in low ->
            "Operasi tidak diizinkan sistem."
        else -> t.take(160)
    }
}
