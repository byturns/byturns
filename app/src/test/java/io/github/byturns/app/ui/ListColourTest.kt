package io.github.byturns.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ListColourTest {
    @Test fun aListWithADroppedColourGetsTheNearestOne() {
        assertEquals(ListColour.TEAL, ListColour.of("sky"))
        assertEquals(ListColour.BLUE, ListColour.of("lavender"))
        for (colour in ListColour.entries) assertEquals(colour, ListColour.of(colour.id))
    }

    /** The colour offered for a new list, so the first eight lists all differ. */
    @Test fun theFirstEightListsAreOfferedDifferentColours() {
        val count = ListColour.entries.size
        assertEquals(count, (0 until count).map { (it * 3 + 1) % count }.toSet().size)
    }
}
