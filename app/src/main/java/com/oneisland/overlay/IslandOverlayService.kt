package com.oneisland.overlay

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.oneisland.core.tasks.BrandResolver
import com.oneisland.core.tasks.OrderTask
import com.oneisland.core.tasks.TaskRepository
import com.oneisland.core.tasks.UserLifecycle

/** Floating island with active task cards and per-task lifecycle actions. */
class IslandOverlayService : Service() {
    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var expanded = false
    private val taskChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_TASKS_CHANGED) refresh()
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) { stopSelf(); return }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val filter = IntentFilter(ACTION_TASKS_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(taskChanged, filter, RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(taskChanged, filter)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 14, 18, 14)
            background = GradientDrawable().apply { setColor(Color.rgb(22, 24, 29)); cornerRadius = 48f }
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else WindowManager.LayoutParams.TYPE_PHONE
        params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 48 }
        runCatching { windowManager?.addView(root, params) }
        refresh()
    }

    private fun refresh() {
        val container = root ?: return
        container.removeAllViews()
        val repository = TaskRepository(this)
        val tasks = repository.active().take(5)
        val header = TextView(this).apply {
            text = if (expanded) "● One Island  ·  ${tasks.size} 项  ▴" else "● One Island  ·  ${tasks.size} 项  ▾"
            textSize = 14f; setTextColor(Color.WHITE); setPadding(20, 12, 20, 12)
            setOnClickListener { expanded = !expanded; refresh() }
        }
        container.addView(header)
        if (expanded) {
            val scroll = ScrollView(this)
            val cards = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            if (tasks.isEmpty()) cards.addView(label("还没有活动任务"))
            tasks.forEach { task ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(18, 14, 18, 14)
                    background = GradientDrawable().apply { setColor(Color.rgb(43, 46, 53)); cornerRadius = 28f }
                }
                val brand = BrandResolver.resolve(task.sourcePackage)
                card.addView(label("${brand.mark} ${brand.label}"))
                card.addView(label(task.title.take(32)))
                card.addView(label("状态：${statusText(task)}"))
                task.pickupCode?.let { card.addView(label("取餐码：$it")) }
                card.addView(label(task.details.take(150)))
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                actions.addView(action("完成") { repository.updateLifecycle(task.id, UserLifecycle.COMPLETED, System.currentTimeMillis()); refresh() })
                actions.addView(action("关闭") { repository.updateLifecycle(task.id, UserLifecycle.DISMISSED, System.currentTimeMillis()); refresh() })
                card.addView(actions)
                cards.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 })
            }
            scroll.addView(cards)
            container.addView(scroll, LinearLayout.LayoutParams(320, 420))
            container.addView(action("收起") { expanded = false; refresh() })
        }
        params?.let { runCatching { windowManager?.updateViewLayout(container, it) } }
    }

    private fun label(value: String) = TextView(this).apply { text = value; textSize = 13f; setTextColor(Color.WHITE); setPadding(4, 5, 4, 5) }
    private fun action(title: String, callback: () -> Unit) = Button(this).apply { text = title; setOnClickListener { callback() } }
    private fun statusText(task: OrderTask) = when (task.progress.name) {
        "READY_FOR_PICKUP" -> "可取餐"; "PICKED_UP" -> "已取餐"; "PREPARING" -> "制作中"; "CONFIRMED" -> "已确认"
        "PLACED" -> "已下单"; "DELIVERED" -> "已送达"; "CANCELLED" -> "已取消"; else -> "更新中"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int { refresh(); return START_STICKY }
    override fun onDestroy() {
        runCatching { unregisterReceiver(taskChanged) }
        runCatching { root?.let { windowManager?.removeView(it) } }
        root = null; super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object { const val ACTION_TASKS_CHANGED = "com.oneisland.action.TASKS_CHANGED" }
}
