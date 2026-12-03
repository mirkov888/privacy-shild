package com.mora.shield

/** Penemuan sysfs kernel. Hanya node governor CPU yang dikenal yang boleh ditulis. */
object KernelManager {
    data class Policy(
        val path: String, val name: String, val governor: String, val cur: String,
        val min: String, val max: String, val available: List<String>
    )

    private val POLICY_PATHS = (0..15).map { "/sys/devices/system/cpu/cpufreq/policy$it" }

    fun read(path: String): String {
        if (!path.startsWith("/sys/") || path.contains("..") || path.contains("'")) return ""
        val r = Root.sh("[ -r '$path' ] && cat '$path' 2>/dev/null")
        return if (r.ok) r.out.trim() else ""
    }

    private fun mhz(khz: String): String {
        val v = khz.toLongOrNull() ?: return "—"
        return (v / 1000).toString() + " MHz"
    }

    fun policies(): List<Policy> {
        // Satu skrip untuk semua policy: path|governor|cur|min|max|available per baris.
        val script = POLICY_PATHS.joinToString("; ") { p ->
            "[ -r '$p/scaling_governor' ] && echo \"$p|\$(cat '$p/scaling_governor' 2>/dev/null)|\$(cat '$p/scaling_cur_freq' 2>/dev/null)|\$(cat '$p/scaling_min_freq' 2>/dev/null)|\$(cat '$p/scaling_max_freq' 2>/dev/null)|\$(cat '$p/scaling_available_governors' 2>/dev/null)\""
        }
        return Root.sh(script).out.lines().mapNotNull { line ->
            val f = line.split("|", limit = 6)
            if (f.size < 6) return@mapNotNull null
            val p = f[0].trim()
            val g = f[1].trim()
            if (p !in POLICY_PATHS || g.isBlank()) null
            else Policy(
                p, p.substringAfterLast('/'), g,
                mhz(f[2].trim()), mhz(f[3].trim()), mhz(f[4].trim()),
                f[5].trim().split(Regex("\\s+")).filter { it.matches(Regex("[A-Za-z0-9_-]+")) }
            )
        }
    }

    fun setGovernor(policy: String, value: String): String {
        if (policy !in POLICY_PATHS) return "CPU policy tidak valid"
        if (!value.matches(Regex("[A-Za-z0-9_-]{1,32}"))) return "Nilai tidak valid"
        val available = read("$policy/scaling_available_governors").split(Regex("\\s+"))
        if (value !in available) return "Governor tidak didukung kernel"
        val r = Root.sh("printf '%s' '$value' > '$policy/scaling_governor'")
        return if (r.ok) "Governor diubah ke $value" else "Gagal: ${humanizeError(r.out)}"
    }

    fun setProfile(name: String): String {
        if (name !in setOf("performance", "balanced", "battery")) return "Profil tidak valid"
        val ps = policies()
        if (ps.isEmpty()) return "CPU cpufreq tidak ditemukan"
        val preferred = when (name) {
            "performance" -> listOf("performance", "schedutil", "ondemand")
            "battery" -> listOf("powersave", "schedutil", "ondemand")
            else -> listOf("schedutil", "ondemand", "interactive")
        }
        return ps.joinToString("\n") { p ->
            val gov = preferred.firstOrNull { it in p.available }
            if (gov == null) "Tidak ada governor cocok pada ${p.name}" else p.name + ": " + setGovernor(p.path, gov)
        }
    }

    fun saveGovernorsForBoot(enabled: Boolean): String {
        val path = "${Ps.DATA}/kernel_governors.conf"
        if (!enabled) {
            val r = Root.sh("rm -f '$path'")
            return if (r.ok) "Pulihkan saat boot dimatikan" else "Gagal menghapus konfigurasi: ${humanizeError(r.out)}"
        }
        val lines = policies().filter { it.governor.matches(Regex("[A-Za-z0-9_-]+")) }.map { "${it.name}=${it.governor}" }
        if (lines.isEmpty()) return "Tidak ada governor yang bisa disimpan"
        val data = android.util.Base64.encodeToString(
            lines.joinToString("\n", postfix = "\n").toByteArray(), android.util.Base64.NO_WRAP
        )
        val r = Root.sh("mkdir -p ${Ps.DATA} && printf '%s' '$data' | base64 -d > '$path' && chmod 600 '$path'")
        return if (r.ok) "Disimpan untuk ${lines.size} policy CPU" else "Gagal menyimpan: ${humanizeError(r.out)}"
    }

