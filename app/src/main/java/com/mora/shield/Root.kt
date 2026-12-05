package com.mora.shield

/** Menjalankan perintah lewat `su` (KernelSU / Magisk). */
object Root {
    data class Result(val code: Int, val out: String) {
        val ok: Boolean get() = code == 0
    }

    fun sh(script: String): Result = try {
        val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        var out = ""
        val reader = kotlin.concurrent.thread { out = p.inputStream.bufferedReader().readText().trim() }
        if (p.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) {
            reader.join()
            Result(p.exitValue(), out)
        } else {
            p.destroyForcibly()
            Result(-2, "timeout")
        }
    } catch (e: Exception) {
        Result(-1, e.message ?: "su tidak tersedia")
    }

    fun available(): Boolean {
        val r = sh("id -u")
        return r.ok && r.out.trim() == "0"
    }

    /** Mengutip nilai agar aman disisipkan ke perintah shell (tanda kutip tunggal). */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Perintah chroot dengan lingkungan yang benar: PATH distro (bukan PATH
     * Android), TMPDIR=/tmp (TMPDIR bawaan aplikasi menunjuk folder cache
     * Android yang tidak ada di chroot — merusak skrip paket seperti
     * ca-certificates), dan HOME=/root.
     */
    fun chrootCmd(root: String, inner: String): String =
        "chroot $root /bin/sh -c " + quote(
            "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; " +
                "export TMPDIR=/tmp; export HOME=/root; " + inner
        )
}
