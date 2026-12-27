package com.posecoach.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark

/**
 * Full-screen touch-through transparent overlay drawing subtle champagne-gold skeleton bones
 * right over the stock Android Camera preview without blocking shutter/focus taps.
 */
class SkeletonOverlayView(context: Context) : View(context) {

    var showSkeleton: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private var landmarks: List<NormalizedLandmark> = emptyList()

    private val bonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(195, 242, 207, 140)
        strokeWidth = 5f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val jointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 255, 247, 226)
        style = Paint.Style.FILL
    }

    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(240, 150, 200, 248)
        style = Paint.Style.FILL
    }

    private val connections = arrayOf(
        11 to 12, 11 to 13, 13 to 15, 12 to 14, 14 to 16,
        11 to 23, 12 to 24, 23 to 24,
        23 to 25, 25 to 27, 24 to 26, 26 to 28,
        0 to 11, 0 to 12
    )

    private val keyJoints = intArrayOf(0, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)

    fun updateLandmarks(newLandmarks: List<NormalizedLandmark>) {
        landmarks = newLandmarks
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showSkeleton || landmarks.size < 29) return

        val w = width.toFloat()
        val h = height.toFloat()

        for ((a, b) in connections) {
            val pa = landmarks[a]
            val pb = landmarks[b]
            if (pa.visibility().orElse(1f) < 0.35f || pb.visibility().orElse(1f) < 0.35f) continue
            canvas.drawLine(pa.x() * w, pa.y() * h, pb.x() * w, pb.y() * h, bonePaint)
        }

        for (idx in keyJoints) {
            val p = landmarks[idx]
            if (p.visibility().orElse(1f) < 0.35f) continue
            val r = if (idx == 0) 10f else 7f
            canvas.drawCircle(p.x() * w, p.y() * h, r, if (idx == 0) headPaint else jointPaint)
        }
    }
}
