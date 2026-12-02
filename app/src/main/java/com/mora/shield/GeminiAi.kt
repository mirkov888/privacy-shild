package com.mora.shield

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Klien Gemini API untuk fitur Asisten AI.
 *
 * Kunci API adalah milik pengguna sendiri: dimasukkan lewat layar Asisten AI dan
 * disimpan lokal di SharedPreferences perangkat. Kunci tidak pernah ditanam di
 * dalam APK dan tidak pernah dikirim ke mana pun selain endpoint resmi Google.
 */
object GeminiAi {
    private const val PREFS = "mora_ai"
    private const val KEY_API = "api_key"

    // Model yang terbukti bekerja untuk kunci gratis baru (sama seperti bot translate).
    private val MODELS = listOf("gemini-3.1-flash-lite", "gemini-flash-lite-latest")

    fun apiKey(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_API, "") ?: ""

    fun hasKey(ctx: Context): Boolean = apiKey(ctx).isNotBlank()

    fun saveApiKey(ctx: Context, key: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_API, key.trim()).apply()
    }

    fun clearApiKey(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_API).apply()
    }

    /** Satu giliran percakapan untuk mode chat. role: "user" atau "model". */
    data class Turn(val role: String, val text: String)

    /** Kirim daftar giliran ke Gemini; mencoba model berikutnya bila yang pertama gagal. */
    suspend fun generate(ctx: Context, turns: List<Turn>): Result<String> = withContext(Dispatchers.IO) {
        val key = apiKey(ctx)
        if (key.isBlank()) {
            return@withContext Result.failure<String>(IllegalStateException("Kunci API belum diisi."))
        }
        var lastError: Exception? = null
        for (model in MODELS) {
            try {
                return@withContext Result.success(callModel(model, key, turns))
            } catch (e: Exception) {
                lastError = e
            }
        }
        Result.failure(lastError ?: IOException("Permintaan gagal."))
    }

    private fun callModel(model: String, key: String, turns: List<Turn>): String {
        val body = JSONObject().apply {
            put("contents", JSONArray().apply {
                turns.forEach { t ->
                    put(JSONObject().apply {
                        put("role", t.role)
                        put("parts", JSONArray().put(JSONObject().put("text", t.text)))
                    })
                }
            })
        }
        val conn = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = 60_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("x-goog-api-key", key)
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
        if (code !in 200..299) throw IOException(httpErrorMessage(code, text))
        val candidates = JSONObject(text).optJSONArray("candidates")
        val parts = candidates?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val out = StringBuilder()
        if (parts != null) {
            for (i in 0 until parts.length()) {
                out.append(parts.optJSONObject(i)?.optString("text") ?: "")
            }
        }
        if (out.isBlank()) throw IOException("Respons kosong dari Gemini.")
        return out.toString().trim()
    }

    private fun httpErrorMessage(code: Int, body: String): String {
        val detail = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message") ?: ""
        }.getOrDefault("")
        return when (code) {
            400 -> "Permintaan ditolak (400). ${detail.ifBlank { "Periksa kunci API." }}"
            401, 403 -> "Kunci API tidak valid atau tidak diizinkan ($code)."
            404 -> "Model tidak tersedia untuk kunci ini (404)."
            429 -> "Kuota/rate limit tercapai (429). Coba lagi nanti."
            in 500..599 -> "Server Gemini bermasalah ($code). Coba lagi."
            else -> "Gagal ($code). $detail".trim()
        }
    }

    /** Tes cepat apakah kunci bekerja. */
    suspend fun testKey(ctx: Context): Result<String> =
        generate(ctx, listOf(Turn("user", "Balas hanya dengan kata: ok")))

    /**
     * Terjemahkan teks. Bila [targetLang] kosong: Indonesia -> Inggris,
     * bahasa lain -> Indonesia (sama seperti bot translate).
     */
    suspend fun translate(ctx: Context, text: String, targetLang: String): Result<String> {
        val prompt = if (targetLang.isBlank()) {
            "Terjemahkan teks berikut. Jika teks berbahasa Indonesia, terjemahkan ke Bahasa Inggris; " +
                "jika bukan, terjemahkan ke Bahasa Indonesia. Balas HANYA dengan hasil terjemahan, tanpa penjelasan.\n\n$text"
        } else {
            "Terjemahkan teks berikut ke bahasa $targetLang. Balas HANYA dengan hasil terjemahan, tanpa penjelasan.\n\n$text"
        }
        return generate(ctx, listOf(Turn("user", prompt)))
    }

    /** Jelaskan topik dengan bahasa sederhana dalam konteks privasi/keamanan Android. */
    suspend fun explain(ctx: Context, topic: String): Result<String> {
        val prompt = "Jelaskan hal berikut dengan Bahasa Indonesia yang sederhana dan jelas, " +
            "dalam konteks privasi dan keamanan Android. Maksimal 150 kata. " +
            "Sebutkan risiko dan saran praktis bila relevan.\n\n$topic"
        return generate(ctx, listOf(Turn("user", prompt)))
    }

    /** Chat multi-giliran; [history] berisi giliran sebelumnya (user/model bergantian). */
    suspend fun chat(ctx: Context, history: List<Turn>, message: String): Result<String> =
        generate(ctx, history + Turn("user", message))
}
