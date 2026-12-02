package com.mora.shield

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.util.Base64

/** Jembatan ke mesin modul Mora Privacy Shield (ps.sh). */
object Ps {
    const val MOD = "/data/adb/modules/privacy_shield"
    const val DATA = "/data/adb/privacyshield"

    private val SAFE = Regex("^[A-Za-z0-9._]+$")

    fun safe(s: String): Boolean = SAFE.matches(s)

    fun run(args: String): Root.Result = Root.sh("sh $MOD/bin/ps.sh $args")

    fun installed(): Boolean = Root.sh("[ -f $MOD/bin/ps.sh ] && echo yes").out.contains("yes")

    fun version(): String {
        val r = Root.sh("sed -n 's/^version=//p' $MOD/module.prop")
        return if (r.ok) r.out else "?"
    }

    fun status(): Map<String, String> {
        val r = run("status")
        val m = HashMap<String, String>()
        for (line in r.out.lines()) {
            val i = line.indexOf('=')
            if (i > 0) m[line.substring(0, i)] = line.substring(i + 1)
        }
        return m
    }

    fun set(key: String, value: String, pin: String = ""): Root.Result {
        if (!safe(key) || !Regex("^[A-Za-z0-9._,:/-]*$").matches(value)) return Root.Result(2, "nilai tidak valid")
        val v = if (value.isEmpty()) "\"\"" else value
        if (pin.isNotEmpty() && !Regex("^[0-9]{1,16}$").matches(pin)) return Root.Result(2, "PIN tidak valid")
        val r = Root.sh("sh $MOD/bin/ps.sh set $key $v" + (if (pin.isEmpty()) "" else " $pin"))
        if (!r.ok) return r
        Root.sh("sh $MOD/bin/ps.sh apply")
        return r
    }

    /**
     * Memulihkan konfigurasi dari teks cadangan (format key=value per baris).
     * [parseSummary] true: baris RESTORE| diterjemahkan jadi kalimat; false: baris mentah ditampilkan.
     */
    fun restoreConfig(ctx: Context, text: String, title: String, invalidMessage: String, parseSummary: Boolean, failTake: Int) {
        val okLine = Regex("^(#.*|[A-Za-z0-9_]+=[A-Za-z0-9._,:/-]*)?$")
        if (!text.lines().all { okLine.matches(it.trimEnd('\r')) }) { Store.message = invalidMessage; return }
        val b64 = Base64.encodeToString(text.replace("\r", "").toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val r = Root.sh("mkdir -p $DATA && printf '%s' '$b64' | base64 -d > $DATA/restore.in && sh $MOD/bin/ps.sh restore")
        Store.showText(title, if (r.ok) {
            val line = r.out.lines().firstOrNull { it.startsWith("RESTORE|") }
            when {
                line == null -> r.out
                parseSummary -> {
                    val p = line.split("|"); "${p.getOrNull(1)} pengaturan dipulihkan, ${p.getOrNull(2)} gagal, ${p.getOrNull(3)} dilewati (PIN, persetujuan hapus data, perlindungan terkunci, dan mode uji tidak ikut dipulihkan)."
                }
                else -> line
            }
        } else "Gagal: " + r.out.take(failTake))
        Store.refresh(ctx)
    }

    /** Versi modul sebagai angka mayor, mis. "v3.0.0" -> 3. Mengembalikan 0 bila tidak terbaca. */
    fun major(ver: String): Int {
        val m = Regex("(\\d+)").find(ver) ?: return 0
        return m.value.toIntOrNull() ?: 0
    }

    data class Ev(val ts: Long, val type: String, val pkg: String, val detail: String)

    fun parseEv(line: String): Ev? {
        val p = line.trim().split("|", limit = 4)
        if (p.size < 4) return null
        val ts = p[0].toLongOrNull() ?: return null
        return Ev(ts, p[1], p[2], p[3])
    }

    fun events(n: Int): List<Ev> {
        val r = run("events $n")
        return r.out.lines().mapNotNull { parseEv(it) }.reversed()
    }

    /** pkg -> (skor, daftar nama) dari hasil pemindaian pelacak terakhir. */
    fun trackers(): Map<String, Pair<Int, String>> {
        val r = run("trkres")
        val m = HashMap<String, Pair<Int, String>>()
        for (line in r.out.lines()) {
            if (!line.startsWith("R|")) continue
            val p = line.split("|", limit = 4)
            if (p.size < 3) continue
            m[p[1]] = Pair(p[2].toIntOrNull() ?: 0, if (p.size > 3) p[3] else "")
        }
        return m
    }

    fun blockedPkgs(st: Map<String, String>): Set<String> =
        (st["fw_pkgs"] ?: "").split(",").filter { it.isNotBlank() }.toSet()

    fun block(pkg: String): Boolean = safe(pkg) && run("fwblock $pkg").out.contains("ok")
    fun unblock(pkg: String): Boolean = safe(pkg) && run("fwunblock $pkg").out.contains("ok")
    fun allowNew(pkg: String): Boolean = safe(pkg) && run("naallow $pkg").out.contains("ok")

    fun ultimate(args: String): Root.Result {
        if (!Regex("^(status|log|sensor (enable|disable)|lockdown (on|off))$").matches(args)) {
            return Root.Result(2, "perintah UltimatePrivacy tidak valid")
        }
        return Root.sh("sh $MOD/bin/ultimateprivacy.sh $args")
    }

    /** Sidik jari konfigurasi + jumlah kejadian (modul v3.2+). Kosong bila modul lama. */
    fun rev(): String {
        val r = run("rev")
        return if (r.ok && Regex("^[0-9]+-[0-9]+$").matches(r.out)) r.out else ""
    }

    /** Status lengkap: modul v3.2+ memakai `sync`, modul lama jatuh ke `status`. */
    fun sync(): Map<String, String> {
        val r = run("sync")
        val m = HashMap<String, String>()
        if (r.ok) for (line in r.out.lines()) {
            val i = line.indexOf('=')
            if (i > 0) m[line.substring(0, i)] = line.substring(i + 1)
        }
        return if (m.containsKey("rev")) m else status()
    }
}

/**
 * Daftar aplikasi terpasang lewat API modern (ApplicationInfoFlags untuk API 33+,
 * fallback lama untuk di bawahnya). Secara bawaan hanya aplikasi pengguna;
 * [includeSystem] true untuk menyertakan aplikasi sistem juga.
 */
@Suppress("DEPRECATION")
fun installedUserApps(ctx: Context, flags: Int = 0, includeSystem: Boolean = false): List<ApplicationInfo> {
    val pm = ctx.packageManager
    val all = if (android.os.Build.VERSION.SDK_INT >= 33) {
        pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(flags.toLong()))
    } else {
        pm.getInstalledApplications(flags)
    }
    return if (includeSystem) all else all.filter { it.flags and ApplicationInfo.FLAG_SYSTEM == 0 }
}
