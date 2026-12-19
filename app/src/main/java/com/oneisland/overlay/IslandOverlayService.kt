package com.oneisland.overlay

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import com.oneisland.core.tasks.OrderTask
import com.oneisland.core.tasks.TaskRepository
import com.oneisland.core.tasks.BrandResolver

/** Floating pill with tap-to-expand active task summaries; refreshes on task broadcast. */
class IslandOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var pill: TextView? = null
    private var expanded = false
    private var params: WindowManager.LayoutParams? = null
    private val taskChanged = android.content.BroadcastReceiver { _, _ -> refresh() }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(taskChanged, android.content.IntentFilter(ACTION_TASKS_CHANGED), RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(taskChanged, android.content.IntentFilter(ACTION_TASKS_CHANGED))
        pill = TextView(this).apply {
            textSize = 14f; setTextColor(Color.WHITE); setPadding(32, 20, 32, 20)
            setBackgroundColor(Color.rgb(28, 29, 32))
            setOnClickListener { expanded = !expanded; refresh() }
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 48 }
        runCatching { windowManager?.addView(pill, params) }
        refresh()
    }

    private fun refresh() {
        val tasks = runCatching { TaskRepository(this).active().take(5) }.getOrDefault(emptyList())
        pill?.text = if (!expanded) "One Island · ${tasks.size}  ▾" else buildString {
            append("One Island · 活跃任务  ▴\n")
            if (tasks.isEmpty()) append("暂无任务")
            tasks.forEach { append("\n").append(taskLine(it)) }
            append("\n\n点击收起")
        }
        params?.let { runCatching { windowManager?.updateViewLayout(pill, it) } }
    }

    private fun taskLine(task: OrderTask): String {
        val code = task.pickupCode?.let { " · 取餐码 $it" }.orEmpty()
        val status = when (task.progress.name) {
            "READY_FOR_PICKUP" -> "可取餐"; "PICKED_UP" -> "已取餐"; "PREPARING" -> "制作中"
            "CONFIRMED" -> "已确认"; "PLACED" -> "已下单"; "DELIVERED" -> "已送达"; "CANCELLED" -> "已取消"
            else -> "更新中"
        }
        return "• ${task.title.take(24)}\n  $status$code"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { refresh(); return START_STICKY }
    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 33) runCatching { unregisterReceiver(taskChanged) } else runCatching { unregisterReceiver(taskChanged) }
        runCatching { pill?.let { windowManager?.removeView(it) } }
        pill = null; super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null

    companion object { const val ACTION_TASKS_CHANGED = "com.oneisland.action.TASKS_CHANGED" }
}
