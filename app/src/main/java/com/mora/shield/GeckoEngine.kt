package com.mora.shield

import android.content.Context
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoResult
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings
import org.mozilla.geckoview.WebExtension
import org.mozilla.geckoview.WebExtensionController

// =====================================================
// Mesin GeckoView (Firefox) untuk Browser Privasi.
// Satu GeckoRuntime dipakai bersama (singleton); sesi
// dibuat per tampilan. Ekstensi dipasang dari AMO resmi.
// =====================================================

object GeckoEngine {
    @Volatile
    private var runtime: GeckoRuntime? = null

    fun runtime(context: Context): GeckoRuntime {
        runtime?.let { return it }
        synchronized(this) {
            runtime?.let { return it }
            val settings = GeckoRuntimeSettings.Builder()
                .aboutConfigEnabled(true)
                .build()
            val rt = GeckoRuntime.create(context.applicationContext, settings)
            // Samakan dengan Firefox Android: izinkan proses ekstensi terpisah
            // agar ekstensi seperti uBlock Origin berjalan penuh.
            runCatching { rt.webExtensionController.enableExtensionProcessSpawning() }
            rt.webExtensionController.setPromptDelegate(object : WebExtensionController.PromptDelegate {
                override fun onInstallPromptRequest(
                    extension: WebExtension,
                    permissions: Array<out String>,
                    origins: Array<out String>
                ): GeckoResult<WebExtension.PermissionPromptResponse> {
                    // Pengguna mengetuk tombol pasang pada daftar kurasi AMO resmi;
                    // izinkan pemasangan + izinkan di mode privat.
                    return GeckoResult.fromValue(WebExtension.PermissionPromptResponse(true, true))
                }

                override fun onUpdatePrompt(
                    installedExtension: WebExtension,
                    updatedExtension: WebExtension,
                    permissions: Array<out String>,
                    origins: Array<out String>
                ): GeckoResult<AllowOrDeny> = GeckoResult.fromValue(AllowOrDeny.ALLOW)

                override fun onOptionalPrompt(
                    extension: WebExtension,
                    permissions: Array<out String>,
                    origins: Array<out String>
                ): GeckoResult<AllowOrDeny> = GeckoResult.fromValue(AllowOrDeny.ALLOW)
            })
            runtime = rt
            return rt
        }
    }
}

data class CuratedExtension(val name: String, val desc: String, val url: String)

val CURATED_EXTENSIONS = listOf(
    CuratedExtension(
        "uBlock Origin",
        "Pemblokir iklan & pelacak paling populer",
        "https://addons.mozilla.org/firefox/downloads/latest/ublock-origin/latest.xpi"
    ),
    CuratedExtension(
        "Privacy Badger",
        "Memblokir pelacak tak terlihat (EFF)",
        "https://addons.mozilla.org/firefox/downloads/latest/privacy-badger17/latest.xpi"
    ),
    CuratedExtension(
        "Decentraleyes",
        "Mencegah pelacakan lewat CDN populer",
        "https://addons.mozilla.org/firefox/downloads/latest/decentraleyes/latest.xpi"
    ),
    CuratedExtension(
        "ClearURLs",
        "Membersihkan parameter pelacak dari URL",
        "https://addons.mozilla.org/firefox/downloads/latest/clearurls/latest.xpi"
    ),
    CuratedExtension(
        "NoScript",
        "Kontrol JavaScript per situs (lanjutan)",
        "https://addons.mozilla.org/firefox/downloads/latest/noscript/latest.xpi"
    )
)
