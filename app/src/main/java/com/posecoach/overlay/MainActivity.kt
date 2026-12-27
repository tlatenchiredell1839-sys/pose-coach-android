package com.posecoach.overlay

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_AUTO_START = "auto_start"
    }

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvA11yStatus: TextView
    private lateinit var tvServiceStatus: TextView
    private lateinit var btnToggleCoach: Button

    private val screenCaptureLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            startOverlayService(result.resultCode, result.data)
            Toast.makeText(this, "取景教练已开启！现在打开原相机开拍吧～", Toast.LENGTH_SHORT).show()
            launchStockCamera()
        } else {
            // Even if user declines screen capture, still allow manual floating coaching pill!
            startOverlayService(Activity.RESULT_CANCELED, null)
            Toast.makeText(this, "未授予画面识别，已开启手动摆姿提示模式", Toast.LENGTH_SHORT).show()
        }
        refreshStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvA11yStatus = findViewById(R.id.tvA11yStatus)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        btnToggleCoach = findViewById(R.id.btnToggleCoach)

        btnToggleCoach.setOnClickListener {
            if (PoseOverlayService.isRunning) {
                stopService(Intent(this, PoseOverlayService::class.java))
                refreshStatus()
            } else {
                requestStartCoach()
            }
        }

        findViewById<Button>(R.id.btnOpenCamera).setOnClickListener { launchStockCamera() }

        findViewById<Button>(R.id.btnOverlayPerm).setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        findViewById<Button>(R.id.btnA11yPerm).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }

        if (intent?.getBooleanExtra(EXTRA_AUTO_START, false) == true && !PoseOverlayService.isRunning) {
            requestStartCoach()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun requestStartCoach() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启「悬浮窗显示在其他应用上层」权限", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
            return
        }
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        screenCaptureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun startOverlayService(resultCode: Int, data: Intent?) {
        val svcIntent = Intent(this, PoseOverlayService::class.java).apply {
            action = PoseOverlayService.ACTION_START
            putExtra(PoseOverlayService.EXTRA_RESULT_CODE, resultCode)
            if (data != null) putExtra(PoseOverlayService.EXTRA_RESULT_DATA, data)
        }
        ContextCompat.startForegroundService(this, svcIntent)
    }

    private fun launchStockCamera() {
        val camIntent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(camIntent)
        } catch (_: Exception) {
            Toast.makeText(this, "请手动打开手机自带相机 App", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (hasOverlay) "悬浮窗权限：✅ 已开启" else "悬浮窗权限：⚠️ 未开启（必开）"
        tvA11yStatus.text = if (PoseAccessibilityService.isRunning) {
            "无障碍自动感应：✅ 已开启（打开相机自动弹）"
        } else {
            "无障碍自动感应：○ 未开启（可选）"
        }
        val running = PoseOverlayService.isRunning
        tvServiceStatus.text = if (running) "悬浮教练服务：🟢 运行中" else "悬浮教练服务：未开启"
        btnToggleCoach.text = if (running) "关闭取景教练" else "一键开启取景教练（含识别）"
    }
}
