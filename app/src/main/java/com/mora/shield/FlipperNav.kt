package com.mora.shield

/**
 * State machine navigasi Flipper, murni Kotlin tanpa Compose/Android.
 *
 * v3.14.6: LCD satu area penuh. Layar fitur dibuka dalam mode baca
 * (reading=true): atas/bawah menggeser konten LCD, PAGE/OK/BACK
 * berpindah ke daftar aksi layar itu, PAGE lagi kembali membaca.
 * Daftar menu/opsi selalu memenuhi LCD, tidak ada panel duplikasi.
 *
 * Tombol panel tambahan:
 * - MENU: lompat ke Lainnya (daftar semua menu) dari mana pun.
 * - REFRESH: muat ulang status/layar (efek Refresh ke shell).
 * - PAGE: di daftar lompat 8 item; di layar fitur ganti baca/aksi.
 */

enum class FlipperKey { Up, Down, Left, Right, Ok, Back, Menu, Refresh, Page }

data class FlipperNavState(
    val route: Int,
    val cursor: Int = 0,
    val reading: Boolean = false,
    val scrollStep: Int = 0
)

sealed interface FlipperEffect {
    data object None : FlipperEffect
    data class Activate(val cursor: Int) : FlipperEffect
    data class RouteChanged(val route: Int) : FlipperEffect
    data object Refresh : FlipperEffect
}

object FlipperNav {
    val tabRoutes: List<Int> = listOf(0, 1, 2, 34, 3)

    /** Lompatan tombol PAGE di daftar menu/opsi. */
    const val PAGE_JUMP = 8

    /** Langkah geser konten maksimum mode baca (1 langkah = 1/4 LCD). */
    const val MAX_SCROLL_STEP = 8

    fun isTab(route: Int): Boolean = route in tabRoutes

    /**
     * Layar fitur (dibuka dari menu) tampil penuh di LCD mode baca.
     * Tab utama dan Pengaturan (4) adalah daftar opsi D-pad murni,
     * tanpa layar asli di atasnya (duplikasi v3.14.5 dibuang).
     */
    fun isFeatureRoute(route: Int): Boolean = route >= 5 && route != 34

    fun moveCursor(cursor: Int, itemCount: Int, delta: Int): Int {
        if (itemCount <= 0) return 0
        val next = (cursor + delta) % itemCount
        return if (next < 0) next + itemCount else next
    }

    fun clampCursor(cursor: Int, itemCount: Int): Int =
        if (itemCount <= 0) 0 else cursor.coerceIn(0, itemCount - 1)

    fun cycleTab(route: Int, delta: Int): Int {
        val index = tabRoutes.indexOf(route).let { if (it < 0) tabRoutes.lastIndex else it }
        val next = (index + delta) % tabRoutes.size
        return tabRoutes[if (next < 0) next + tabRoutes.size else next]
    }

    fun backRoute(route: Int): Int = when {
        route == 36 -> 35
        route >= 4 && route != 34 -> 3
        else -> 0
    }

    /** Fraksi tinggi LCD yang digeser pada langkah ini (0f..2f). */
    fun scrollFraction(scrollStep: Int): Float =
        scrollStep.coerceIn(0, MAX_SCROLL_STEP) * 0.25f

    fun onKey(
        state: FlipperNavState,
        key: FlipperKey,
        itemCount: Int,
        adjustHandled: Boolean = false
    ): Pair<FlipperNavState, FlipperEffect> {
        val cursor = clampCursor(state.cursor, itemCount)
        val base = state.copy(cursor = cursor)

        // Tombol utilitas berlaku di semua mode.
        when (key) {
            FlipperKey.Menu ->
                return FlipperNavState(route = 3, cursor = 0) to FlipperEffect.RouteChanged(3)
            FlipperKey.Refresh ->
                return base to FlipperEffect.Refresh
            else -> Unit
        }

        if (base.reading && isFeatureRoute(base.route)) {
            return when (key) {
                FlipperKey.Up ->
                    base.copy(scrollStep = (base.scrollStep - 1).coerceAtLeast(0)) to FlipperEffect.None
                FlipperKey.Down ->
                    base.copy(scrollStep = (base.scrollStep + 1).coerceAtMost(MAX_SCROLL_STEP)) to FlipperEffect.None
                FlipperKey.Left, FlipperKey.Right -> {
                    val route = cycleTab(base.route, if (key == FlipperKey.Left) -1 else 1)
                    FlipperNavState(route, 0) to FlipperEffect.RouteChanged(route)
                }
                // OK/PAGE/BACK dari mode baca membuka daftar aksi layar ini.
                FlipperKey.Ok, FlipperKey.Page, FlipperKey.Back ->
                    base.copy(reading = false) to FlipperEffect.None
                else -> base to FlipperEffect.None
            }
        }

        return when (key) {
            FlipperKey.Up ->
                base.copy(cursor = moveCursor(cursor, itemCount, -1)) to FlipperEffect.None
            FlipperKey.Down ->
                base.copy(cursor = moveCursor(cursor, itemCount, 1)) to FlipperEffect.None
            FlipperKey.Page -> {
                if (isFeatureRoute(base.route)) {
                    // Dari daftar aksi kembali membaca isi layar fitur.
                    base.copy(reading = true) to FlipperEffect.None
                } else if (itemCount <= 0) {
                    base to FlipperEffect.None
                } else {
                    val jumped = cursor + PAGE_JUMP
                    base.copy(cursor = if (jumped >= itemCount) 0 else jumped) to FlipperEffect.None
                }
            }
            FlipperKey.Left, FlipperKey.Right -> {
                if (adjustHandled) {
                    base to FlipperEffect.None
                } else {
                    val route = cycleTab(base.route, if (key == FlipperKey.Left) -1 else 1)
                    FlipperNavState(route, 0) to FlipperEffect.RouteChanged(route)
                }
            }
            FlipperKey.Ok ->
                if (itemCount <= 0) base.copy(cursor = 0) to FlipperEffect.None
                else base to FlipperEffect.Activate(cursor)
            FlipperKey.Back -> {
                val route = backRoute(base.route)
                FlipperNavState(route, 0) to FlipperEffect.RouteChanged(route)
            }
            else -> base to FlipperEffect.None
        }
    }

    /** Membuka route: layar fitur langsung mode baca, daftar mulai atas. */
    fun openRoute(route: Int): FlipperNavState =
        FlipperNavState(route = route, cursor = 0, reading = isFeatureRoute(route), scrollStep = 0)
}
