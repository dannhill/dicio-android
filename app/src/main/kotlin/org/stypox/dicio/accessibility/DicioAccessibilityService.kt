package org.stypox.dicio.accessibility

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay

class DicioAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "DicioAccessibilityService connected")
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        Log.i(TAG, "DicioAccessibilityService destroyed")
    }

    override fun onInterrupt() {
        Log.w(TAG, "DicioAccessibilityService interrupted")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Event stream available for reactive triggers if needed
    }

    suspend fun clickPlayAllSubscriptions(timeoutMs: Long = 3500L): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            val root = rootInActiveWindow
            if (root != null) {
                // Try finding by explicit View ID: playlist_ctrl_play_all_button
                val playAllNodes = root.findAccessibilityNodeInfosByViewId(
                    "InfinityLoop1309.NewPipeEnhanced:id/playlist_ctrl_play_all_button"
                )
                if (playAllNodes.isNotEmpty() && performClick(playAllNodes[0])) {
                    Log.i(TAG, "Clicked playlist_ctrl_play_all_button")
                    return true
                }

                // Fallback: try finding by localized text
                val textNodes = root.findAccessibilityNodeInfosByText("Riproduci tutti")
                    .ifEmpty { root.findAccessibilityNodeInfosByText("Play all") }
                    .ifEmpty { root.findAccessibilityNodeInfosByText("Riproduci") }
                for (node in textNodes) {
                    if (performClick(node)) {
                        Log.i(TAG, "Clicked play all button by text match")
                        return true
                    }
                }

                // If not yet on the feed tab, attempt to switch to it
                clickSubscriptionsTabInternal(root)
            }
            delay(250)
        }
        return false
    }

    suspend fun clickSubscriptionsTab(timeoutMs: Long = 3000L): Boolean {
        val startTime = System.currentTimeMillis()
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            val root = rootInActiveWindow
            if (root != null && clickSubscriptionsTabInternal(root)) {
                return true
            }
            delay(200)
        }
        return false
    }

    private fun clickSubscriptionsTabInternal(root: AccessibilityNodeInfo): Boolean {
        val tabNodes = root.findAccessibilityNodeInfosByText("Iscrizioni")
            .ifEmpty { root.findAccessibilityNodeInfosByText("Subscriptions") }
            .ifEmpty { root.findAccessibilityNodeInfosByText("Feed") }
        for (node in tabNodes) {
            if (performClick(node)) {
                Log.i(TAG, "Switched to Subscriptions tab")
                return true
            }
        }
        return false
    }

    private fun performClick(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        while (current != null) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
        }
        return false
    }

    companion object {
        private const val TAG = "DicioAccessibility"

        @JvmStatic
        var instance: DicioAccessibilityService? = null
            private set

        val isEnabled: Boolean
            get() = instance != null
    }
}
