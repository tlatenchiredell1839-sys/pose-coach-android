package com.posecoach.overlay

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent

/**
 * Optional AccessibilityService that watches only window-state changes to detect
 * when the user opens/closes their stock camera app, automatically showing/hiding
 * the floating Pose Coach overlay without reading any screen text.
 */
class PoseAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var isCameraInForeground: Boolean = false
            private set

        private val CAMERA_KEYWORDS = listOf("camera", "camerahal", "miuicamera", "opencamera")
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        isRunning = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString()?.lowercase() ?: return
        // Ignore our own app & SystemUI overlays
        if (pkg == packageName || pkg == "com.android.systemui") return

        val inCamera = CAMERA_KEYWORDS.any { pkg.contains(it) }
        if (inCamera != isCameraInForeground) {
            isCameraInForeground = inCamera
            PoseOverlayService.setAutoVisibility(this, inCamera)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        isRunning = false
        isCameraInForeground = false
        super.onDestroy()
    }
}
