package com.sfl.browser.data

import android.content.Context
import com.sfl.browser.BuildConfig

/** One gate for experimental screens, whether opened from a menu or directly. */
object DeveloperAccess {
    fun available(context: Context): Boolean = allowed(BuildConfig.DEBUG, Prefs.developerMode(context))

    internal fun allowed(debugBuild: Boolean, developerMode: Boolean): Boolean = debugBuild || developerMode
}

/** Counts taps on the donation address without involving the copy button. */
internal class DeveloperUnlockCounter(initialTaps: Int = 0) {
    var taps: Int = initialTaps.coerceIn(0, REQUIRED_TAPS)
        private set

    fun tap(): Boolean {
        taps = (taps + 1).coerceAtMost(REQUIRED_TAPS)
        return taps == REQUIRED_TAPS
    }

    companion object {
        const val REQUIRED_TAPS = 10
    }
}