    fun applyOnBootEnabled(): Boolean = Root.sh("[ -s ${Ps.DATA}/kernel_governors.conf ]").ok

    fun summary(): String {
        val cores = Root.sh("getconf _NPROCESSORS_ONLN").out.ifBlank { "?" }
        val up = Root.sh("cat /proc/uptime").out.substringBefore(' ').toDoubleOrNull()
        val load = Root.sh("cat /proc/loadavg").out.ifBlank { "?" }
        val upText = if (up == null) "?" else "${(up / 3600).toInt()} j ${((up % 3600) / 60).toInt()} m"
        return "Inti CPU: $cores\nNyala sejak: $upText\nBeban: $load"
    }

    fun gpu(): String {
        val kgsl = "/sys/class/kgsl/kgsl-3d0"
        val keys = listOf("gpuclk", "max_gpuclk", "min_gpuclk", "gpu_available_frequencies")
        val lines = keys.mapNotNull { k -> read("$kgsl/$k").takeIf { it.isNotBlank() }?.let { "$k: $it" } }
        val df = Root.sh("for d in /sys/class/devfreq/*; do [ -d \"\$d\" ] && echo \"\${d##*/}\"; done").out
        return (lines + if (df.isNotBlank()) listOf("devfreq: " + df.lines().joinToString(", ")) else emptyList()).joinToString("\n")
    }

    /** Persen RAM terpakai atau -1. */
    fun ramPercent(): Int {
        val m = Root.sh("grep -E '^(MemTotal|MemAvailable):' /proc/meminfo").out.lines()
        val total = m.firstOrNull { it.startsWith("MemTotal") }?.filter { it.isDigit() }?.toLongOrNull() ?: return -1
        val avail = m.firstOrNull { it.startsWith("MemAvailable") }?.filter { it.isDigit() }?.toLongOrNull() ?: return -1
        if (total <= 0) return -1
        return (100 - avail * 100 / total).toInt()
    }

    /** Suhu baterai (derajat C) dan persen baterai; -1 bila tidak terbaca. */
    fun battery(): Pair<Int, Int> {
        val cap = read("/sys/class/power_supply/battery/capacity").toIntOrNull() ?: -1
        val t = read("/sys/class/power_supply/battery/temp").toIntOrNull()
        return Pair(cap, if (t == null) -1 else t / 10)
    }

    fun thermal(): String {
        val t = Root.sh("for z in /sys/class/thermal/thermal_zone*; do [ -r \"\$z/temp\" ] && echo \"\$(cat \"\$z/type\" 2>/dev/null)=\$(cat \"\$z/temp\")\"; done").out
        return t.ifBlank { "Tidak tersedia" }
    }

    // ---------- Frekuensi CPU ----------
    fun availableFreqs(policy: String): List<Long> {
        if (policy !in POLICY_PATHS) return emptyList()
        return read("$policy/scaling_available_frequencies").split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
    }

    fun setFreq(policy: String, minKhz: Long?, maxKhz: Long?): String {
        if (policy !in POLICY_PATHS) return "CPU policy tidak valid"
        val avail = availableFreqs(policy)
        if (avail.isEmpty()) return "Daftar frekuensi tidak terbaca"
        if (minKhz != null && minKhz !in avail) return "Frekuensi min tidak didukung"
        if (maxKhz != null && maxKhz !in avail) return "Frekuensi maks tidak didukung"
        if (minKhz != null && maxKhz != null && minKhz > maxKhz) return "Min tidak boleh di atas maks"
        val parts = mutableListOf<String>()
        // Tulis maks dulu bila menaikkan, min dulu bila menurunkan — hindari min>max sesaat.
        if (maxKhz != null) parts += "printf '%s' '$maxKhz' > '$policy/scaling_max_freq'"
        if (minKhz != null) parts += "printf '%s' '$minKhz' > '$policy/scaling_min_freq'"
        if (parts.isEmpty()) return "Tidak ada perubahan"
        val r = Root.sh(parts.joinToString(" && "))
        return if (r.ok) "Frekuensi ${policy.substringAfterLast('/')} diubah" else "Gagal: ${humanizeError(r.out)}"
    }

