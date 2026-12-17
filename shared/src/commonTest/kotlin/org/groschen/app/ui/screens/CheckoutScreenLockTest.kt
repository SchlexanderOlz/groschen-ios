package org.groschen.app.ui.screens

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckoutScreenLockTest {

    private class FakeControls(
        override var brightness: Float,
        override var keepAwake: Boolean = false,
    ) : ScreenControls {
        var brightnessWrites = 0
        var keepAwakeWrites = 0

        override fun setBrightnessTo(value: Float) {
            brightnessWrites++
            brightness = value
        }

        override fun setKeepAwakeTo(value: Boolean) {
            keepAwakeWrites++
            keepAwake = value
        }
    }

    @Test
    fun showingTheCodeRaisesALowBrightnessToNinetyPercentAndKeepsTheScreenOn() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls)
        lock.onCodeShown()
        assertEquals(0.9f, controls.brightness)
        assertTrue(controls.keepAwake)
    }

    @Test
    fun hidingTheCodeRestoresBrightnessAndKeepAwake() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls)
        lock.onCodeShown()
        lock.onCodeHidden()
        assertEquals(0.3f, controls.brightness)
        assertFalse(controls.keepAwake)
    }

    @Test
    fun aBrightnessAlreadyAtOrAboveNinetyPercentIsNeverWritten() {
        listOf(0.9f, 0.95f, 1.0f).forEach { start ->
            val controls = FakeControls(brightness = start)
            val lock = CheckoutScreenLock(controls)
            lock.onCodeShown()
            lock.onCodeHidden()
            assertEquals(start, controls.brightness, "start $start")
            assertEquals(0, controls.brightnessWrites, "start $start")
        }
    }

    @Test
    fun aScreenThatWasAlreadyKeptOnStaysOnAfterTheCodeIsHidden() {
        val controls = FakeControls(brightness = 0.5f, keepAwake = true)
        val lock = CheckoutScreenLock(controls)
        lock.onCodeShown()
        lock.onCodeHidden()
        assertTrue(controls.keepAwake)
    }

    @Test
    fun leavingTheForegroundRestoresEverythingAndComingBackAppliesItAgain() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls)
        lock.onCodeShown()

        lock.onLeftForeground()
        assertEquals(0.3f, controls.brightness)
        assertFalse(controls.keepAwake)

        // The system brightness is shared with other apps: the user changed it meanwhile.
        controls.brightness = 0.5f
        lock.onReturnedToForeground()
        assertEquals(0.9f, controls.brightness)
        assertTrue(controls.keepAwake)

        lock.onCodeHidden()
        assertEquals(0.5f, controls.brightness)
        assertFalse(controls.keepAwake)
    }

    @Test
    fun returningToTheForegroundWithoutAVisibleCodeChangesNothing() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls)
        lock.onLeftForeground()
        lock.onReturnedToForeground()
        assertEquals(0.3f, controls.brightness)
        assertFalse(controls.keepAwake)
        assertEquals(0, controls.brightnessWrites)
        assertEquals(0, controls.keepAwakeWrites)
    }

    @Test
    fun hidingTheCodeWhileInTheBackgroundDoesNotApplyItOnReturn() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls)
        lock.onCodeShown()
        lock.onLeftForeground()
        lock.onCodeHidden()
        lock.onReturnedToForeground()
        assertEquals(0.3f, controls.brightness)
        assertFalse(controls.keepAwake)
    }

    @Test
    fun repeatedEventsAreHarmless() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls)
        lock.onCodeShown()
        lock.onCodeShown()
        lock.onReturnedToForeground()
        lock.onLeftForeground()
        lock.onLeftForeground()
        lock.onCodeHidden()
        lock.onCodeHidden()
        assertEquals(0.3f, controls.brightness)
        assertFalse(controls.keepAwake)
    }

    @Test
    fun startingInTheBackgroundAppliesNothingUntilTheAppReturns() {
        val controls = FakeControls(brightness = 0.3f)
        val lock = CheckoutScreenLock(controls, startsInForeground = false)
        lock.onCodeShown()
        assertEquals(0.3f, controls.brightness)
        lock.onReturnedToForeground()
        assertEquals(0.9f, controls.brightness)
    }
}
