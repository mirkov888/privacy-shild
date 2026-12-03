package com.mora.shield

import org.json.JSONObject

/**
 * Jembatan ke modul Mora Audio Suite (script ctl yang sama dengan WebUI modul
 * dan aplikasi Mora Audio lama). Semua perintah lewat root [Root.sh].
 */
object MoraAudioCtl {

    /** Mencari direktori modul di Magisk, KernelSU, dan APatch. */
    const val FIND =
        "for d in /data/adb/modules/mora_audio_suite /data/adb/ksu/modules/mora_audio_suite /data/adb/ap/modules/mora_audio_suite; do " +
            "[ -d \"\$d\" ] && break; done; " +
            "[ -n \"\$d\" ] && [ -d \"\$d\" ] || { echo '{\"status\":\"error\",\"message\":\"module not found\"}'; exit 3; }; "

    private val SCRIPT_RE = Regex("[A-Za-z0-9_.-]+\\.sh")
    private val ARGS_RE = Regex("[A-Za-z0-9_. /-]*")

    /** Jalankan script yang dikenal di dalam modul; argumen sengaja dibatasi. */
    fun module(script: String, args: String = ""): Root.Result {
        if (!SCRIPT_RE.matches(script)) return Root.Result(2, "invalid module script")
        if (!ARGS_RE.matches(args)) return Root.Result(2, "invalid module arguments")
        return Root.sh(FIND + "sh \"\$d/$script\" " + args)
    }

    /** Ambil baris JSON terakhir dari output script. */
    fun lastJson(out: String): JSONObject? {
        var line: String? = null
        for (l in out.split("\n")) if (l.trim().startsWith("{")) line = l.trim()
        return try {
            JSONObject(line ?: out)
        } catch (e: Exception) {
            null
        }
    }

    fun success(r: Root.Result): Boolean = r.ok && r.out.lowercase().contains("success")

    /** Kirim konfigurasi: kunci BB_* ke bass_ctl.sh, sisanya ke mora_cfg.sh. */
    fun sendConfig(key: String, value: String): Boolean {
        val r = if (key.startsWith("BB_")) {
            module("bass_ctl.sh", "set $key $value")
        } else {
            module("mora_cfg.sh", "set $key $value")
        }
        return success(r)
    }

    val MODES = listOf("audiophile", "movie", "power_saver")
    val MODE_TITLES = listOf("Musik", "Film", "Hemat")
    val MODE_DESC = listOf(
        "Hi-Res jernih untuk musik dan DAC/IEM.",
        "Dialog jelas dan ruang suara lebih luas.",
        "Efek ringan, hemat baterai."
    )
    val ROUTES = listOf("speaker", "wired", "bt", "usb")
    val ROUTE_TITLES = listOf("Speaker internal", "Jack 3,5 mm", "Bluetooth", "USB DAC")
    val USB_PERIODS = listOf("auto", "1000", "2000", "2250", "3000", "5000", "10000")
    val BT_CODECS = listOf("auto", "ldac", "aptx_hd", "aptx", "aac", "sbc")
    val BT_CODEC_LABELS = listOf("Otomatis", "LDAC", "aptX HD", "aptX", "AAC", "SBC")
    val BT_QUALS = listOf("auto", "990", "660", "330")
    val BT_QUAL_LABELS = listOf("Kualitas: otomatis", "LDAC 990 kbps", "LDAC 660 kbps", "LDAC 330 kbps")

    /** Kontrol yang terikat ke field JSON status dan kunci konfigurasi modul. */
    data class Ctl(val field: String, val key: String, val label: String, val min: Int, val step: Int, val unit: String)

