package org.groschen.app.ui.screens

/** What the checkout screen may change on a phone's screen. */
internal interface ScreenControls {
    /** Current screen brightness, 0..1. */
    val brightness: Float

    /** `true` while the screen is kept from switching off. */
    val keepAwake: Boolean

    fun setBrightnessTo(value: Float)
    fun setKeepAwakeTo(value: Boolean)
}

/**
 * Raises the brightness to [minBrightness] (never lowers it) and keeps the screen on while the SPAR-Code is shown, and
 * puts both back afterwards. Made for iOS, where brightness is one setting for the whole phone: everything is restored
 * when the code is hidden and also when the app leaves the foreground, and applied again (with a fresh look at the
 * then current brightness) when the app returns. Plain logic, no platform calls: the platform hands in [ScreenControls].
 */
internal class CheckoutScreenLock(
    private val controls: ScreenControls,
    private val minBrightness: Float = MIN_BRIGHTNESS,
    startsInForeground: Boolean = true,
) {
    private var codeVisible = false
    private var inForeground = startsInForeground

    /** The brightness before it was raised, `null` when it was not raised. */
    private var raisedFrom: Float? = null
    private var keepAwakeBefore: Boolean? = null

    fun onCodeShown() {
        codeVisible = true
        update()
    }

    fun onCodeHidden() {
        codeVisible = false
        update()
    }

    fun onLeftForeground() {
        inForeground = false
        update()
    }

    fun onReturnedToForeground() {
        inForeground = true
        update()
    }

    private fun update() {
        if (codeVisible && inForeground) apply() else restore()
    }

    private fun apply() {
        if (keepAwakeBefore != null) return // already applied
        keepAwakeBefore = controls.keepAwake
        val current = controls.brightness
        if (current < minBrightness) {
            raisedFrom = current
            controls.setBrightnessTo(minBrightness)
        }
        controls.setKeepAwakeTo(true)
    }

    private fun restore() {
        val before = keepAwakeBefore ?: return // nothing applied
        raisedFrom?.let { controls.setBrightnessTo(it) }
        raisedFrom = null
        controls.setKeepAwakeTo(before)
        keepAwakeBefore = null
    }

    companion object {
        /** The same threshold the Android app used: at least 0.9. */
        const val MIN_BRIGHTNESS = 0.9f
    }
}
