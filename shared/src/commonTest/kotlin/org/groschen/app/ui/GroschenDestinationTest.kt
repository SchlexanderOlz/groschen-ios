package org.groschen.app.ui

import kotlin.test.Test
import kotlin.test.assertEquals

class GroschenDestinationTest {

    @Test
    fun everyExistingRouteIsAcceptedAsTheStartRoute() {
        GroschenDestination.entries.forEach { destination ->
            assertEquals(destination.route, GroschenDestination.startRoute(destination.route))
        }
    }

    @Test
    fun noRouteOrAnUnknownOneOpensTheDashboard() {
        assertEquals("dashboard", GroschenDestination.startRoute(null))
        assertEquals("dashboard", GroschenDestination.startRoute(""))
        assertEquals("dashboard", GroschenDestination.startRoute("nonsense"))
        assertEquals("dashboard", GroschenDestination.startRoute("SPAR_CODE"))
        assertEquals("dashboard", GroschenDestination.startRoute(" spar_code"))
    }

    @Test
    fun theRoutesAreTheOnesTheSwiftShellAndTheCiRunUse() {
        assertEquals(
            listOf("dashboard", "spar_code", "benefits", "savings", "receipts", "identity_settings", "dev_mode"),
            GroschenDestination.entries.map { it.route },
        )
    }
}
