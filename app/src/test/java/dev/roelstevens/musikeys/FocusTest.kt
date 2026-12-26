package dev.roelstevens.musikeys

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusTest {
    @Test
    fun endsSound_messageSound_goesOn() {
        assertFalse(endsSound(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK))
        assertFalse(endsSound(AudioManager.AUDIOFOCUS_GAIN))
    }

    @Test
    fun endsSound_callOrOtherMusic_stops() {
        assertTrue(endsSound(AudioManager.AUDIOFOCUS_LOSS))
        assertTrue(endsSound(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT))
    }
}
