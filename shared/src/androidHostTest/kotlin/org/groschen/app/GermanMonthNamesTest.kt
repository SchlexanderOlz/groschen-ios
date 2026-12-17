package org.groschen.app

import java.time.Month
import java.time.format.TextStyle
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import org.groschen.app.ui.components.germanMonthName

/** The fixed list in common code must equal what the Android app showed before: `Month.getDisplayName(FULL, GERMAN)`. */
class GermanMonthNamesTest {

    @Test
    fun allTwelveNamesEqualTheJavaTimeNamesInGerman() {
        for (month in 1..12) {
            assertEquals(
                Month.of(month).getDisplayName(TextStyle.FULL, Locale.GERMAN),
                germanMonthName(month),
                "month $month",
            )
        }
    }
}
