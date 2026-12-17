package org.groschen.app

import kotlin.test.Test
import kotlin.test.assertEquals
import org.groschen.app.ui.dialogs.interopKeysStorageNote

/** The sentence under the key fields: on Android it stays exactly as it was. */
class KeyStoreSentenceTest {

    @Test
    fun androidKeepsTheSentenceWithTheAndroidKeyStore() {
        assertEquals("Wird lokal verschlüsselt im AndroidKeyStore gespeichert.", interopKeysStorageNote())
    }
}
