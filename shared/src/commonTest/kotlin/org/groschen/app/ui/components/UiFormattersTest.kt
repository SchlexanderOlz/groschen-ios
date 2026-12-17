package org.groschen.app.ui.components

import kotlin.test.Test
import kotlin.test.assertEquals

/** The values below were pinned against the first implementation (`"%.2f".format(cents / 100.0)`) before it was rewritten. */
class UiFormattersTest {

    @Test
    fun formatCentsForInputPinsTheOutputOfTheOriginalImplementation() {
        val pinned = mapOf(
            0L to "0,00",
            1L to "0,01",
            5L to "0,05",
            10L to "0,10",
            99L to "0,99",
            100L to "1,00",
            101L to "1,01",
            1_000L to "10,00",
            123_456L to "1234,56",
            -1L to "-0,01",
            -5L to "-0,05",
            -100L to "-1,00",
            -123_456L to "-1234,56",
            999_999_999_999L to "9999999999,99",
            123_456_789_012L to "1234567890,12",
        )
        pinned.forEach { (cents, expected) ->
            assertEquals(expected, formatCentsForInput(cents), "cents = $cents")
        }
    }
}
