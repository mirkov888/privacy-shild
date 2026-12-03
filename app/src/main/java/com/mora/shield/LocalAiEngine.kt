package com.mora.shield

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import com.llamatik.library.platform.GenStream
import com.llamatik.library.platform.LlamaBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

// =====================================================
// Mesin AI lokal: llama.cpp via Llamatik (model GGUF
// di perangkat, 100% offline) + katalog model, unduh/
// impor, cek RAM, telemetri, dan riwayat chat persisten.
// =====================================================

data class LocalModel(
    val id: String, val name: String, val quant: String,
    val sizeBytes: Long, val url: String, val fileName: String, val note: String
)

object ModelCatalog {
    val MODELS = listOf(
        LocalModel(
            "smollm2-360m", "SmolLM2 360M Instruct", "Q4_K_M", 270_590_880L,
            "https://huggingface.co/bartowski/SmolLM2-360M-Instruct-GGUF/resolve/main/SmolLM2-360M-Instruct-Q4_K_M.gguf",
            "SmolLM2-360M-Instruct-Q4_K_M.gguf", "Paling ringan & cepat, kualitas dasar"
        ),
        LocalModel(
            "qwen25-05b", "Qwen2.5 0.5B Instruct", "Q4_K_M", 491_400_032L,
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf", "Rekomendasi awal — seimbang ukuran & kualitas"
        ),
        LocalModel(
            "llama32-1b", "Llama 3.2 1B Instruct", "Q4_K_M", 807_694_464L,
            "https://huggingface.co/bartowski/Llama-3.2-1B-Instruct-GGUF/resolve/main/Llama-3.2-1B-Instruct-Q4_K_M.gguf",
            "Llama-3.2-1B-Instruct-Q4_K_M.gguf", "Kualitas lebih baik, lebih lambat"
        ),
        LocalModel(
            "qwen25-15b", "Qwen2.5 1.5B Instruct", "Q4_K_M", 1_117_320_736L,
            "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "qwen2.5-1.5b-instruct-q4_k_m.gguf", "Bahasa Indonesia lebih baik, butuh RAM lega"
        ),
        LocalModel(
            "llama32-3b", "Llama 3.2 3B Instruct", "Q4_K_M", 2_019_377_696L,
            "https://huggingface.co/bartowski/Llama-3.2-3B-Instruct-GGUF/resolve/main/Llama-3.2-3B-Instruct-Q4_K_M.gguf",
            "Llama-3.2-3B-Instruct-Q4_K_M.gguf", "Terbaik di katalog — berat untuk HP ini"
        )
    )
}

object LocalModelStore {
    fun dir(ctx: Context): File = File(ctx.filesDir, "models").apply { mkdirs() }

    fun file(ctx: Context, fileName: String): File = File(dir(ctx), fileName)

    fun installed(ctx: Context): List<File> =
        dir(ctx).listFiles()?.filter { it.name.endsWith(".gguf") }?.sortedBy { it.name } ?: emptyList()

    /** RAM tersedia (byte) menurut ActivityManager. */
    fun availRam(ctx: Context): Long {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.availMem
    }

    fun totalRam(ctx: Context): Long {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.totalMem
    }

    /** Perkiraan kebutuhan RAM: bobot model (mmap, sebagian) + KV cache konteks. */
    fun ramNeeded(sizeBytes: Long, contextLength: Int): Long =
        (sizeBytes * 0.85).toLong() + contextLength * 256L * 1024 + 256L * 1024 * 1024

    fun fitsRam(ctx: Context, sizeBytes: Long, contextLength: Int): Boolean =
        ramNeeded(sizeBytes, contextLength) <= availRam(ctx)

    suspend fun download(model: LocalModel, dest: File, onProgress: (Long, Long) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val tmp = File(dest.parentFile, dest.name + ".part")
            var conn = URL(model.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000; conn.readTimeout = 120_000
            conn.setRequestProperty("User-Agent", "MoraShield/3.10")
            var redirects = 0
            while (conn.responseCode in 300..399 && redirects < 6) {
                val loc = conn.getHeaderField("Location") ?: break
                conn = URL(loc).openConnection() as HttpURLConnection
                conn.connectTimeout = 20_000; conn.readTimeout = 120_000
                redirects++
            }
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: model.sizeBytes
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n); done += n
                        onProgress(done, total)
                    }
                }
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) error("Gagal menyimpan berkas model")
            Unit
        }
    }

    suspend fun importFromUri(ctx: Context, uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val name = ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
                val idx = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (c.moveToFirst() && idx >= 0) c.getString(idx) else null
            } ?: "model-impor.gguf"
            val safe = name.substringAfterLast('/').ifBlank { "model-impor.gguf" }
            val dest = file(ctx, safe)
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { input.copyTo(it) }
            } ?: error("Tidak bisa membaca berkas")
            dest
        }
    }
}

