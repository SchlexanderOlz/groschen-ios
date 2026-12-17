package org.groschen.app

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.test.assertSame

class ProtectedDataGateTest {

    @Test
    fun nothingIsCreatedWhileProtectedDataIsNotAvailable() {
        var creations = 0
        val gate = ProtectedDataGate(isProtectedDataAvailable = { false }, create = { creations++; "container" })
        assertNull(gate.createIfAvailable())
        assertNull(gate.createIfAvailable())
        assertNull(gate.created)
        assertEquals(0, creations)
    }

    @Test
    fun theValueIsCreatedOnTheFirstCallAfterProtectedDataBecameAvailable() {
        var available = false
        var creations = 0
        val gate = ProtectedDataGate(isProtectedDataAvailable = { available }, create = { creations++; "container-$creations" })
        assertNull(gate.createIfAvailable())
        available = true
        assertEquals("container-1", gate.createIfAvailable())
        assertEquals("container-1", gate.created)
        assertEquals(1, creations)
    }

    @Test
    fun theValueIsCreatedOnlyOnceEvenWhenAskedAgainOrWhenProtectedDataGoesAwayAgain() {
        var available = true
        var creations = 0
        val gate = ProtectedDataGate(isProtectedDataAvailable = { available }, create = { creations++; Any() })
        val first = gate.createIfAvailable()
        available = false
        val second = gate.createIfAvailable()
        available = true
        val third = gate.createIfAvailable()
        assertSame(first, second)
        assertSame(first, third)
        assertEquals(1, creations)
    }

    @Test
    fun aFailingCreationIsNotRememberedAsCreated() {
        var attempts = 0
        val gate = ProtectedDataGate(isProtectedDataAvailable = { true }, create = {
            attempts++
            if (attempts == 1) error("disk not ready") else "container"
        })
        assertFails { gate.createIfAvailable() }
        assertNull(gate.created)
        assertEquals("container", gate.createIfAvailable())
    }
}
