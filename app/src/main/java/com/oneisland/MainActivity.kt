package com.oneisland

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.oneisland.core.tasks.TaskRepository
import com.oneisland.overlay.IslandOverlayService

class MainActivity : Activity() {
    private lateinit var summary: TextView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 48, 36, 36) }
        layout.addView(TextView(this).apply { text = "One Island 9.5\n版本 0.3.2 · 开发预览"; textSize = 24f })
        summary = TextView(this).apply { textSize = 16f; setPadding(0, 24, 0, 24) }
        layout.addView(summary)
        layout.addView(Button(this).apply { text = "授权通知访问"; setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) } })
        layout.addView(Button(this).apply { text = "授权悬浮窗"; setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } })
        layout.addView(Button(this).apply {
            text = "启动灵动岛悬浮窗"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) startService(Intent(this@MainActivity, IslandOverlayService::class.java))
                else startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            }
        })
        layout.addView(Button(this).apply { text = "关闭灵动岛悬浮窗"; setOnClickListener { stopService(Intent(this@MainActivity, IslandOverlayService::class.java)) } })
        setContentView(layout)
        refreshSummary()
    }
    override fun onResume() { super.onResume(); refreshSummary() }
    private fun refreshSummary() {
        val tasks = runCatching { TaskRepository(this).all() }.getOrDefault(emptyList())
        val active = tasks.count { it.lifecycle.name == "ACTIVE" }
        summary.text = "当前任务：$active\n历史任务：${tasks.size - active}\n\n先授权通知访问，再开启悬浮窗。"
    }
}
