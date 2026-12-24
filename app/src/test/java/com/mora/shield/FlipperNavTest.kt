package com.mora.shield

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bukti logika navigasi Flipper jalan tanpa bergantung fokus Compose.
 * Regresi v3.14.4: D-pad mati total di HP karena tidak ada initial focus.
 */
class FlipperNavTest {

    @Test fun cursorMovesAndWraps() {
        var state = FlipperNavState(route = 3, cursor = 0)
        state = FlipperNav.onKey(state, FlipperKey.Down, itemCount = 39).first
        assertEquals(1, state.cursor)
        state = FlipperNav.onKey(state, FlipperKey.Up, itemCount = 39).first
        assertEquals(0, state.cursor)
        // Atas dari item pertama memutar ke item terakhir.
        state = FlipperNav.onKey(state, FlipperKey.Up, itemCount = 39).first
        assertEquals(38, state.cursor)
        // Bawah dari item terakhir memutar ke item pertama.
        state = FlipperNav.onKey(state, FlipperKey.Down, itemCount = 39).first
        assertEquals(0, state.cursor)
    }

    @Test fun cursorClampedWhenListShrinks() {
        assertEquals(2, FlipperNav.clampCursor(cursor = 38, itemCount = 3))
        assertEquals(0, FlipperNav.clampCursor(cursor = 5, itemCount = 0))
        val (state, effect) = FlipperNav.onKey(
            FlipperNavState(route = 4, cursor = 99), FlipperKey.Ok, itemCount = 3
        )
        assertEquals(2, state.cursor)
        assertEquals(FlipperEffect.Activate(2), effect)
    }

    @Test fun okActivatesCursorItem() {
        val (_, effect) = FlipperNav.onKey(
            FlipperNavState(route = 3, cursor = 7), FlipperKey.Ok, itemCount = 39
        )
        assertEquals(FlipperEffect.Activate(7), effect)
    }

    @Test fun okOnEmptyListDoesNothing() {
        val (state, effect) = FlipperNav.onKey(
            FlipperNavState(route = 0, cursor = 0), FlipperKey.Ok, itemCount = 0
        )
        assertEquals(0, state.cursor)
        assertEquals(FlipperEffect.None, effect)
    }

    @Test fun leftRightCycleTabsAndResetCursor() {
        var state = FlipperNavState(route = 0, cursor = 4)
        state = FlipperNav.onKey(state, FlipperKey.Right, itemCount = 10).first
        assertEquals(1, state.route)
        assertEquals(0, state.cursor)
        state = FlipperNav.onKey(state, FlipperKey.Right, itemCount = 10).first
        assertEquals(2, state.route)
        state = FlipperNav.onKey(state, FlipperKey.Right, itemCount = 10).first
        assertEquals(34, state.route) // Terminal
        state = FlipperNav.onKey(state, FlipperKey.Right, itemCount = 10).first
        assertEquals(3, state.route) // Lainnya
        state = FlipperNav.onKey(state, FlipperKey.Right, itemCount = 10).first
        assertEquals(0, state.route) // memutar ke Beranda
        state = FlipperNav.onKey(state, FlipperKey.Left, itemCount = 10).first
        assertEquals(3, state.route)
    }

    @Test fun leftRightFromFeatureScreenUsesLainnyaAsBase() {
        assertEquals(0, FlipperNav.cycleTab(route = 45, delta = 1))
        assertEquals(34, FlipperNav.cycleTab(route = 45, delta = -1))
    }

    @Test fun adjustHandledKeepsTabAndCursor() {
        val (state, effect) = FlipperNav.onKey(
            FlipperNavState(route = 4, cursor = 2),
            FlipperKey.Right,
            itemCount = 20,
            adjustHandled = true
        )
        assertEquals(4, state.route)
        assertEquals(2, state.cursor)
        assertEquals(FlipperEffect.None, effect)
    }

    @Test fun backNeverDeadEnds() {
        assertEquals(3, FlipperNav.backRoute(45)) // Kali -> Lainnya
        assertEquals(3, FlipperNav.backRoute(4)) // Pengaturan -> Lainnya
        assertEquals(35, FlipperNav.backRoute(36)) // Ekstensi -> Browser
        assertEquals(0, FlipperNav.backRoute(34)) // Terminal -> Beranda
        assertEquals(0, FlipperNav.backRoute(3))
        assertEquals(0, FlipperNav.backRoute(0))
        val (state, effect) = FlipperNav.onKey(
            FlipperNavState(route = 45, cursor = 5), FlipperKey.Back, itemCount = 8
        )
        assertEquals(3, state.route)
        assertEquals(0, state.cursor)
        assertEquals(FlipperEffect.RouteChanged(3), effect)
    }

    @Test fun openRouteStartsAtTop() {
        val state = FlipperNav.openRoute(4)
        assertEquals(4, state.route)
        assertEquals(0, state.cursor)
    }