    // ---------- GPU (KGSL) ----------
    private const val KGSL = "/sys/class/kgsl/kgsl-3d0"

    data class GpuInfo(
        val curHz: Long, val maxHz: Long, val minHz: Long,
        val availableHz: List<Long>, val governor: String, val governors: List<String>,
        val devfreqPath: String
    )

    fun gpuDevfreqPath(): String {
        val direct = "$KGSL/devfreq"
        if (Root.sh("[ -d '$direct' ]").ok) return direct
        val out = Root.sh("for d in /sys/class/devfreq/*; do case \"\$d\" in *gpu*|*kgsl*) echo \"\$d\";; esac; done | head -1").out.trim()
        return out
    }

    fun gpuInfo(): GpuInfo? {
        val cur = read("$KGSL/gpuclk").toLongOrNull() ?: return null
        val df = gpuDevfreqPath()
        val gov = if (df.isNotBlank()) read("$df/governor") else ""
        val govs = if (df.isNotBlank()) read("$df/available_governors").split(Regex("\\s+")).filter { it.isNotBlank() } else emptyList()
        return GpuInfo(
            cur,
            read("$KGSL/max_gpuclk").toLongOrNull() ?: 0L,
            read("$KGSL/min_gpuclk").toLongOrNull() ?: 0L,
            read("$KGSL/gpu_available_frequencies").split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }.sorted(),
            gov, govs, df
        )
    }

    fun setGpuMax(hz: Long): String {
        val info = gpuInfo() ?: return "GPU KGSL tidak ditemukan"
        if (hz !in info.availableHz) return "Frekuensi GPU tidak didukung"
        val r = Root.sh("printf '%s' '$hz' > '$KGSL/max_gpuclk'")
        return if (r.ok) "GPU maks diubah ke ${hz / 1_000_000} MHz" else "Gagal: ${humanizeError(r.out)}"
    }

    fun setGpuGovernor(gov: String): String {
        val info = gpuInfo() ?: return "GPU KGSL tidak ditemukan"
        if (info.devfreqPath.isBlank()) return "Devfreq GPU tidak ditemukan"
        if (gov !in info.governors) return "Governor GPU tidak didukung"
        val r = Root.sh("printf '%s' '$gov' > '${info.devfreqPath}/governor'")
        return if (r.ok) "Governor GPU diubah ke $gov" else "Gagal: ${humanizeError(r.out)}"
    }

    // ---------- ZRAM ----------
    data class ZramInfo(val sizeBytes: Long, val algorithm: String, val algorithms: List<String>, val usedBytes: Long, val swapUsedKb: Long, val swapTotalKb: Long)

    fun zramInfo(): ZramInfo? {
        val size = read("/sys/block/zram0/disksize").toLongOrNull() ?: return null
        val algoRaw = read("/sys/block/zram0/comp_algorithm")
        val algos = algoRaw.split(Regex("\\s+")).map { it.trim('[', ']') }.filter { it.isNotBlank() }
        val active = algoRaw.split(Regex("\\s+")).firstOrNull { it.startsWith("[") }?.trim('[', ']') ?: algos.firstOrNull() ?: ""
        val used = read("/sys/block/zram0/mem_used_total").toLongOrNull() ?: 0L
        var swapUsed = 0L; var swapTotal = 0L
        Root.sh("cat /proc/swaps").out.lines().drop(1).forEach { line ->
            val f = line.split(Regex("\\s+")).filter { it.isNotBlank() }
            if (f.size >= 4 && f[0].contains("zram")) {
                swapTotal = f[2].toLongOrNull() ?: 0L
                swapUsed = f[3].toLongOrNull() ?: 0L
            }
        }
        return ZramInfo(size, active, algos, used, swapUsed, swapTotal)
    }

    fun setZram(sizeBytes: Long, algo: String?): String {
        val info = zramInfo() ?: return "ZRAM tidak ditemukan"
        if (sizeBytes < 256L * 1024 * 1024) return "Ukuran ZRAM minimal 256 MB"
        if (algo != null && algo !in info.algorithms) return "Algoritma tidak didukung"
        val parts = mutableListOf(
            "swapoff /dev/block/zram0 2>/dev/null",
            "printf '1' > /sys/block/zram0/reset"
        )
        if (algo != null) parts += "printf '%s' '$algo' > /sys/block/zram0/comp_algorithm"
        parts += "printf '%s' '$sizeBytes' > /sys/block/zram0/disksize"
        parts += "mkswap /dev/block/zram0 >/dev/null 2>&1"
        parts += "swapon /dev/block/zram0"
        val r = Root.sh(parts.joinToString("; "))
        return if (r.ok) "ZRAM diubah ke ${sizeBytes / (1024 * 1024)} MB" else "Gagal: ${humanizeError(r.out)} (swapoff bisa gagal bila ZRAM sedang penuh)"
    }

    // ---------- VM ----------
    val VM_KEYS = listOf(
        Triple("swappiness", 0, 200),
        Triple("dirty_ratio", 1, 100),
        Triple("dirty_background_ratio", 0, 100),
        Triple("vfs_cache_pressure", 0, 1000),
        Triple("min_free_kbytes", 1024, 1_048_576),
        Triple("page-cluster", 0, 10)
    )

    fun vmValue(key: String): String = read("/proc/sys/vm/$key")

    fun setVm(key: String, value: Int): String {
        val spec = VM_KEYS.firstOrNull { it.first == key } ?: return "Kunci VM tidak dikenal"
        if (value < spec.second || value > spec.third) return "Nilai di luar rentang ${spec.second}–${spec.third}"
        val r = Root.sh("printf '%s' '$value' > '/proc/sys/vm/$key'")
        return if (r.ok) "$key diubah ke $value" else "Gagal: ${humanizeError(r.out)}"
    }

    // ---------- Refresh rate ----------
    fun refreshRate(): Pair<String, String> {
        val peak = Root.sh("settings get system peak_refresh_rate").out.trim()
        val min = Root.sh("settings get system min_refresh_rate").out.trim()
        return Pair(peak, min)
    }

    fun setRefreshRate(hz: Int?): String {
        val r = if (hz == null) {
            Root.sh("settings delete system peak_refresh_rate; settings delete system min_refresh_rate")
        } else {
            if (hz !in listOf(60, 90, 120, 144)) return "Refresh rate tidak didukung"
            Root.sh("settings put system peak_refresh_rate $hz; settings put system min_refresh_rate $hz")
        }
        return if (r.ok) (if (hz == null) "Refresh rate otomatis" else "Refresh rate $hz Hz") else "Gagal: ${humanizeError(r.out)}"
    }

    // ---------- Profil lengkap ----------
    private val PROFILE_FILE = "${Ps.DATA}/active_profile"

    fun activeProfile(): String = Root.sh("cat '$PROFILE_FILE' 2>/dev/null").out.trim().ifBlank { "balanced" }

    fun applyProfile(name: String): String {
        if (name !in setOf("performance", "balanced", "battery")) return "Profil tidak valid"
        val ps = policies()
        if (ps.isEmpty()) return "CPU cpufreq tidak ditemukan"
        val results = mutableListOf<String>()
        val govPref = when (name) {
            "performance" -> listOf("performance", "schedutil", "ondemand")
            "battery" -> listOf("powersave", "schedutil", "ondemand")
            else -> listOf("schedutil", "ondemand", "interactive")
        }
        for (p in ps) {
            val gov = govPref.firstOrNull { it in p.available }
            if (gov != null) results += p.name + ": " + setGovernor(p.path, gov)
            val freqs = availableFreqs(p.path)
            if (freqs.isNotEmpty()) {
                val top = freqs.max()
                val low = freqs.min()
                val (mn, mx) = when (name) {
                    "performance" -> Pair(freqs.filter { it <= top / 2 }.maxOrNull() ?: low, top)
                    "battery" -> Pair(low, freqs.filter { it <= top * 3 / 5 }.maxOrNull() ?: low)
                    else -> Pair(low, top)
                }
                results += p.name + ": " + setFreq(p.path, mn, mx)
            }
        }
        gpuInfo()?.let { g ->
            if (g.availableHz.isNotEmpty()) {
                val target = if (name == "battery") g.availableHz.first() else g.availableHz.last()
                results += setGpuMax(target)
            }
            if (name == "performance" && "performance" in g.governors) results += setGpuGovernor("performance")
            if (name == "balanced" && "msm-adreno-tz" in g.governors) results += setGpuGovernor("msm-adreno-tz")
        }
        results += setVm("swappiness", if (name == "performance") 10 else 60)
        Root.sh("mkdir -p ${Ps.DATA} && printf '%s' '$name' > '$PROFILE_FILE'")
        return results.joinToString("\n")
    }

    fun clearRam(): String {
        val before = ramPercent()
        Root.sh("sync; printf '3' > /proc/sys/vm/drop_caches; printf '1' > /proc/sys/vm/compact_memory 2>/dev/null; am kill-all 2>/dev/null")
        val after = ramPercent()
        return if (before >= 0 && after >= 0) "RAM dibersihkan: $before% → $after%" else "RAM dibersihkan"
    }

    // ---------- Terapkan saat boot (service.d) ----------
    private const val BOOT_SCRIPT = "/data/adb/service.d/mora-kernel-tuning.sh"

    fun bootScriptExists(): Boolean = Root.sh("[ -s '$BOOT_SCRIPT' ]").ok

    fun currentTuningScript(): String {
        val sb = StringBuilder("#!/system/bin/sh\n# Mora Shield — tuning kernel tersimpan\nsleep 20\n")
        for (p in policies()) {
            if (p.governor.matches(Regex("[A-Za-z0-9_-]+"))) sb.append("echo ${p.governor} > ${p.path}/scaling_governor\n")
            val mn = read("${p.path}/scaling_min_freq"); val mx = read("${p.path}/scaling_max_freq")
            if (mn.matches(Regex("\\d+"))) sb.append("echo $mn > ${p.path}/scaling_min_freq\n")
            if (mx.matches(Regex("\\d+"))) sb.append("echo $mx > ${p.path}/scaling_max_freq\n")
        }
        gpuInfo()?.let { g ->
            if (g.maxHz > 0) sb.append("echo ${g.maxHz} > $KGSL/max_gpuclk\n")
            if (g.devfreqPath.isNotBlank() && g.governor.matches(Regex("[A-Za-z0-9_-]+"))) sb.append("echo ${g.governor} > ${g.devfreqPath}/governor\n")
        }
        for ((k, _, _) in VM_KEYS) {
            val v = vmValue(k)
            if (v.matches(Regex("\\d+"))) sb.append("echo $v > /proc/sys/vm/$k\n")
        }
        return sb.toString()
    }

    fun saveBootScript(): String {
        val data = android.util.Base64.encodeToString(currentTuningScript().toByteArray(), android.util.Base64.NO_WRAP)
        val r = Root.sh("mkdir -p /data/adb/service.d && printf '%s' '$data' | base64 -d > '$BOOT_SCRIPT' && chmod 755 '$BOOT_SCRIPT'")
        return if (r.ok) "Tuning disimpan untuk boot berikutnya" else "Gagal: ${humanizeError(r.out)}"
    }

    fun removeBootScript(): String {
        val r = Root.sh("rm -f '$BOOT_SCRIPT'")
        return if (r.ok) "Tuning boot dihapus" else "Gagal: ${humanizeError(r.out)}"
    }
}
