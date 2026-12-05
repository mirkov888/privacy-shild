package com.mora.shield

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

// =====================================================
// Daftar filter iklan/pelacak untuk Browser Privasi.
// Mengunduh EasyList + EasyPrivacy, mengambil aturan
// jaringan berbasis domain (||domain^), dan memblokir
// permintaan ke domain tersebut. Ini pendekatan setara
// pemblokir jaringan uBlock Origin (tanpa ekstensi).
// =====================================================

object FilterLists {
    private const val FILE_NAME = "filter_domains.txt"
    private const val META_NAME = "filter_meta.txt"
    private val SOURCES = listOf(
        "https://easylist.to/easylist/easylist.txt",
        "https://easylist.to/easylist/easyprivacy.txt"
    )

    @Volatile
    private var domains: Set<String> = emptySet()

    @Volatile
    var ruleCount: Int = 0
        private set

    @Volatile
    var lastUpdated: String = ""
        private set

    fun load(context: Context) {
        try {
            val f = File(context.filesDir, FILE_NAME)
            if (f.exists()) {
                val set = HashSet<String>()
                f.forEachLine { line -> if (line.isNotBlank()) set.add(line.trim()) }
                domains = set
                ruleCount = set.size
            }
            val m = File(context.filesDir, META_NAME)
            if (m.exists()) lastUpdated = m.readText().trim()
        } catch (_: Exception) {
        }
    }

    fun isBlocked(host: String?): Boolean {
        if (host.isNullOrBlank() || domains.isEmpty()) return false
        val h = host.lowercase()
        if (domains.contains(h)) return true
        // cek domain induk: a.b.example.com -> b.example.com -> example.com
        var idx = h.indexOf('.')
        while (idx >= 0 && idx < h.length - 1) {
            val parent = h.substring(idx + 1)
            if (domains.contains(parent)) return true
            idx = h.indexOf('.', idx + 1)
        }
        return false
    }

    /** Unduh & parse daftar filter. Kembalikan pesan hasil. Panggil dari thread latar. */
    fun update(context: Context): String {
        val set = HashSet<String>()
        var okSources = 0
        for (src in SOURCES) {
            try {
                val conn = URL(src).openConnection() as HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 60000
                conn.setRequestProperty("User-Agent", "MoraShield/1.0")
                conn.inputStream.bufferedReader().useLines { lines ->
                    for (raw in lines) {
                        val line = raw.trim()
                        if (!line.startsWith("||")) continue
                        // aturan: ||domain^...  (abaikan pengecualian @@ dan aturan dengan path/regex)
                        var d = line.substring(2)
                        val end = d.indexOfAny(charArrayOf('^', '/', '$', '*', ':'))
                        if (end >= 0) d = d.substring(0, end)
                        d = d.trim().lowercase()
                        if (d.contains('.') && d.all { it.isLetterOrDigit() || it == '.' || it == '-' }) {
                            set.add(d)
                        }
                    }
                }
                conn.disconnect()
                okSources++
            } catch (_: Exception) {
            }
        }
        if (okSources == 0 || set.isEmpty()) return "Gagal mengunduh daftar filter (periksa koneksi)."
        return try {
            File(context.filesDir, FILE_NAME).writeText(set.joinToString("\n"))
            val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
            File(context.filesDir, META_NAME).writeText(stamp)
            domains = set
            ruleCount = set.size
            lastUpdated = stamp
            "Daftar filter diperbarui: ${set.size} domain diblokir."
        } catch (e: Exception) {
            "Gagal menyimpan daftar filter: ${e.message}"
        }
    }
}