    /**
     * Jalur keluar tema wajib bisa D-pad saja: dari Lainnya turun ke
     * Pengaturan, OK, lalu item tema Standar/Liquid Glass terjangkau
     * cursor. Item Pengaturan di shell: indeks 0..2 tema, jadi cursor
     * 0/1 adalah jalur keluar.
     */
    @Test fun themeExitReachableByCursorOnly() {
        var state = FlipperNav.openRoute(4)
        val (_, effectStandar) = FlipperNav.onKey(state, FlipperKey.Ok, itemCount = 24)
        assertEquals(FlipperEffect.Activate(0), effectStandar)
        state = FlipperNav.onKey(state, FlipperKey.Down, itemCount = 24).first
        val (_, effectGlass) = FlipperNav.onKey(state, FlipperKey.Ok, itemCount = 24)
        assertEquals(FlipperEffect.Activate(1), effectGlass)
        assertTrue(FlipperNav.isTab(3))
    }

    @Test fun menuJumpsToLainnyaFromAnywhere() {
        for (route in listOf(0, 4, 45, 34)) {
            val (state, effect) = FlipperNav.onKey(
                FlipperNavState(route = route, cursor = 5, reading = route == 45),
                FlipperKey.Menu, itemCount = 10
            )
            assertEquals(3, state.route)
            assertEquals(0, state.cursor)
            assertEquals(false, state.reading)
            assertEquals(FlipperEffect.RouteChanged(3), effect)
        }
    }

    @Test fun refreshKeepsStateAndEmitsEffect() {
        val before = FlipperNavState(route = 45, cursor = 2, reading = true, scrollStep = 3)
        val (state, effect) = FlipperNav.onKey(before, FlipperKey.Refresh, itemCount = 10)
        assertEquals(before, state)
        assertEquals(FlipperEffect.Refresh, effect)
    }

    @Test fun pageJumpsEightInListAndWrapsAtEnd() {
        var state = FlipperNavState(route = 3, cursor = 0)
        state = FlipperNav.onKey(state, FlipperKey.Page, itemCount = 39).first
        assertEquals(8, state.cursor)
        state = FlipperNav.onKey(state, FlipperKey.Page, itemCount = 39).first
        assertEquals(16, state.cursor)
        state = FlipperNavState(route = 3, cursor = 35)
        state = FlipperNav.onKey(state, FlipperKey.Page, itemCount = 39).first
        assertEquals(0, state.cursor)
    }

    @Test fun featureRouteOpensInScreenModeAndDpadKeysPassThrough() {
        var state = FlipperNav.openRoute(45)
        assertEquals(true, state.reading)
        // Atas/bawah/kiri/kanan/OK diteruskan shell sebagai KeyEvent
        // asli: state tidak berubah, tab tidak ikut berpindah.
        for (key in listOf(
            FlipperKey.Up, FlipperKey.Down, FlipperKey.Left,
            FlipperKey.Right, FlipperKey.Ok
        )) {
            val (next, effect) = FlipperNav.onKey(state, key, itemCount = 8)
            assertEquals(state, next)
            assertEquals(FlipperEffect.None, effect)
        }
        state = FlipperNav.onKey(state, FlipperKey.Page, itemCount = 8).first
        assertEquals(false, state.reading)
    }

    @Test fun pageTogglesScreenAndActionsOnFeatureRoute() {
        var state = FlipperNav.openRoute(45)
        state = FlipperNav.onKey(state, FlipperKey.Page, itemCount = 8).first
        assertEquals(false, state.reading)
        state = FlipperNav.onKey(state, FlipperKey.Down, itemCount = 8).first
        assertEquals(1, state.cursor)
        state = FlipperNav.onKey(state, FlipperKey.Page, itemCount = 8).first
        assertEquals(true, state.reading)
    }

    @Test fun backFromScreenOpensActionsBeforeLeaving() {
        var state = FlipperNav.openRoute(45)
        state = FlipperNav.onKey(state, FlipperKey.Back, itemCount = 8).first
        assertEquals(45, state.route)
        assertEquals(false, state.reading)
        state = FlipperNav.onKey(state, FlipperKey.Back, itemCount = 8).first
        assertEquals(3, state.route)
    }

    @Test fun touchLcdDefaultOnAndOnlyBlockedWhenSwitchOff() {
        // User 2026-12-24: aktifkan lagi touchscreen mode Flipper.
        assertEquals(true, FlipperNav.TOUCH_DEFAULT)
        assertEquals(false, FlipperNav.lcdTouchBlocked(touchEnabled = true))
        assertEquals(true, FlipperNav.lcdTouchBlocked(touchEnabled = false))
        // D-pad tetap jalan bersama sentuh: state machine tidak berubah.
        val state = FlipperNav.openRoute(45)
        val (next, effect) = FlipperNav.onKey(state, FlipperKey.Down, itemCount = 8)
        assertEquals(state, next)
        assertEquals(FlipperEffect.None, effect)
    }

    @Test fun settingsAndTabsAreListsNotReading() {
        assertEquals(false, FlipperNav.isFeatureRoute(4))
        assertEquals(false, FlipperNav.openRoute(4).reading)
        assertEquals(false, FlipperNav.openRoute(0).reading)
        assertEquals(false, FlipperNav.openRoute(34).reading)
        assertEquals(true, FlipperNav.isFeatureRoute(45))
    }
}
