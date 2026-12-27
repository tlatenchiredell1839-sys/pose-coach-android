package com.posecoach.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.poselandmarker.PoseLandmarker
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Foreground overlay service:
 * - Captures screen frames via MediaProjection (zero camera hardware conflict with stock camera!).
 * - Runs MediaPipe PoseLandmarker on-device (~6-8 fps for cool thermals & great battery).
 * - Renders a touch-through SkeletonOverlayView + draggable Liquid Glass coaching pill.
 */
class PoseOverlayService : Service() {

    companion object {
        const val CHANNEL_ID = "pose_coach_overlay"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.posecoach.overlay.START"
        const val ACTION_STOP = "com.posecoach.overlay.STOP"
        const val ACTION_VISIBILITY = "com.posecoach.overlay.VISIBILITY"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_VISIBLE = "visible"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun setAutoVisibility(context: Context, visible: Boolean) {
            if (!isRunning) return
            val i = Intent(context, PoseOverlayService::class.java).apply {
                action = ACTION_VISIBILITY
                putExtra(EXTRA_VISIBLE, visible)
            }
            context.startService(i)
        }
    }

    private lateinit var windowManager: WindowManager
    private var skeletonView: SkeletonOverlayView? = null
    private var pillView: View? = null
    private var pillParams: WindowManager.LayoutParams? = null

    private var tvMetrics: TextView? = null
    private var tvTip: TextView? = null
    private var tvScript: TextView? = null
    private var btnToggleSkel: TextView? = null

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var poseLandmarker: PoseLandmarker? = null

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var lastAnalyzeMs = 0L
    private var lastTipUpdateMs = 0L
    private var presetIdx = 0
    private var overlayVisible = true

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        createNotificationChannel()
        startForeground(NOTIF_ID, buildNotification())

        workerThread = HandlerThread("PoseWorker").apply { start() }
        workerHandler = Handler(workerThread!!.looper)

