package com.oneisland.overlay

import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.oneisland.core.tasks.TaskRepository

/**
 * Minimal floating pill preview. This first iteration displays active task count;
 * task cards, gestures, app-brand styling and lifecycle controls are next.
 */
class IslandOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var pill: TextView? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        pill = TextView(this).apply {
            text = "One Island · 0"
            textSize = 14f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(36, 20, 36, 20)
            setBackgroundColor(0xFF202124.toInt())
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 48
        }
        runCatching { windowManager?.addView(pill, params) }
        refreshCount()
    }

    private fun refreshCount() {
        val count = runCatching { TaskRepository(this).active().size }.getOrDefault(0)
        pill?.text = "One Island · $count"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        refreshCount()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { pill?.let { windowManager?.removeView(it) } }
        pill = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
