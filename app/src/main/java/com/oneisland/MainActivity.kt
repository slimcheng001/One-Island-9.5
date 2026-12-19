package com.oneisland

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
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
import com.oneisland.core.tasks.UserLifecycle
import com.oneisland.overlay.IslandOverlayService
import com.oneisland.notifications.IslandNotificationListener

class MainActivity : Activity() {
    private lateinit var summary: TextView
    private lateinit var sourceList: LinearLayout
    private lateinit var sourceSettings: NotificationSourceSettings

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sourceSettings = NotificationSourceSettings(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
        }
        layout.addView(TextView(this).apply {
            text = "One Island 9.5\\n版本 ${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "开发版"} · 开发预览"
            textSize = 24f
        })
        summary = TextView(this).apply { textSize = 16f; setPadding(0, 20, 0, 20) }
        layout.addView(summary)

        layout.addView(Button(this).apply {
            text = "检查通知访问权限"
            setOnClickListener {
                if (notificationAccessEnabled()) {
                    refreshSummary()
                    android.widget.Toast.makeText(this@MainActivity, "通知访问已授权", android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }
            }
        })
        layout.addView(Button(this).apply {
            text = "授权通知访问设置"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        })
        layout.addView(Button(this).apply {
            text = "授权悬浮窗"
            setOnClickListener { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) }
        })
        layout.addView(Button(this).apply {
            text = "启动灵动岛悬浮窗"
            setOnClickListener {
                if (Settings.canDrawOverlays(this@MainActivity)) {
                    runCatching { startService(Intent(this@MainActivity, IslandOverlayService::class.java)) }
                        .onFailure { android.widget.Toast.makeText(this@MainActivity, "启动失败：${it.message}", android.widget.Toast.LENGTH_LONG).show() }
                } else {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                }
            }
        })
        layout.addView(Button(this).apply {
            text = "关闭灵动岛悬浮窗"
            setOnClickListener { stopService(Intent(this@MainActivity, IslandOverlayService::class.java)) }
        })
        layout.addView(Button(this).apply {
            text = "查看历史任务 / 恢复已关闭任务"
            setOnClickListener { showTaskHistory() }
        })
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

    override fun onResume() {
        super.onResume()
        if (::summary.isInitialized) refreshSummary()
    }

    private fun notificationAccessEnabled(): Boolean {
        val expected = ComponentName(this, IslandNotificationListener::class.java)
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
    }

    private fun showTaskHistory() {
        val repository = TaskRepository(this)
        val history = repository.history()
        if (history.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("历史任务")
                .setMessage("目前没有已完成或已关闭的任务。收到通知后，完成或关闭任务就会出现在这里。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val labels = history.map { task ->
            val status = when (task.lifecycle) {
                UserLifecycle.COMPLETED -> "已完成"
                UserLifecycle.DISMISSED -> "已关闭"
                UserLifecycle.ACTIVE -> "进行中"
            }
            "$status · ${task.title} · ${task.progress.name}" +
                (task.pickupCode?.let { " · 取餐码：$it" } ?: "")
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("历史任务（点击管理）")
            .setItems(labels) { _, index ->
                val task = history[index]
                AlertDialog.Builder(this)
                    .setTitle(task.title)
                    .setMessage("状态：${task.progress.name}\\n详情：${task.details}\\n取餐码：${task.pickupCode ?: "暂无"}")
                    .setPositiveButton("恢复到灵动岛") { _, _ ->
                        repository.updateLifecycle(task.id, UserLifecycle.ACTIVE, System.currentTimeMillis())
                        refreshSummary()
                        android.widget.Toast.makeText(this, "任务已恢复，请确认悬浮窗已启动", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("永久删除") { _, _ ->
                        repository.delete(task.id)
                        refreshSummary()
                    }
                    .setNeutralButton("返回", null)
                    .show()
            }
            .setPositiveButton("关闭", null)
            .show()
    }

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
            val sourcePackage = app.packageName
            val label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(sourcePackage)
            sourceList.addView(CheckBox(this).apply {
                text = "$label\\n$sourcePackage"
                isChecked = sourceSettings.isEnabled(sourcePackage)
                setOnCheckedChangeListener { _, checked -> sourceSettings.setEnabled(sourcePackage, checked); refreshSummary() }
                textSize = 14f
                setPadding(0, 8, 0, 8)
            })
        }
        if (apps.isEmpty()) sourceList.addView(TextView(this).apply {
            text = "没有发现可启动应用。请点击刷新，或确认系统应用列表可见。"
        })
    }

    private fun refreshSummary() {
        val tasks = runCatching { TaskRepository(this).all() }.getOrDefault(emptyList())
        val active = tasks.count { it.lifecycle.name == "ACTIVE" }
        val listenerStatus = if (notificationAccessEnabled()) "已授权" else "未授权"
        val overlayStatus = if (Settings.canDrawOverlays(this)) "已授权" else "未授权"
        summary.text = "通知访问：$listenerStatus\\n悬浮窗权限：$overlayStatus\\n当前任务：$active\\n历史任务：${tasks.size - active}\\n已启用通知来源：${sourceSettings.enabledPackages().size}\\n\\n建议：先开启通知访问和悬浮窗权限，再选择要读取的应用。"
    }
}