        if (Settings.canDrawOverlays(this)) {
            attachOverlays()
        }
        initPoseLandmarker()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_VISIBILITY -> {
                val vis = intent.getBooleanExtra(EXTRA_VISIBLE, true)
                overlayVisible = vis
                mainHandler.post {
                    skeletonView?.visibility = if (vis) View.VISIBLE else View.GONE
                    pillView?.visibility = if (vis) View.VISIBLE else View.GONE
                }
                return START_STICKY
            }
            ACTION_START -> {
                val code = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (code == Activity.RESULT_OK && data != null && mediaProjection == null) {
                    startScreenCapture(code, data)
                }
            }
        }
        return START_STICKY
    }

    private fun initPoseLandmarker() {
        workerHandler?.post {
            try {
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath("pose_landmarker_lite.task")
                    .build()
                val options = PoseLandmarker.PoseLandmarkerOptions.builder()
                    .setBaseOptions(baseOptions)
                    .setRunningMode(RunningMode.IMAGE)
                    .setNumPoses(1)
                    .build()
                poseLandmarker = PoseLandmarker.createFromOptions(this, options)
                mainHandler.post {
                    tvMetrics?.text = "AI 就绪"
                }
            } catch (e: Exception) {
                mainHandler.post {
                    tvMetrics?.text = "指南模式"
                }
            }
        }
    }

    private fun attachOverlays() {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Full-screen touch-through skeleton layer
        val skelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        skeletonView = SkeletonOverlayView(this)
        windowManager.addView(skeletonView, skelParams)

        // 2. Draggable Liquid Glass coaching pill
        val view = LayoutInflater.from(this).inflate(R.layout.layout_overlay_pill, null)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 140
        }

        tvMetrics = view.findViewById(R.id.tvMetrics)
        tvTip = view.findViewById(R.id.tvCoachTip)
        tvScript = view.findViewById(R.id.tvCoachScript)
        btnToggleSkel = view.findViewById(R.id.btnToggleSkel)

        view.findViewById<View>(R.id.btnClosePill).setOnClickListener { stopSelf() }
        view.findViewById<View>(R.id.btnNextTip).setOnClickListener {
            presetIdx++
            val advice = PoseRuleEngine.nextPreset(presetIdx)
            tvMetrics?.text = advice.metrics
            tvTip?.text = advice.tip
            tvScript?.text = advice.script
            lastTipUpdateMs = System.currentTimeMillis() + 2600L
        }
        btnToggleSkel?.setOnClickListener {
            val next = !(skeletonView?.showSkeleton ?: true)
            skeletonView?.showSkeleton = next
            btnToggleSkel?.text = if (next) "骨架: 开" else "骨架: 关"
        }

        // Smooth drag-to-reposition on the coaching pill
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 4 || abs(dy) > 4) {
                        params.x = initialX + dx
                        params.y = initialY + dy
                        windowManager.updateViewLayout(view, params)
                        true
                    } else false
                }
                else -> false
            }
        }

        pillView = view
        pillParams = params
        windowManager.addView(view, params)
    }

    private fun startScreenCapture(resultCode: Int, data: Intent) {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection

        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealMetrics(metrics)
        // Downscale capture to ~360x640 for ultra-fast, cool, battery-friendly pose inference!
        val capW = 360
        val capH = (capW * metrics.heightPixels / metrics.widthPixels.coerceAtLeast(1)).coerceAtLeast(480)

        imageReader = ImageReader.newInstance(capW, capH, PixelFormat.RGBA_8888, 2)
        imageReader?.setOnImageAvailableListener({ reader ->
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (!overlayVisible) return@setOnImageAvailableListener
                val now = System.currentTimeMillis()
                // Throttle to ~7 fps for low heat & great responsiveness
                if (now - lastAnalyzeMs < 140L) return@setOnImageAvailableListener
                lastAnalyzeMs = now

                val detector = poseLandmarker ?: return@setOnImageAvailableListener
                val plane = image.planes[0]
                val buffer: ByteBuffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val rowPadding = rowStride - pixelStride * image.width

                val bmp = Bitmap.createBitmap(
                    image.width + rowPadding / pixelStride,
                    image.height,
                    Bitmap.Config.ARGB_8888
                )
                bmp.copyPixelsFromBuffer(buffer)
                val cropped = Bitmap.createBitmap(bmp, 0, 0, image.width, image.height)
                if (cropped != bmp) bmp.recycle()

                val mpImage = BitmapImageBuilder(cropped).build()
                val result = detector.detect(mpImage)
                cropped.recycle()

                val poses = result.landmarks()
                if (poses.isNotEmpty()) {
                    val lm = poses[0]
                    skeletonView?.updateLandmarks(lm)
                    if (now - lastTipUpdateMs > 900L) {
                        val advice = PoseRuleEngine.analyze(lm, presetIdx)
                        mainHandler.post {
                            tvMetrics?.text = advice.metrics
                            tvTip?.text = advice.tip
                            tvScript?.text = advice.script
                        }
                        lastTipUpdateMs = now
                    }
                } else {
                    skeletonView?.updateLandmarks(emptyList())
                }
            } catch (_: Exception) {
            } finally {
                image.close()
            }
        }, workerHandler)

        virtualDisplay = projection.createVirtualDisplay(
            "PoseCoachCapture",
            capW,
            capH,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            imageReader?.surface,
            null,
            workerHandler
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "取景教练悬浮服务", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, PoseOverlayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_camera_coach)
            .setContentTitle("取景教练运行中")
            .setContentText("打开系统原相机即可看到实时摆姿提示")
            .setContentIntent(openApp)
            .addAction(0, "关闭", stopIntent)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        isRunning = false
        try { skeletonView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        try { pillView?.let { windowManager.removeView(it) } } catch (_: Exception) {}
        virtualDisplay?.release()
        imageReader?.close()
        mediaProjection?.stop()
        poseLandmarker?.close()
        workerThread?.quitSafely()
        super.onDestroy()
    }
}
