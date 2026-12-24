package dev.anime.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import dev.anime.util.AppLog

/** Makes the Disney+ button on Fire TV remotes open this app. See docs/tv.md. */
class RemoteButtonService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var openedAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (SystemClock.elapsedRealtime() - openedAt < REPEAT_GUARD_MS) return
        val root = rootInActiveWindow?.takeIf { it.packageName == STORE } ?: return
        if (root.findAccessibilityNodeInfosByViewId(TITLE_ID).none { it.text?.toString() == "Disney+" }) return
        openedAt = SystemClock.elapsedRealtime()
        performGlobalAction(GLOBAL_ACTION_BACK)
        handler.postDelayed(::openApp, CLOSE_STORE_MS)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun openApp() {
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .setAction(Intent.ACTION_MAIN)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        }.onFailure { AppLog.w("remote", "Could not open the app from the remote button", it) }
    }

    private companion object {
        const val STORE = "com.amazon.venezia"
        const val TITLE_ID = "$STORE:id/asin_title_text"
        const val CLOSE_STORE_MS = 200L
        const val REPEAT_GUARD_MS = 2_000L
    }
}
