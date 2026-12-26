package dev.roelstevens.musikeys

import android.app.Activity
import android.content.Intent

/** The release build has no hooks. */
object DebugHooks {
    @Suppress("UNUSED_PARAMETER")
    fun apply(activity: Activity, intent: Intent, settings: Settings, pretendBluetooth: (Boolean) -> Unit): Boolean =
        false
}
