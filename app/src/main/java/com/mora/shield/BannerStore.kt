package com.mora.shield

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.zip.ZipInputStream

object BannerStore {
    var selectedIndex by mutableIntStateOf(0)
        private set

    private fun directory(context: Context) = File(context.filesDir, "mora_banners").apply { mkdirs() }
    fun load(context: Context) {
        selectedIndex = context.getSharedPreferences("mora_banner", Context.MODE_PRIVATE).getInt("selected", 0)
    }
    fun select(context: Context, index: Int) {
        selectedIndex = index
        context.getSharedPreferences("mora_banner", Context.MODE_PRIVATE).edit().putInt("selected", index).apply()
    }
    fun files(context: Context): List<File> = directory(context).listFiles()
        ?.filter { it.isFile && it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
        ?.sortedBy { it.name } ?: emptyList()
    fun bitmap(context: Context): Bitmap? {
        if (selectedIndex <= 0) return null
        val file = files(context).getOrNull(selectedIndex - 1) ?: return null
        val mtime = file.lastModified()
        if (cachedPath == file.absolutePath && cachedMtime == mtime) return cachedBitmap
        val bmp = decodeSampled(file, 1080)
        cachedPath = file.absolutePath
        cachedMtime = mtime
        cachedBitmap = bmp
        return bmp
    }

    /** Decode gambar dengan inSampleSize agar lebar hasil tidak jauh melebihi [maxWidth]. */
    fun decodeSampled(file: File, maxWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxWidth) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    private var cachedPath: String? = null
    private var cachedMtime: Long = -1L
    private var cachedBitmap: Bitmap? = null
    fun importZip(context: Context, uri: Uri): Int {
        val dir = directory(context)
        // Ekstrak ke folder sementara dulu; banner lama hanya diganti setelah ZIP terbukti valid.
        val tmp = File(dir.parentFile, "mora_banners_tmp").apply { deleteRecursively(); mkdirs() }
        var count = 0
        var total = 0L
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                ZipInputStream(input).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        val name = entry.name.substringAfterLast('/')
                        val ext = name.substringAfterLast('.', "").lowercase()
                        if (!entry.isDirectory && ext in setOf("jpg", "jpeg", "png", "webp") &&
                            name.matches(Regex("[A-Za-z0-9._-]{1,120}"))) {
                            val target = File(tmp, "%02d_%s".format(count + 1, name))
                            var written = 0L
                            target.outputStream().use { out ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val n = zip.read(buffer)
                                    if (n < 0) break
                                    written += n
                                    total += n
                                    require(written <= 12L * 1024 * 1024 && total <= 48L * 1024 * 1024) {
                                        "Ukuran gambar ZIP terlalu besar"
                                    }
                                    out.write(buffer, 0, n)
                                }
                            }
                            count++
                        }
                        zip.closeEntry()
                    }
                }
            } ?: throw IllegalArgumentException("File ZIP tidak bisa dibuka")
            require(count > 0) { "ZIP tidak berisi gambar banner yang valid" }
            dir.listFiles()?.forEach { it.delete() }
            tmp.listFiles()?.forEach { it.renameTo(File(dir, it.name)) }
        } finally {
            tmp.deleteRecursively()
        }
        cachedPath = null
        cachedBitmap = null
        select(context, 0)
        return count
    }
}
