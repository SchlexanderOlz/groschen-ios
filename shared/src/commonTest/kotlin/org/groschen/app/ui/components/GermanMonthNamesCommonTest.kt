package org.groschen.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

class GermanMonthNamesCommonTest {

    @Test
    fun theTwelveMonthsAreSpelledTheAustrianWay() {
        val expected = listOf(
            "Januar", "Februar", "März", "April", "Mai", "Juni",
            "Juli", "August", "September", "Oktober", "November", "Dezember",
        )
        assertEquals(expected, (1..12).map { germanMonthName(it) })
    }

    @Test
    fun aMonthOutsideOneToTwelveShowsItsNumberInsteadOfCrashing() {
        assertEquals("0", germanMonthName(0))
        assertEquals("13", germanMonthName(13))
    }
}
