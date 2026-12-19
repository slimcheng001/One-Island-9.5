package com.oneisland

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.oneisland.core.tasks.NotificationSourceSettings
import com.oneisland.core.tasks.TaskRepository
import com.oneisland.overlay.IslandOverlayService

class MainActivity : Activity() {
    private lateinit var summary: TextView
    private lateinit var sourceList: LinearLayout
    private lateinit var sourceSettings: NotificationSourceSettings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sourceSettings = NotificationSourceSettings(this)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 36, 36, 36) }
        layout.addView(TextView(this).apply { text = "One Island 9.5\\n版本 0.3.4 · 开发预览"; textSize = 24f })
        summary = TextView(this).apply { textSize = 16f; setPadding(0, 20, 0, 20) }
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
        layout.addView(TextView(this).apply {
            text = "\\n通知来源白名单\\n勾选后才会将该应用通知识别为任务。默认关闭。"
            textSize = 18f
        })
        sourceList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(sourceList, ViewGroup.LayoutParams(-1, -2)) }
        layout.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        layout.addView(Button(this).apply { text = "刷新应用列表"; setOnClickListener { populateSources() } })
        setContentView(layout)
        refreshSummary()
        populateSources()
    }

    override fun onResume() { super.onResume(); if (::summary.isInitialized) refreshSummary() }

    private fun populateSources() {
        sourceList.removeAllViews()
        val pm = packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.applicationInfo }
            .distinctBy { it.packageName }
            .filter { it.packageName != packageName }
            .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }
        apps.forEach { app ->
            val packageName = app.packageName
            val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(packageName)
            sourceList.addView(CheckBox(this).apply {
                text = "$label\\n$packageName"
                isChecked = sourceSettings.isEnabled(packageName)
                setOnCheckedChangeListener { _, checked -> sourceSettings.setEnabled(packageName, checked) }
                textSize = 14f
                setPadding(0, 8, 0, 8)
            })
        }
        if (apps.isEmpty()) sourceList.addView(TextView(this).apply { text = "没有发现可启动应用。请点击刷新，或确认系统应用列表可见。" })
    }

    private fun refreshSummary() {
        val tasks = runCatching { TaskRepository(this).all() }.getOrDefault(emptyList())
        val active = tasks.count { it.lifecycle.name == "ACTIVE" }
        summary.text = "当前任务：$active\\n历史任务：${tasks.size - active}\\n已启用通知来源：${sourceSettings.enabledPackages().size}\\n\\n先授权通知访问，再开启悬浮窗。"
    }
}
