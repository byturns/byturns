package io.github.byturns.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class NavigatorTest {
    /** Otherwise the second new item opens with the first one's text and ID, and saves over it. */
    @Test fun openingAScreenAgainIsANewVisit() {
        val nav = Navigator(listOf(Navigator.TODAY))
        nav.open("newItem/list")
        val first = nav.current
        nav.back()
        nav.open("newItem/list")
        assertNotEquals(first, nav.current)
    }

    @Test fun aDoubleTapOpensOneScreen() {
        val nav = Navigator(listOf(Navigator.TODAY))
        nav.open("list/a")
        nav.open("list/a")
        assertEquals(2, nav.stack.size)
    }
}