/** Pembungkus LlamaBridge (Llamatik) untuk mode Lokal. */
object LocalEngine {
    @Volatile var loadedPath: String = ""
        private set

    val isLoaded: Boolean get() = loadedPath.isNotBlank()

    suspend fun load(path: String, p: GenParams): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (loadedPath == path) return@runCatching
            if (loadedPath.isNotBlank()) runCatching { LlamaBridge.shutdown() }
            LlamaBridge.updateGenerateParams(
                temperature = p.temperature,
                maxTokens = p.maxTokens,
                topP = p.topP,
                topK = p.topK,
                repeatPenalty = p.repeatPenalty,
                contextLength = p.contextLength,
                numThreads = p.numThreads,
                useMmap = true,
                flashAttention = false,
                batchSize = 512,
                gpuLayers = 0
            )
            val ok = LlamaBridge.initGenerateModel(path)
            if (!ok) error("Model gagal dimuat (berkas rusak atau RAM tidak cukup)")
            loadedPath = path
            Unit
        }
    }

    suspend fun unload() = withContext(Dispatchers.IO) {
        runCatching { LlamaBridge.shutdown() }
        loadedPath = ""
    }

    fun stop() = runCatching { LlamaBridge.nativeCancelGenerate() }

    fun applyParams(p: GenParams) = runCatching {
        LlamaBridge.updateGenerateParams(
            temperature = p.temperature, maxTokens = p.maxTokens, topP = p.topP, topK = p.topK,
            repeatPenalty = p.repeatPenalty, contextLength = p.contextLength, numThreads = p.numThreads,
            useMmap = true, flashAttention = false, batchSize = 512, gpuLayers = 0
        )
    }

    /** Streaming jawaban lokal. Riwayat dirender lewat template chat bawaan model bila ada. */
    fun stream(history: List<ChatTurn>, p: GenParams): Flow<String> = callbackFlow {
        if (!isLoaded) {
            trySend("Model lokal belum dimuat. Pilih dan muat model dulu.")
            close(); return@callbackFlow
        }
        applyParams(p)
        val messages = mutableListOf<Pair<String, String>>()
        if (p.systemPrompt.isNotBlank()) messages += "system" to p.systemPrompt
        history.forEach { messages += it.role to it.text }
        val rendered = runCatching { LlamaBridge.applyChatTemplate(messages, true) }.getOrNull()
        val cb = object : GenStream {
            override fun onDelta(text: String) { trySend(text) }
            override fun onComplete() { close() }
            override fun onError(message: String) { trySend("Gagal: $message"); close() }
        }
        runCatching {
            if (!rendered.isNullOrBlank()) {
                LlamaBridge.generateStream(rendered, cb)
            } else {
                val lastUser = history.lastOrNull { it.role == "user" }?.text ?: ""
                val context = history.dropLast(1).joinToString("\n") { (if (it.role == "user") "Pengguna: " else "Asisten: ") + it.text }
                LlamaBridge.generateStreamWithContext(p.systemPrompt, context, lastUser, cb)
            }
        }.onFailure { e -> trySend("Gagal: ${e.message ?: "mesin lokal error"}"); close() }
        awaitClose { }
    }.flowOn(Dispatchers.IO)

    /** RSS proses (KB) dari /proc/self/status, -1 bila gagal. */
    fun processRssKb(): Long = runCatching {
        File("/proc/self/status").readLines().firstOrNull { it.startsWith("VmRSS:") }
            ?.filter { it.isDigit() }?.toLongOrNull() ?: -1L
    }.getOrDefault(-1L)
}

// ---------- Riwayat chat persisten (per percakapan) ----------

data class Conversation(
    val id: Long, var title: String, val createdAt: Long,
    val messages: MutableList<ChatTurn> = mutableListOf()
)

object ChatHistoryStore {
    private const val PREFS = "mora_ai_history"
    private const val KEY = "conversations"

    fun load(ctx: Context): MutableList<Conversation> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return mutableListOf()
        return runCatching {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                val msgs = o.optJSONArray("messages") ?: JSONArray()
                Conversation(
                    o.optLong("id"), o.optString("title"), o.optLong("createdAt"),
                    MutableList(msgs.length()) { j ->
                        val m = msgs.getJSONObject(j)
                        ChatTurn(m.optString("role"), m.optString("text"))
                    }
                )
            }
        }.getOrDefault(mutableListOf())
    }

    fun save(ctx: Context, list: List<Conversation>) {
        val arr = JSONArray()
        list.take(50).forEach { c ->
            arr.put(JSONObject().apply {
                put("id", c.id); put("title", c.title); put("createdAt", c.createdAt)
                put("messages", JSONArray().apply {
                    c.messages.takeLast(200).forEach { m ->
                        put(JSONObject().put("role", m.role).put("text", m.text))
                    }
                })
            })
        }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
