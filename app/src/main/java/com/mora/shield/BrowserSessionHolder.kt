package com.mora.shield

import android.webkit.WebView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.mozilla.geckoview.GeckoSession

// =====================================================
// Pemegang sesi Browser Privasi: WebView & GeckoSession
// dipertahankan selama aplikasi hidup, jadi keluar dari
// menu browser tidak menghapus sesi / tidak perlu login
// ulang. Sesi hanya dibersihkan lewat tombol Hapus data.
// =====================================================

object BrowserSessionHolder {
    // --- Mesin WebView ---
    var webView: WebView? = null
    var webUrlInput by mutableStateOf("https://duckduckgo.com")
    var webCurrentUrl by mutableStateOf("")
    var webProgress by mutableStateOf(0)
    var webBlocked by mutableStateOf(0)
    var webJsOn by mutableStateOf(true)
    var webDesktop by mutableStateOf(false)
    var webStatus by mutableStateOf("")
    var webSessionKey by mutableStateOf(0)

    fun resetWebView() {
        runCatching { webView?.destroy() }
        webView = null
        webUrlInput = "https://duckduckgo.com"
        webCurrentUrl = ""
        webProgress = 0
        webBlocked = 0
        webSessionKey++
    }

    // --- Mesin GeckoView ---
    var geckoSession: GeckoSession? = null
    var geckoUrlInput by mutableStateOf("https://duckduckgo.com")
    var geckoCurrentUrl by mutableStateOf("")
    var geckoProgress by mutableStateOf(0)
    var geckoCanBack by mutableStateOf(false)
    var geckoCanForward by mutableStateOf(false)
    var geckoStatus by mutableStateOf("")
    var geckoSessionKey by mutableStateOf(0)

    fun resetGecko() {
        runCatching { geckoSession?.close() }
        geckoSession = null
        geckoUrlInput = "https://duckduckgo.com"
        geckoCurrentUrl = ""
        geckoProgress = 0
        geckoCanBack = false
        geckoCanForward = false
        geckoSessionKey++
    }
}
