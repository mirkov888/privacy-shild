package com.mora.shield

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

// =====================================================
// Mesin AI mode API: Gemini (native), OpenAI-compatible
// (OpenAI/OpenRouter/DeepSeek/dll.), dan Anthropic.
// Semua streaming (SSE). Kunci milik pengguna, disimpan
// lokal di SharedPreferences "mora_ai" — tidak pernah
// ditanam di APK.
// =====================================================

enum class AiProvider(val label: String) {
    GEMINI("Gemini"),
    OPENAI_COMPAT("OpenAI-compatible"),
    ANTHROPIC("Claude (Anthropic)")
}

data class GenParams(
    val temperature: Float = 0.7f,
    val topP: Float = 0.95f,
    val topK: Int = 40,
    val repeatPenalty: Float = 1.1f,
    val maxTokens: Int = 512,
    val systemPrompt: String = "Anda adalah asisten AI yang membantu. Jawab dalam bahasa yang sama dengan pertanyaan pengguna.",
    val contextLength: Int = 4096,
    val numThreads: Int = 4
)

data class ChatTurn(val role: String, val text: String) // role: "user" | "assistant"

object AiSettings {
    private const val PREFS = "mora_ai"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun provider(ctx: Context): AiProvider =
        runCatching { AiProvider.valueOf(prefs(ctx).getString("provider", "GEMINI") ?: "GEMINI") }.getOrDefault(AiProvider.GEMINI)

    fun setProvider(ctx: Context, p: AiProvider) = prefs(ctx).edit().putString("provider", p.name).apply()

    fun mode(ctx: Context): String = prefs(ctx).getString("mode", "API") ?: "API" // API | LOKAL
    fun setMode(ctx: Context, m: String) = prefs(ctx).edit().putString("mode", m).apply()

    fun apiKey(ctx: Context, p: AiProvider): String = when (p) {
        AiProvider.GEMINI -> GeminiAi.apiKey(ctx)
        AiProvider.OPENAI_COMPAT -> prefs(ctx).getString("key_openai", "") ?: ""
        AiProvider.ANTHROPIC -> prefs(ctx).getString("key_anthropic", "") ?: ""
    }

    fun setApiKey(ctx: Context, p: AiProvider, key: String) {
        when (p) {
            AiProvider.GEMINI -> GeminiAi.saveApiKey(ctx, key)
            AiProvider.OPENAI_COMPAT -> prefs(ctx).edit().putString("key_openai", key.trim()).apply()
            AiProvider.ANTHROPIC -> prefs(ctx).edit().putString("key_anthropic", key.trim()).apply()
        }
    }

    fun clearApiKey(ctx: Context, p: AiProvider) {
        when (p) {
            AiProvider.GEMINI -> GeminiAi.clearApiKey(ctx)
            AiProvider.OPENAI_COMPAT -> prefs(ctx).edit().remove("key_openai").apply()
            AiProvider.ANTHROPIC -> prefs(ctx).edit().remove("key_anthropic").apply()
        }
    }

    fun baseUrl(ctx: Context): String = prefs(ctx).getString("base_url", "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
    fun setBaseUrl(ctx: Context, v: String) = prefs(ctx).edit().putString("base_url", v.trim().trimEnd('/')).apply()

    fun modelName(ctx: Context, p: AiProvider): String = when (p) {
        AiProvider.GEMINI -> prefs(ctx).getString("model_gemini", "gemini-3.1-flash-lite") ?: "gemini-3.1-flash-lite"
        AiProvider.OPENAI_COMPAT -> prefs(ctx).getString("model_openai", "gpt-4o-mini") ?: "gpt-4o-mini"
        AiProvider.ANTHROPIC -> prefs(ctx).getString("model_anthropic", "claude-sonnet-4-5") ?: "claude-sonnet-4-5"
    }

    fun setModelName(ctx: Context, p: AiProvider, v: String) {
        val key = when (p) {
            AiProvider.GEMINI -> "model_gemini"
            AiProvider.OPENAI_COMPAT -> "model_openai"
            AiProvider.ANTHROPIC -> "model_anthropic"
        }
        prefs(ctx).edit().putString(key, v.trim()).apply()
    }

    fun params(ctx: Context): GenParams {
        val p = prefs(ctx)
        return GenParams(
            temperature = p.getFloat("p_temp", 0.7f),
            topP = p.getFloat("p_topp", 0.95f),
            topK = p.getInt("p_topk", 40),
            repeatPenalty = p.getFloat("p_repeat", 1.1f),
            maxTokens = p.getInt("p_max", 512),
            systemPrompt = p.getString("p_system", GenParams().systemPrompt) ?: GenParams().systemPrompt,
            contextLength = p.getInt("p_ctx", 4096),
            numThreads = p.getInt("p_threads", 4)
        )
    }

    fun saveParams(ctx: Context, g: GenParams) {
        prefs(ctx).edit()
            .putFloat("p_temp", g.temperature).putFloat("p_topp", g.topP).putInt("p_topk", g.topK)
            .putFloat("p_repeat", g.repeatPenalty).putInt("p_max", g.maxTokens)
            .putString("p_system", g.systemPrompt).putInt("p_ctx", g.contextLength).putInt("p_threads", g.numThreads)
            .apply()
    }

    fun localModelFile(ctx: Context): String = prefs(ctx).getString("local_model", "") ?: ""
    fun setLocalModelFile(ctx: Context, v: String) = prefs(ctx).edit().putString("local_model", v).apply()
}

/** Klien streaming untuk tiga penyedia API. Mengalirkan potongan teks jawaban. */
object ApiEngine {

