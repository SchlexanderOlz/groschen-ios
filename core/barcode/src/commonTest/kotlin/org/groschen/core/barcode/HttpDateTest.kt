package org.groschen.core.barcode

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpDateTest {

    @Test
    fun acceptedHeaders() {
        val expected = mapOf(
            "Thu, 10 Dec 2026 12:22:45 GMT" to 1_796_905_365_000L,
            "10 Dec 2026 12:22:45 GMT" to 1_796_905_365_000L,
            "THU, 10 DEC 2026 12:22:45 gmt" to 1_796_905_365_000L,
            "thu, 10 dec 2026 12:22:45 Gmt" to 1_796_905_365_000L,
            "Thu, 10 Dec 2026 12:22 GMT" to 1_796_905_320_000L,
            "Thu, 1 Jan 2026 00:00:00 GMT" to 1_767_225_600_000L,
            "1 Jan 2026 00:00:00 GMT" to 1_767_225_600_000L,
            "Thu, 01 Jan 2026 00:00:00 GMT" to 1_767_225_600_000L,
            "Thu, 10 Dec 2026 13:22:45 +0100" to 1_796_905_365_000L,
            "Thu, 10 Dec 2026 06:52:45 -0530" to 1_796_905_365_000L,
            "Thu, 10 Dec 2026 13:22:45 +01" to 1_796_905_365_000L,
            "Thu, 10 Dec 2026 13:22:45 +010000" to 1_796_905_365_000L,
            "Fri, 11 Dec 2026 06:22:45 +1800" to 1_796_905_365_000L,
            "Wed, 9 Dec 2026 18:22:45 -1800" to 1_796_905_365_000L,
            "Thu, 10 Dec 2026 12:22:45 +0000" to 1_796_905_365_000L,
            "Tue, 29 Feb 2028 23:59:59 GMT" to 1_835_481_599_000L,
            "Thu, 1 Jan 1970 00:00:00 GMT" to 0L,
            "Fri, 31 Dec 9999 23:59:59 GMT" to 253_402_300_799_000L,
        )
        for ((header, epochMs) in expected) assertEquals(epochMs, HttpDate.parseRfc1123OrNull(header), "input '$header'")
    }

    @Test
    fun rejectedHeaders() {
        val malformed = listOf(
            "", " ", "gestern", "Thu, 32 Dec 2026 12:22:45 GMT", "Thu, 10 Foo 2026 12:22:45 GMT",
            "Fri, 10 Dec 2026 12:22:45 GMT", // wrong weekday
            "Thu, 31 Nov 2026 12:22:45 GMT", "Wed, 29 Feb 2026 12:22:45 GMT", "Thu, 0 Dec 2026 12:22:45 GMT",
            "Thu, 10 Dec 26 12:22:45 GMT", "Thu, 10 Dec 02026 12:22:45 GMT", "Thu, 10 Dec 202 12:22:45 GMT",
            "Thu 10 Dec 2026 12:22:45 GMT", "Thu,10 Dec 2026 12:22:45 GMT", "Thu, 10  Dec 2026 12:22:45 GMT",
            "Thu, 10 Dec 2026 12:22:45", "Thu, 10 Dec 2026 12:22:45 ", "Thu, 10 Dec 2026 12:22:45 Z",
            "Thu, 10 Dec 2026 12:22:45 UTC", "Thu, 10 Dec 2026 12:22:45 EST", "Thu, 10 Dec 2026 12:22:45 GMT+1",
            "Thu, 10 Dec 2026 25:22:45 GMT", "Thu, 10 Dec 2026 24:00:00 GMT", "Thu, 10 Dec 2026 12:60:45 GMT",
            "Thu, 10 Dec 2026 12:22:60 GMT", "Thu, 10 Dec 2026 12:2:45 GMT", "Thu, 10 Dec 2026 1:22:45 GMT",
            "Thu, 10 Dec 2026 12:22:45:10 GMT", "Thu, 10 Dec 2026 12:22:45 GMT trailing",
            "Thu, 10 December 2026 12:22:45 GMT", "Thursday, 10 Dec 2026 12:22:45 GMT",
            "Thu, 10 Dec 2026 13:22:45 +01:00", "Thu, 10 Dec 2026 12:22:45 +1801", "Thu, 10 Dec 2026 12:22:45 +2500", "Thu, 10 Dec 2026 12:22:45 +0160", "Thu, 10 Dec 2026 12:22:45 0100",
            "Thu, 10 Dec 2026 12:22:45 +1", "Thu, ١٠ Dec 2026 12:22:45 GMT", "2026-12-10T12:22:45Z",
        )
        for (header in malformed) assertNull(HttpDate.parseRfc1123OrNull(header), "input '$header'")
    }
}