    // AutoEQ starter corrections (Harman-ish), 10-band at 31/62/125/250/500/1k/2k/4k/8k/16k Hz.
    // name, preamp dB, then 10 band values. Same dataset as the module WebUI.
    val AUTOEQ: List<Triple<String, String, String>> = listOf(
        Triple("Moondrop Aria", "-3", "1.5 1 0.5 0 0 0.5 1 1.5 2 2.5"),
        Triple("Moondrop Chu II", "-4", "-2 -2.5 -2 -1 0 0.5 1 1 0.5 1"),
        Triple("Moondrop May", "-3", "-1 -1 -0.5 0 0 0 0.5 1 1 1.5"),
        Triple("Truthear Hexa", "-3", "2 1.5 0.5 0 0 0 0.5 0.5 1 1.5"),
        Triple("Truthear Zero (Red)", "-4", "-3 -3.5 -2.5 -1 0 0.5 1 1.5 1.5 2"),
        Triple("Truthear Nova", "-3", "-1 -1 -0.5 0 0 0 0.5 1 1.5 2"),
        Triple("7Hz Salnotes Zero", "-4", "1 0.5 0 0 -0.5 -1 -1.5 -2 -1 0"),
        Triple("7Hz Timeless", "-3", "1.5 1 0 0 0 0 0.5 1 1 1"),
        Triple("Tangzu Wan'er", "-3", "-0.5 -0.5 0 0 0 0.5 1 1.5 2 2"),
        Triple("Tangzu Nezha", "-3", "-1 -1 -0.5 0 0 0 0.5 0.5 1 1.5"),
        Triple("KZ ZSN Pro X", "-5", "-3 -3 -2 -1 0 -0.5 -2 -3 -2 -1"),
        Triple("KZ EDX Pro", "-5", "-2 -2 -1 0 0 -0.5 -1.5 -2.5 -2 -1"),
        Triple("CCA CRA", "-4", "0 -0.5 -0.5 0 0 -0.5 -1.5 -2.5 -2 -0.5"),
        Triple("CCA Trio", "-3", "-1 -1 -0.5 0 0 0 0.5 0.5 0.5 1"),
        Triple("Simgot EW200", "-4", "0.5 0 0 0 -0.5 -1 -1.5 -2 -1.5 -0.5"),
        Triple("Kiwi Ears Cadenza", "-3", "-1 -1 -0.5 0 0 0 0.5 1 1 1.5"),
        Triple("Final E500", "-3", "1 0.5 0 0 0 0.5 1 1 0.5 1"),
        Triple("Sony MDR-EX15", "-4", "-2 -2 -1 0 0 0.5 1 1.5 2 2"),
        Triple("Sony WH-1000XM4", "-5", "-3 -3.5 -3 -2 -0.5 0.5 1.5 2 2.5 3"),
        Triple("Sony WH-1000XM5", "-4", "-2 -2.5 -2 -1 0 0.5 1 1.5 2 2.5"),
        Triple("Sennheiser HD600", "-4", "4 3 1.5 0.5 0 -0.5 -1.5 -0.5 1 2"),
        Triple("Sennheiser HD650", "-4", "3.5 2.5 1 0 0 0 -0.5 0.5 1.5 2"),
        Triple("Beyerdynamic DT770 Pro", "-5", "-1 -1.5 -1 0 0.5 1 0.5 -1 -3 -2"),
        Triple("Audio-Technica ATH-M50x", "-4", "-1 -1.5 -1 0 0 0 0.5 -0.5 -1.5 -1"),
        Triple("AirPods Pro 2", "-3", "-0.5 -0.5 0 0 0 0 0.5 0.5 1 1.5"),
        Triple("Samsung Galaxy Buds2 Pro", "-3", "-1 -1 -0.5 0 0 0 0.5 0.5 1 1.5"),
        Triple("Sony WF-1000XM5", "-4", "-2 -2 -1.5 -0.5 0 0.5 1 1.5 2 2"),
        Triple("Soundcore Liberty 4 NC", "-4", "-2.5 -2.5 -1.5 -0.5 0 0.5 1 1.5 1.5 2")
    )

    /** Interpolasi 10 band ke 20 band (sama seperti aplikasi Mora Audio lama). */
    fun interp20(ten: String): String {
        val p = ten.trim().split(Regex("\\s+"))
        val v = DoubleArray(10)
        for (i in 0 until 10) {
            if (i < p.size) v[i] = p[i].toDoubleOrNull() ?: 0.0
        }
        val sb = StringBuilder()
        for (i in 0 until 20) {
            val pos = i * 9.0 / 19.0
            val a = kotlin.math.floor(pos).toInt()
            val b = minOf(9, a + 1)
            val f = pos - a
            val value = Math.round((v[a] * (1 - f) + v[b] * f) * 10.0) / 10.0
            if (i > 0) sb.append(' ')
            sb.append(if (value == kotlin.math.floor(value)) value.toInt().toString() else value.toString())
        }
        return sb.toString()
    }

    fun reasonText(reason: String): String = when (reason) {
        "not_mounted" -> "Root manager tidak me-mount file module. Tekan Perbaiki driver."
        "ignore_effects" -> "Properti ro.audio.ignore_effects mematikan efek. Tekan Perbaiki driver."
        "not_registered" -> "ROM belum memuat konfigurasi ViPER. Tekan Perbaiki driver."
        "no_module_lib" -> "Library ViPER tidak ada. Flash ulang module."
        "no_audioserver" -> "audioserver tidak berjalan. Reboot."
        "not_loaded" -> "Terdaftar tetapi belum dimuat. Tekan Perbaiki driver, lalu putar audio."
        else -> ""
    }
}