    fun stream(ctx: Context, provider: AiProvider, history: List<ChatTurn>, params: GenParams): Flow<String> = callbackFlow {
        val key = AiSettings.apiKey(ctx, provider)
        if (key.isBlank()) {
            trySend("Kunci API ${provider.label} belum diisi. Isi di kartu Pengaturan API.")
            close(); return@callbackFlow
        }
        val model = AiSettings.modelName(ctx, provider)
        try {
            when (provider) {
                AiProvider.GEMINI -> streamGemini(model, key, history, params) { trySend(it) }
                AiProvider.OPENAI_COMPAT -> streamOpenAi(AiSettings.baseUrl(ctx), model, key, history, params) { trySend(it) }
                AiProvider.ANTHROPIC -> streamAnthropic(model, key, history, params) { trySend(it) }
            }
        } catch (e: Exception) {
            trySend("Gagal: ${e.message ?: "permintaan gagal"}")
        }
        close()
        awaitClose { }
    }.flowOn(Dispatchers.IO)

    private fun post(url: String, headers: Map<String, String>, body: String): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 15_000
        conn.readTimeout = 120_000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return conn
    }

    private fun readSse(conn: HttpURLConnection, onLine: (String) -> Unit) {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                onLine(line!!)
            }
        }
        if (code !in 200..299) throw IllegalStateException("HTTP $code")
    }

    private fun streamGemini(model: String, key: String, history: List<ChatTurn>, p: GenParams, emit: (String) -> Unit) {
        val body = JSONObject().apply {
            if (p.systemPrompt.isNotBlank()) {
                put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", p.systemPrompt))))
            }
            put("contents", JSONArray().apply {
                history.forEach { t ->
                    put(JSONObject().apply {
                        put("role", if (t.role == "user") "user" else "model")
                        put("parts", JSONArray().put(JSONObject().put("text", t.text)))
                    })
                }
            })
            put("generationConfig", JSONObject().apply {
                put("temperature", p.temperature.toDouble())
                put("topP", p.topP.toDouble())
                put("topK", p.topK)
                put("maxOutputTokens", p.maxTokens)
            })
        }
        val conn = post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:streamGenerateContent?alt=sse",
            mapOf("x-goog-api-key" to key), body.toString()
        )
        readSse(conn) { line ->
            if (line.startsWith("data:")) {
                val json = line.removePrefix("data:").trim()
                if (json.isNotEmpty() && json != "[DONE]") {
                    runCatching {
                        val parts = JSONObject(json).optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts")
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val t = parts.optJSONObject(i)?.optString("text").orEmpty()
                                if (t.isNotEmpty()) emit(t)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun streamOpenAi(base: String, model: String, key: String, history: List<ChatTurn>, p: GenParams, emit: (String) -> Unit) {
        val body = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("temperature", p.temperature.toDouble())
            put("top_p", p.topP.toDouble())
            put("max_tokens", p.maxTokens)
            put("messages", JSONArray().apply {
                if (p.systemPrompt.isNotBlank()) put(JSONObject().put("role", "system").put("content", p.systemPrompt))
                history.forEach { t -> put(JSONObject().put("role", t.role).put("content", t.text)) }
            })
        }
        val conn = post("$base/chat/completions", mapOf("Authorization" to "Bearer $key"), body.toString())
        readSse(conn) { line ->
            if (line.startsWith("data:")) {
                val json = line.removePrefix("data:").trim()
                if (json.isNotEmpty() && json != "[DONE]") {
                    runCatching {
                        val delta = JSONObject(json).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta")
                        val t = delta?.optString("content").orEmpty()
                        if (t.isNotEmpty()) emit(t)
                    }
                }
            }
        }
    }

    private fun streamAnthropic(model: String, key: String, history: List<ChatTurn>, p: GenParams, emit: (String) -> Unit) {
        val body = JSONObject().apply {
            put("model", model)
            put("stream", true)
            put("max_tokens", p.maxTokens)
            put("temperature", p.temperature.toDouble())
            put("top_p", p.topP.toDouble())
            put("top_k", p.topK)
            if (p.systemPrompt.isNotBlank()) put("system", p.systemPrompt)
            put("messages", JSONArray().apply {
                history.forEach { t -> put(JSONObject().put("role", t.role).put("content", t.text)) }
            })
        }
        val conn = post(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body.toString()
        )
        readSse(conn) { line ->
            if (line.startsWith("data:")) {
                val json = line.removePrefix("data:").trim()
                if (json.isNotEmpty()) {
                    runCatching {
                        val obj = JSONObject(json)
                        if (obj.optString("type") == "content_block_delta") {
                            val t = obj.optJSONObject("delta")?.optString("text").orEmpty()
                            if (t.isNotEmpty()) emit(t)
                        }
                    }
                }
            }
        }
    }
}
