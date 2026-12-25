package dev.roelstevens.musikeys

import android.app.Activity
import android.content.Intent

/** For the checks on a phone, only in the debug build. */
object DebugHooks {
    init {
        System.loadLibrary("musikeys")
    }

    /**
     * Shows the app over the lock screen. With the `autoplay` extra the app plays the whole song itself,
     * and this returns true.
     */
    fun apply(activity: Activity, intent: Intent): Boolean {
        activity.setShowWhenLocked(true)
        activity.setTurnScreenOn(true)
        if (!intent.getBooleanExtra("autoplay", false)) return false
        autoplay()
        return true
    }

    private external fun autoplay()
}
