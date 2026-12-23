package com.mora.shield

/**
 * State machine navigasi Flipper (v3.14.5), murni Kotlin tanpa Compose/Android.
 *
 * Latar: v3.14.1-v3.14.4 mengandalkan spatial focus Compose
 * (FocusManager.moveFocus + key event DPAD_CENTER ke kontrol acak).
 * Di HP user D-pad mati total: tidak ada initial focus yang pernah
 * diminta, clearFocus tiap ganti tab mengembalikan keadaan tanpa fokus,
 * dan moveFocus dari keadaan tanpa fokus tidak menemukan target,
 * sehingga sorotan tidak pernah muncul dan OK tidak mengaktifkan apa pun.
 *
 * Shell Flipper sekarang memiliki cursor sendiri. Semua tombol panel
 * masuk ke [onKey] di sini; hasilnya deterministik dan teruji unit test.
 */

enum class FlipperKey { Up, Down, Left, Right, Ok, Back }

data class FlipperNavState(val route: Int, val cursor: Int = 0)

sealed interface FlipperEffect {
    data object None : FlipperEffect
    /** OK ditekan: shell mengaktifkan item pada indeks cursor ini. */
    data class Activate(val cursor: Int) : FlipperEffect
    data class RouteChanged(val route: Int) : FlipperEffect
}

object FlipperNav {
    /** Urutan tab utama shell: Beranda, Monitor, Aplikasi, Terminal, Lainnya. */
    val tabRoutes: List<Int> = listOf(0, 1, 2, 34, 3)

    fun isTab(route: Int): Boolean = route in tabRoutes

    /** Cursor bergerak memutar (wrap) di dalam daftar item yang bisa dipilih. */
    fun moveCursor(cursor: Int, itemCount: Int, delta: Int): Int {
        if (itemCount <= 0) return 0
        val next = (cursor + delta) % itemCount
        return if (next < 0) next + itemCount else next
    }

    /** Cursor dijaga tetap valid bila daftar item menyusut/berubah. */
    fun clampCursor(cursor: Int, itemCount: Int): Int =
        if (itemCount <= 0) 0 else cursor.coerceIn(0, itemCount - 1)

    /**
     * Kiri/kanan mengganti tab utama. Dari sub-layar fitur, basisnya tab
     * Lainnya (tempat sub-layar dibuka), jadi kanan dari fitur = Beranda,
     * kiri dari fitur = Terminal.
     */
    fun cycleTab(route: Int, delta: Int): Int {
        val index = tabRoutes.indexOf(route).let { if (it < 0) tabRoutes.lastIndex else it }
        val next = (index + delta) % tabRoutes.size
        return tabRoutes[if (next < 0) next + tabRoutes.size else next]
    }

    /** BACK tidak pernah buntu: sub-layar ke Lainnya, tab ke Beranda. */
    fun backRoute(route: Int): Int = when {
        route == 36 -> 35
        route >= 4 && route != 34 -> 3
        else -> 0
    }

    /**
     * Satu-satunya pintu masuk tombol panel.
     *
     * [adjustHandled] true bila item tersorot punya nilai yang diubah
     * kiri/kanan (saklar/aksen): shell sudah mengubah nilainya, tab
     * tidak ikut berganti.
     */
    fun onKey(
        state: FlipperNavState,
        key: FlipperKey,
        itemCount: Int,
        adjustHandled: Boolean = false
    ): Pair<FlipperNavState, FlipperEffect> {
        val cursor = clampCursor(state.cursor, itemCount)
        return when (key) {
            FlipperKey.Up ->
                FlipperNavState(state.route, moveCursor(cursor, itemCount, -1)) to FlipperEffect.None
            FlipperKey.Down ->
                FlipperNavState(state.route, moveCursor(cursor, itemCount, 1)) to FlipperEffect.None
            FlipperKey.Left, FlipperKey.Right -> {
                if (adjustHandled) {
                    FlipperNavState(state.route, cursor) to FlipperEffect.None
                } else {
                    val route = cycleTab(state.route, if (key == FlipperKey.Left) -1 else 1)
                    FlipperNavState(route, 0) to FlipperEffect.RouteChanged(route)
                }
            }
            FlipperKey.Ok ->
                if (itemCount <= 0) FlipperNavState(state.route, 0) to FlipperEffect.None
                else FlipperNavState(state.route, cursor) to FlipperEffect.Activate(cursor)
            FlipperKey.Back -> {
                val route = backRoute(state.route)
                FlipperNavState(route, 0) to FlipperEffect.RouteChanged(route)
            }
        }
    }

    /** Membuka route dari item menu: cursor selalu mulai dari atas. */
    fun openRoute(route: Int): FlipperNavState = FlipperNavState(route, 0)
}
