package com.oneisland

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.diagnostics.ListenerRuntime
import com.oneisland.core.events.CloseReason
import com.oneisland.core.events.EventPolicy
import com.oneisland.core.events.EventRepository
import com.oneisland.core.events.IslandEvent
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.MediaAction
import com.oneisland.core.events.PlaybackStatus
import com.oneisland.core.settings.AppSettings
import com.oneisland.core.tasks.NotificationSourceSettings
import com.oneisland.core.util.TimeFormat
import com.oneisland.media.MediaSessionRegistry
import com.oneisland.notifications.EventNotificationPublisher
import com.oneisland.notifications.LiveNotificationRuntime
import com.oneisland.notifications.LiveNotificationState
import com.oneisland.ui.AppIcons
import com.oneisland.ui.EventUi
import com.oneisland.ui.IslandColors
import com.oneisland.ui.IslandLogoView
import com.oneisland.ui.IslandSwitch
import com.oneisland.ui.SystemPermissions
import com.oneisland.ui.Ui
import java.text.Collator
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
private const val TAB_HOME = 0
private const val TAB_SOURCES = 1
private const val TAB_HISTORY = 2
private const val TAB_DIAGNOSTICS = 3
private const val REQ_POST_NOTIFICATIONS = 950
private const val MAX_VISIBLE_ACTIVE_ROWS = 3
private const val UI_PREFS = "one_island_ui_state_v1"
private const val KEY_POST_NOTIFICATIONS_ASKED = "post_notifications_asked"

/** Main control center: permissions, system live-activity notifications, events, sources, history and diagnostics. */
class MainActivity : Activity() {
    private lateinit var appSettings: AppSettings
    private lateinit var sourceSettings: NotificationSourceSettings
    private lateinit var diagnostics: DiagnosticsStore
    private val repository: EventRepository by lazy { EventRepository(applicationContext) }
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val uiHandler = Handler(Looper.getMainLooper())

    private lateinit var root: LinearLayout
    private lateinit var pageScroll: ScrollView
    private lateinit var pageHost: LinearLayout
    private lateinit var navItems: List<TabItem>
    private var currentTab = TAB_HOME
    private var versionName = "1.0.0"
    private var receiverRegistered = false
    private var lastPermissions: PermissionSnapshot? = null
    private var backCallback: OnBackInvokedCallback? = null
    private val artworkCache = LruCache<String, Bitmap>(8)

    private var sourceEntries: List<SourceEntry>? = null
    private var sourceLoadError: String? = null
    private var sourceQuery = ""
    private var sourceLoadGeneration = 0
    private var sourceListContainer: LinearLayout? = null
    private var sourceCountLabel: TextView? = null
    private var sourceModeNote: TextView? = null

    private data class TabItem(
        val index: Int,
        val container: LinearLayout,
        val icon: ImageView,
        val label: TextView
    )

    private data class SourceEntry(val packageName: String, val label: String)

    private data class PermissionSnapshot(
        val listenerAccess: Boolean,
        val postNotifications: Boolean,
        val promotionAllowed: Boolean,
        val liveUpdatesSupported: Boolean,
        val batteryUnrestricted: Boolean
    )

    private val eventsRefreshRunnable = Runnable {
        if (currentTab != TAB_SOURCES) showTab(currentTab, preserveScroll = true)
    }

    private val runtimeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                AppActions.LISTENER_STATE_CHANGED -> {
                    if (currentTab == TAB_HOME || currentTab == TAB_DIAGNOSTICS) {
                        showTab(currentTab, preserveScroll = true)
                    }
                }
                AppActions.EVENTS_CHANGED -> {
                    uiHandler.removeCallbacks(eventsRefreshRunnable)
                    uiHandler.postDelayed(eventsRefreshRunnable, 300L)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appSettings = AppSettings(this)
        sourceSettings = NotificationSourceSettings(this)
        diagnostics = DiagnosticsStore(this)
        versionName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "1.0.0"
        configureWindow()
        buildRoot()
        setContentView(root)
        applySystemBarAppearance()
        registerBackCallback()
        root.requestApplyInsets()
        showTab(TAB_HOME, preserveScroll = false)
    }

    override fun onResume() {
        super.onResume()
        applySystemBarAppearance()
        registerRuntimeReceiver()
        reconcileLiveNotification()
        val snapshot = readPermissions()
        val previous = lastPermissions
        lastPermissions = snapshot
        if (previous != null) {
            guidanceAfter(previous, snapshot)?.let { showToast(it) }
        }
        showTab(currentTab, preserveScroll = true)
    }

    override fun onPause() {
        unregisterRuntimeReceiver()
        super.onPause()
    }

    override fun onDestroy() {
        unregisterRuntimeReceiver()
        unregisterBackCallback()
        uiHandler.removeCallbacksAndMessages(null)
        executor.shutdownNow()
        super.onDestroy()
    }

    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Used on API < 33. On API 33+ the OnBackInvokedCallback below handles back so
        // predictive back and gesture navigation stay consistent with targetSdk 36.
        handleBack()
    }

    private fun registerBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        val callback = OnBackInvokedCallback { handleBack() }
        backCallback = callback
        onBackInvokedDispatcher.registerOnBackInvokedCallback(
            OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            callback
        )
    }

    private fun unregisterBackCallback() {
        if (Build.VERSION.SDK_INT < 33) return
        backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        backCallback = null
    }

    private fun handleBack() {
        if (currentTab != TAB_HOME) {
            hideKeyboard()
            showTab(TAB_HOME, preserveScroll = false)
        } else {
            finish()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_POST_NOTIFICATIONS) return
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (granted) {
            EventNotificationPublisher.sync(applicationContext, clearDismissal = true)
            showToast("系统通知权限已开启，实时活动将以系统通知显示")
        } else {
            showToast("系统通知权限未开启：One Island 无法发布实时活动通知")
        }
        lastPermissions = readPermissions()
        showTab(currentTab, preserveScroll = true)
    }

    // -- window and root ------------------------------------------------------

    private fun configureWindow() {
        @Suppress("DEPRECATION")
        window.statusBarColor = Color.TRANSPARENT
        @Suppress("DEPRECATION")
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
    }

    /**
     * Must run after setContentView: calling Window.getInsetsController() before
     * the decor view exists throws NullPointerException on Android 15/16.
     */
    private fun applySystemBarAppearance() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        runCatching {
            window.decorView.windowInsetsController?.setSystemBarsAppearance(
                0,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
        }
    }

    private fun buildRoot() {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.gradient(
                intArrayOf(0xFF0D1831.toInt(), IslandColors.BG, IslandColors.BG_DEEP),
                GradientDrawable.Orientation.TOP_BOTTOM,
                0f
            )
        }
        root = outer
        outer.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom
                )
            }
            insets
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(8))
        }
        header.addView(IslandLogoView(this), lp(40, 40))
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleColumn.addView(
            Ui.textView(this, "ONE ISLAND 9.5", 10f, IslandColors.PRIMARY, "medium", 1).apply {
                letterSpacing = 0.18f
            }
        )
        titleColumn.addView(
            Ui.textView(this, "灵动岛控制中心", 19f, IslandColors.TEXT, "bold", 1),
            lp(WRAP, WRAP, top = 1)
        )
        header.addView(titleColumn, lp(0, WRAP, 1f, ms = 10))
        header.addView(
            Ui.pill(
                this,
                "v$versionName",
                IslandColors.TEXT_SECONDARY,
                IslandColors.alpha(IslandColors.TEXT, 0.06f),
                sizeSp = 10f,
                paddingH = 9,
                paddingV = 5,
                strokeColor = IslandColors.alpha(IslandColors.TEXT, 0.08f)
            )
        )
        outer.addView(header, lp(MATCH, WRAP))

        pageScroll = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
        }
        pageHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(24))
        }
        pageScroll.addView(pageHost, FrameLayout.LayoutParams(MATCH, WRAP))
        outer.addView(pageScroll, lp(MATCH, 0, 1f))

        val navWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(IslandColors.alpha(IslandColors.SURFACE, 0.98f), 0f)
        }
        navWrap.addView(Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.07f)), lp(MATCH, 1))
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(5), dp(8), dp(5))
        }
        navItems = listOf(
            createTab(TAB_HOME, R.drawable.ic_home, "概览"),
            createTab(TAB_SOURCES, R.drawable.ic_apps, "来源"),
            createTab(TAB_HISTORY, R.drawable.ic_history, "历史"),
            createTab(TAB_DIAGNOSTICS, R.drawable.ic_diagnostics, "诊断")
        )
        navItems.forEach { navRow.addView(it.container, lp(0, 58, 1f)) }
        navWrap.addView(navRow, lp(MATCH, WRAP))
        outer.addView(navWrap, lp(MATCH, WRAP))
    }

    private fun createTab(index: Int, iconRes: Int, title: String): TabItem {
        val icon = Ui.iconView(this, iconRes, IslandColors.TEXT_TERTIARY, 22)
        val label = Ui.textView(this, title, 10.5f, IslandColors.TEXT_TERTIARY, "medium", 1).apply {
            gravity = Gravity.CENTER
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(4))
            contentDescription = title
            setOnClickListener {
                if (currentTab != index) showTab(index, preserveScroll = false)
            }
            addView(icon, lp(22, 22))
            addView(label, lp(WRAP, WRAP, top = 3))
        }
        return TabItem(index, container, icon, label)
    }

    private fun updateNav() {
        navItems.forEach { item ->
            val selected = item.index == currentTab
            item.icon.imageTintList = ColorStateList.valueOf(
                if (selected) IslandColors.PRIMARY else IslandColors.TEXT_TERTIARY
            )
            item.label.setTextColor(if (selected) IslandColors.PRIMARY else IslandColors.TEXT_TERTIARY)
            val bg = if (selected) {
                Ui.rounded(IslandColors.alpha(IslandColors.PRIMARY, 0.14f), dp(16).toFloat())
            } else {
                Ui.rounded(Color.TRANSPARENT, dp(16).toFloat())
            }
            item.container.background = Ui.ripple(bg, 0x22FFFFFF)
        }
    }

    // -- tab routing ----------------------------------------------------------

    private fun showTab(index: Int, preserveScroll: Boolean) {
        if (index !in TAB_HOME..TAB_DIAGNOSTICS) return
        if (index != currentTab) hideKeyboard()
        val previousScroll = pageScroll.scrollY
        currentTab = index
        updateNav()
        pageHost.removeAllViews()
        sourceListContainer = null
        sourceCountLabel = null
        sourceModeNote = null
        when (index) {
            TAB_HOME -> buildHomePage()
            TAB_SOURCES -> buildSourcesPage()
            TAB_HISTORY -> buildHistoryPage()
            TAB_DIAGNOSTICS -> buildDiagnosticsPage()
        }
        if (preserveScroll) {
            pageScroll.post { pageScroll.scrollTo(0, previousScroll) }
        } else {
            pageScroll.scrollTo(0, 0)
        }
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.hideSoftInputFromWindow(pageScroll.windowToken, 0)
        currentFocus?.clearFocus()
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private fun registerRuntimeReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(AppActions.EVENTS_CHANGED)
            addAction(AppActions.LISTENER_STATE_CHANGED)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(runtimeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(runtimeReceiver, filter)
        }
        receiverRegistered = true
    }

    private fun unregisterRuntimeReceiver() {
        if (!receiverRegistered) return
        runCatching { unregisterReceiver(runtimeReceiver) }
        receiverRegistered = false
    }

    // -- permission helpers ---------------------------------------------------

    private fun readPermissions(): PermissionSnapshot {
        val liveUpdatesSupported = SystemPermissions.supportsLiveUpdates()
        return PermissionSnapshot(
            listenerAccess = SystemPermissions.hasNotificationListenerAccess(this),
            postNotifications = SystemPermissions.canPostSystemNotifications(this),
            promotionAllowed = liveUpdatesSupported && SystemPermissions.canPostPromotedNotifications(this),
            liveUpdatesSupported = liveUpdatesSupported,
            batteryUnrestricted = SystemPermissions.isIgnoringBatteryOptimizations(this)
        )
    }

    private fun guidanceAfter(previous: PermissionSnapshot, current: PermissionSnapshot): String? {
        if (!previous.listenerAccess && current.listenerAccess) {
            return when {
                !current.postNotifications -> "通知访问已开启，下一步：允许系统通知"
                current.liveUpdatesSupported && !current.promotionAllowed ->
                    "通知访问已开启。建议开启实时更新（Live Updates），让实时活动显示在状态栏/灵动岛"
                else -> "通知访问已开启，实时活动会自动显示为系统通知"
            }
        }
        if (!previous.postNotifications && current.postNotifications) {
            return if (current.liveUpdatesSupported && !current.promotionAllowed) {
                "系统通知已允许，下一步：开启实时更新（Live Updates）"
            } else {
                "系统通知已允许，One Island 可以发布实时活动通知了"
            }
        }
        if (!previous.promotionAllowed && current.promotionAllowed && current.liveUpdatesSupported) {
            return "实时更新（Live Updates）已允许，实时活动可显示在状态栏或系统灵动岛"
        }
        return null
    }

    private fun requestPostNotificationsOrSettings() {
        if (Build.VERSION.SDK_INT >= 33 && !SystemPermissions.hasPostNotifications(this)) {
            val prefs = getSharedPreferences(UI_PREFS, MODE_PRIVATE)
            if (!prefs.getBoolean(KEY_POST_NOTIFICATIONS_ASKED, false)) {
                prefs.edit().putBoolean(KEY_POST_NOTIFICATIONS_ASKED, true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_POST_NOTIFICATIONS)
                return
            }
        }
        SystemPermissions.openAppNotificationSettings(this)
    }

    /** Keeps the posted system notification consistent with persisted events and settings. */
    private fun reconcileLiveNotification(clearDismissal: Boolean = false) {
        runCatching { EventNotificationPublisher.sync(applicationContext, clearDismissal) }
            .onFailure { diagnostics.recordError("同步实时活动通知失败：${it.javaClass.simpleName}") }
    }

    private fun resyncLiveNotification(clearDismissal: Boolean, message: String? = null) {
        reconcileLiveNotification(clearDismissal)
        message?.let(::showToast)
        showTab(currentTab, preserveScroll = true)
    }

    private fun notifySettingsChanged() {
        sendBroadcast(Intent(AppActions.SETTINGS_CHANGED).setPackage(packageName))
    }

    // -- home page ------------------------------------------------------------

    private fun buildHomePage() {
        val now = System.currentTimeMillis()
        val events = visibleActiveEvents(now)
        val permissions = readPermissions()
        val nowPlaying = events.firstOrNull { it.type == IslandEventType.MUSIC }
        val feedEvents = events.filter { it.type != IslandEventType.MUSIC }
        pageHost.addView(buildHero(events, permissions, now), lp(MATCH, WRAP))
        pageHost.addView(buildSetupCard(permissions), lp(MATCH, WRAP, top = 14))
        pageHost.addView(buildNotificationCard(permissions), lp(MATCH, WRAP, top = 14))
        if (nowPlaying != null) {
            pageHost.addView(buildNowPlayingCard(nowPlaying), lp(MATCH, WRAP, top = 14))
        }
        pageHost.addView(buildActiveCard(feedEvents, now), lp(MATCH, WRAP, top = 14))
        pageHost.addView(buildPreferencesCard(), lp(MATCH, WRAP, top = 14))
        pageHost.addView(buildPrivacyCard(), lp(MATCH, WRAP, top = 14))
        pageHost.addView(
            Ui.textView(
                this,
                "One Island 9.5 · v$versionName · 本地处理 · 无网络权限",
                10f,
                IslandColors.TEXT_TERTIARY,
                maxLines = 2
            ).apply { gravity = Gravity.CENTER },
            lp(MATCH, WRAP, top = 16)
        )
    }

    private fun hasNotificationSources(): Boolean =
        sourceSettings.allowAll || sourceSettings.enabledPackages().isNotEmpty()

    private fun buildHero(
        events: List<IslandEvent>,
        permissions: PermissionSnapshot,
        now: Long
    ): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = Ui.gradient(
                intArrayOf(0xFF193E8C.toInt(), 0xFF36227A.toInt(), 0xFF1B1D53.toInt()),
                GradientDrawable.Orientation.TL_BR,
                dp(28).toFloat(),
                IslandColors.alpha(Color.WHITE, 0.14f),
                dp(1).toFloat()
            )
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            Ui.textView(this, "DYNAMIC ISLAND ASSISTANT", 9.5f, IslandColors.alpha(Color.WHITE, 0.72f), "medium", 1).apply {
                letterSpacing = 0.12f
            },
            lp(0, WRAP, 1f)
        )
        val statusText: String
        val statusColor: Int
        when {
            !permissions.listenerAccess || !permissions.postNotifications || !hasNotificationSources() -> {
                statusText = "待配置"
                statusColor = IslandColors.WARNING
            }
            !appSettings.liveNotificationsEnabled && !appSettings.generalSystemNotificationsEnabled -> {
                statusText = "已暂停"
                statusColor = IslandColors.TEXT_SECONDARY
            }
            appSettings.liveNotificationsEnabled && permissions.liveUpdatesSupported && permissions.promotionAllowed -> {
                statusText = "实时更新"
                statusColor = IslandColors.SUCCESS
            }
            else -> {
                statusText = "系统通知"
                statusColor = IslandColors.PRIMARY
            }
        }
        top.addView(
            Ui.pill(
                this,
                statusText,
                Color.WHITE,
                IslandColors.alpha(statusColor, 0.34f),
                sizeSp = 10f,
                paddingH = 9,
                paddingV = 4,
                weight = "medium",
                strokeColor = IslandColors.alpha(Color.WHITE, 0.16f)
            )
        )
        card.addView(top, lp(MATCH, WRAP))
        card.addView(
            Ui.textView(this, "通知、音乐与行程，\n一岛掌握。", 22.5f, Color.WHITE, "bold", 2, 1.05f),
            lp(MATCH, WRAP, top = 10)
        )
        card.addView(
            Ui.textView(
                this,
                "系统通知 · 实时活动 · 取餐码 · 导航提示",
                12f,
                IslandColors.alpha(Color.WHITE, 0.78f),
                maxLines = 1
            ),
            lp(MATCH, WRAP, top = 5)
        )
        card.addView(buildMiniIsland(events, permissions, now), lp(MATCH, WRAP, top = 13))
        val stats = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val historyCount = repository.history(now).size
        val sourceCount = if (sourceSettings.allowAll) "全部" else sourceSettings.enabledPackages().size.toString()
        stats.addView(heroStat("活动事件", events.size.toString()), lp(0, WRAP, 1f))
        stats.addView(heroStat("历史记录", historyCount.toString()), lp(0, WRAP, 1f))
        stats.addView(heroStat("通知来源", sourceCount), lp(0, WRAP, 1f))
        card.addView(stats, lp(MATCH, WRAP, top = 13))
        return card
    }

    private fun heroStat(label: String, value: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(Ui.textView(this@MainActivity, value, 16.5f, Color.WHITE, "bold", 1))
        addView(
            Ui.textView(this@MainActivity, label, 10f, IslandColors.alpha(Color.WHITE, 0.62f), maxLines = 1),
            lp(WRAP, WRAP, top = 1)
        )
    }

    private fun buildMiniIsland(events: List<IslandEvent>, permissions: PermissionSnapshot, now: Long): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = Ui.gradient(
                intArrayOf(0xE60A0F1D.toInt(), 0xE6060913.toInt()),
                radiusPx = dp(24).toFloat(),
                strokeColor = IslandColors.alpha(Color.WHITE, 0.12f),
                strokeWidthPx = dp(1).toFloat()
            )
        }
        val primary = events.firstOrNull()
        if (primary == null) {
            row.addView(IslandLogoView(this), lp(28, 28))
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            column.addView(Ui.textView(this, "One Island", 13f, Color.WHITE, "medium", 1))
            column.addView(
                Ui.textView(this, idleIslandSubtitle(permissions), 10.5f, IslandColors.alpha(Color.WHITE, 0.56f), maxLines = 1),
                lp(WRAP, WRAP, top = 1)
            )
            row.addView(column, lp(0, WRAP, 1f, ms = 8))
        } else {
            row.addView(AppIcons.avatar(this, primary.sourcePackage, primary.sourceLabel, 28), lp(28, 28))
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            column.addView(Ui.textView(this, primary.displayTitle.ifBlank { primary.sourceLabel }, 13f, Color.WHITE, "medium", 1))
            column.addView(
                Ui.textView(this, miniSubtitle(primary), 10.5f, IslandColors.alpha(Color.WHITE, 0.58f), maxLines = 1),
                lp(WRAP, WRAP, top = 1)
            )
            row.addView(column, lp(0, WRAP, 1f, ms = 8))
            if (events.size > 1) {
                row.addView(
                    Ui.pill(
                        this,
                        events.size.toString(),
                        Color.WHITE,
                        IslandColors.alpha(IslandColors.PRIMARY, 0.45f),
                        sizeSp = 10f,
                        paddingH = 7,
                        paddingV = 3,
                        weight = "bold"
                    )
                )
            }
        }
        return row
    }

    private fun idleIslandSubtitle(permissions: PermissionSnapshot): String = when {
        !permissions.listenerAccess -> "通知访问未开启"
        !permissions.postNotifications -> "系统通知权限未开启"
        !hasNotificationSources() -> "尚未选择通知来源"
        !ListenerRuntime.connected -> "等待通知监听连接"
        else -> "等待通知"
    }

    private fun miniSubtitle(event: IslandEvent): String = when (event.type) {
        IslandEventType.MUSIC -> listOfNotNull(
            event.artist?.takeIf { it.isNotBlank() },
            event.playbackStatus.label.takeIf { event.playbackStatus != PlaybackStatus.PLAYING }
        ).joinToString(" · ").ifBlank { event.sourceLabel }
        IslandEventType.NAVIGATION -> event.displaySubtitle.ifBlank {
            event.destination?.let { "前往 $it" }
                ?: event.body.lineSequence().firstOrNull { it.isNotBlank() }
                ?: event.sourceLabel
        }
        IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
            event.pickupCode?.takeIf { it.isNotBlank() }?.let { "取餐码 $it" }
                ?: IslandEvent.statusLabel(event.progress)
        IslandEventType.GENERAL -> event.body.lineSequence().firstOrNull { it.isNotBlank() } ?: event.sourceLabel
    }

    private fun buildSetupCard(permissions: PermissionSnapshot): View {
        val card = surfaceCard()
        val sourcesConfigured = hasNotificationSources()
        val requiredDone = (if (permissions.listenerAccess) 1 else 0) +
            (if (permissions.postNotifications) 1 else 0) +
            (if (sourcesConfigured) 1 else 0)
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleColumn.addView(Ui.textView(this, "开始使用", 15.5f, IslandColors.TEXT, "bold", 1))
        titleColumn.addView(
            Ui.textView(this, "按步骤完成设置，One Island 才能把实时活动显示为系统通知", 11f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(WRAP, WRAP, top = 2)
        )
        top.addView(titleColumn, lp(0, WRAP, 1f))
        top.addView(Ui.pill(this, "必选 $requiredDone / 3", IslandColors.PRIMARY, IslandColors.alpha(IslandColors.PRIMARY, 0.15f), sizeSp = 10f, paddingH = 9, paddingV = 4))
        card.addView(top, lp(MATCH, WRAP))
        card.addView(Ui.spacer(this, 4))

        addSetupRow(
            card,
            R.drawable.ic_bell,
            "通知访问",
            if (permissions.listenerAccess) "已授权" else "未授权",
            if (permissions.listenerAccess) IslandColors.SUCCESS else IslandColors.WARNING,
            "读取你选择的第三方应用通知，用于订单、取餐码、导航与普通通知。",
            if (permissions.listenerAccess) "管理" else "去开启",
            actionPrimary = !permissions.listenerAccess,
            showDivider = true
        ) { SystemPermissions.openNotificationListenerSettings(this) }

        addSetupRow(
            card,
            R.drawable.ic_info,
            "系统通知权限",
            if (permissions.postNotifications) "已允许" else "未允许",
            if (permissions.postNotifications) IslandColors.SUCCESS else IslandColors.WARNING,
            "One Island 通过系统通知呈现实时活动；没有此权限就无法发布实时活动通知。",
            if (permissions.postNotifications) "管理" else "去开启",
            actionPrimary = !permissions.postNotifications,
            showDivider = true
        ) {
            if (permissions.postNotifications) {
                SystemPermissions.openAppNotificationSettings(this)
            } else {
                requestPostNotificationsOrSettings()
            }
        }

        addSetupRow(
            card,
            R.drawable.ic_apps,
            "通知来源",
            when {
                !sourcesConfigured -> "未选择"
                sourceSettings.allowAll -> "已允许全部应用"
                else -> "已选择 ${sourceSettings.enabledPackages().size} 个应用"
            },
            if (sourcesConfigured) IslandColors.SUCCESS else IslandColors.WARNING,
            "默认不读取任何应用的通知。请到「来源」选择需要显示的 App，或打开“允许所有应用”；不选来源就不会有 One Island 通知。",
            if (sourcesConfigured) "管理" else "去选择",
            actionPrimary = !sourcesConfigured,
            showDivider = true
        ) { showTab(TAB_SOURCES, preserveScroll = false) }

        addSetupRow(
            card,
            R.drawable.ic_bolt,
            "实时更新（Live Updates）",
            when {
                !permissions.liveUpdatesSupported -> "当前系统不支持"
                permissions.promotionAllowed -> "已允许"
                else -> "未允许"
            },
            when {
                !permissions.liveUpdatesSupported -> IslandColors.TEXT_TERTIARY
                permissions.promotionAllowed -> IslandColors.SUCCESS
                else -> IslandColors.WARNING
            },
            if (permissions.liveUpdatesSupported) {
                "Android 16.1+/17+ 可将实时活动提升到状态栏、锁屏与 One UI 9.5 灵动岛/Now Bar；仅用于进行中的外卖、取餐与导航。"
            } else {
                "Android 16.1 及以上支持 Live Updates；当前设备以常规系统通知显示实时活动。"
            },
            when {
                !permissions.liveUpdatesSupported -> null
                permissions.promotionAllowed -> "管理"
                else -> "去开启"
            },
            actionPrimary = permissions.liveUpdatesSupported && !permissions.promotionAllowed,
            showDivider = true
        ) { SystemPermissions.openNotificationPromotionSettings(this) }

        addSetupRow(
            card,
            R.drawable.ic_battery,
            "后台运行",
            if (permissions.batteryUnrestricted) "不受限制" else "可能受限",
            if (permissions.batteryUnrestricted) IslandColors.SUCCESS else IslandColors.WARNING,
            "One UI 省电策略可能停止通知监听。设为不受限制，并在最近任务中锁定 One Island。",
            if (permissions.batteryUnrestricted) "管理" else "去设置",
            actionPrimary = !permissions.batteryUnrestricted,
            showDivider = false
        ) { SystemPermissions.openBatterySettings(this) }

        val hint = when {
            !permissions.listenerAccess -> "下一步：开启通知访问权限"
            !permissions.postNotifications -> "下一步：允许系统通知，One Island 才能发布系统通知"
            !sourcesConfigured -> "下一步：到「来源」选择要读取的应用（或允许所有应用）；不选来源不会有任何 One Island 通知"
            permissions.liveUpdatesSupported && !permissions.promotionAllowed ->
                "必选步骤已就绪。建议开启实时更新（Live Updates），让系统把实时活动显示在状态栏/灵动岛；普通聊天会以普通系统通知显示"
            !appSettings.liveNotificationsEnabled && !appSettings.generalSystemNotificationsEnabled ->
                "实时活动通知与普通通知系统镜像都已关闭；可在下方卡片/显示偏好中重新开启"
            else -> "一切就绪：普通通知会作为 One Island 系统通知显示；进行中的外卖/取餐/导航会进入实时活动通知"
        }
        val hintRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = Ui.rounded(IslandColors.alpha(IslandColors.PRIMARY, 0.10f), dp(14).toFloat(), IslandColors.alpha(IslandColors.PRIMARY, 0.22f), dp(1).toFloat())
        }
        hintRow.addView(Ui.iconView(this, R.drawable.ic_bolt, IslandColors.PRIMARY, 16), lp(16, 16))
        hintRow.addView(
            Ui.textView(this, hint, 11.5f, IslandColors.alpha(IslandColors.TEXT, 0.86f), "medium", 2),
            lp(0, WRAP, 1f, ms = 7)
        )
        card.addView(hintRow, lp(MATCH, WRAP, top = 8))
        return card
    }

    private fun addSetupRow(
        card: LinearLayout,
        iconRes: Int,
        title: String,
        status: String,
        statusColor: Int,
        detail: String,
        actionText: String?,
        actionPrimary: Boolean,
        showDivider: Boolean,
        onAction: () -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(11), 0, dp(11))
        }
        val iconColor = when (statusColor) {
            IslandColors.SUCCESS -> IslandColors.SUCCESS
            IslandColors.WARNING -> IslandColors.WARNING
            IslandColors.DANGER -> IslandColors.DANGER
            IslandColors.TEXT_TERTIARY -> IslandColors.TEXT_TERTIARY
            else -> IslandColors.PRIMARY
        }
        row.addView(iconBubble(iconRes, iconColor, 36), lp(36, 36))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(Ui.textView(this, title, 13.5f, IslandColors.TEXT, "medium", 1))
        column.addView(
            Ui.textView(this, status, 10.5f, statusColor, "medium", 1),
            lp(WRAP, WRAP, top = 2)
        )
        column.addView(
            Ui.textView(this, detail, 11f, IslandColors.TEXT_SECONDARY, maxLines = 3, lineSpacingMultiplier = 1.1f),
            lp(WRAP, WRAP, top = 3)
        )
        row.addView(column, lp(0, WRAP, 1f, ms = 11))
        if (actionText != null) {
            row.addView(smallActionButton(actionText, actionPrimary) { onAction() }, lp(WRAP, WRAP, ms = 8))
        }
        card.addView(row, lp(MATCH, WRAP))
        if (showDivider) card.addView(Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.06f)), lp(MATCH, 1))
    }

    private fun buildNotificationCard(permissions: PermissionSnapshot): View {
        val card = surfaceCard()
        val runtimeState = LiveNotificationRuntime.state
        val sourcesConfigured = hasNotificationSources()
        val stateLabel: String
        val stateColor: Int
        when {
            !permissions.listenerAccess -> {
                stateLabel = "需要通知访问"
                stateColor = IslandColors.WARNING
            }
            !permissions.postNotifications -> {
                stateLabel = "需要通知权限"
                stateColor = IslandColors.WARNING
            }
            !sourcesConfigured -> {
                stateLabel = "尚未选择来源"
                stateColor = IslandColors.WARNING
            }
            !appSettings.liveNotificationsEnabled -> {
                stateLabel = "实时活动已暂停"
                stateColor = IslandColors.TEXT_SECONDARY
            }
            runtimeState == LiveNotificationState.ERROR -> {
                stateLabel = "发布失败"
                stateColor = IslandColors.DANGER
            }
            runtimeState == LiveNotificationState.CHANNEL_BLOCKED -> {
                stateLabel = "渠道已关闭"
                stateColor = IslandColors.WARNING
            }
            runtimeState == LiveNotificationState.SYSTEM_NOTIFICATIONS_OFF -> {
                stateLabel = "系统通知已关闭"
                stateColor = IslandColors.WARNING
            }
            runtimeState == LiveNotificationState.SUPPRESSED -> {
                stateLabel = "已从通知栏收起"
                stateColor = IslandColors.TEXT_SECONDARY
            }
            runtimeState == LiveNotificationState.POSTED && LiveNotificationRuntime.promoted -> {
                stateLabel = "Live Update 已提升"
                stateColor = IslandColors.SUCCESS
            }
            runtimeState == LiveNotificationState.POSTED && LiveNotificationRuntime.promotionRequested -> {
                stateLabel = "已发布（Live Update）"
                stateColor = IslandColors.SUCCESS
            }
            runtimeState == LiveNotificationState.POSTED -> {
                stateLabel = "已发布系统通知"
                stateColor = IslandColors.SUCCESS
            }
            runtimeState == LiveNotificationState.EMPTY -> {
                stateLabel = "等待实时活动"
                stateColor = IslandColors.PRIMARY
            }
            permissions.liveUpdatesSupported && permissions.promotionAllowed -> {
                stateLabel = "Live Updates 可用"
                stateColor = IslandColors.SUCCESS
            }
            else -> {
                stateLabel = "标准系统通知"
                stateColor = IslandColors.PRIMARY
            }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(iconBubble(R.drawable.ic_bolt, IslandColors.PRIMARY, 36), lp(36, 36))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(Ui.textView(this, "系统实时活动", 14.5f, IslandColors.TEXT, "medium", 1))
        column.addView(
            Ui.textView(this, "由系统通知呈现 · 不使用悬浮窗", 11f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(WRAP, WRAP, top = 2)
        )
        top.addView(column, lp(0, WRAP, 1f, ms = 11))
        top.addView(
            Ui.pill(
                this,
                stateLabel,
                stateColor,
                IslandColors.alpha(stateColor, 0.16f),
                sizeSp = 10f,
                paddingH = 9,
                paddingV = 4,
                strokeColor = IslandColors.alpha(stateColor, 0.28f)
            )
        )
        card.addView(top, lp(MATCH, WRAP))
        card.addView(
            Ui.textView(
                this,
                "One Island 不再绘制悬浮窗。进行中的外卖、取餐与导航会汇总成一条系统通知；在 Android 16.1+/17+ 上会请求提升为 Live Update，供 One UI 9.5 的灵动岛/Now Bar、状态栏实时活动与锁屏展示。普通聊天/提醒会作为 One Island 普通系统通知单独显示。",
                11f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 5,
                lineSpacingMultiplier = 1.12f
            ),
            lp(MATCH, WRAP, top = 8)
        )
        if (!sourcesConfigured) {
            card.addView(
                Ui.textView(
                    this,
                    "还没有选择通知来源：One Island 目前读不到任何 App 的通知，所以通知栏不会有 One Island 通知。请点下方“选择通知来源”开启需要的 App，或打开“允许所有应用”。",
                    11f,
                    IslandColors.WARNING,
                    maxLines = 4,
                    lineSpacingMultiplier = 1.1f
                ),
                lp(MATCH, WRAP, top = 8)
            )
        }
        if (runtimeState == LiveNotificationState.EMPTY && sourcesConfigured) {
            card.addView(
                Ui.textView(
                    this,
                    "现在没有可提升的实时活动：只有进行中的外卖、取餐、订单与导航会进入“实时活动通知”。普通聊天/提醒会单独作为 One Island 普通系统通知发布，音乐仍使用播放器自己的媒体通知。",
                    11f,
                    IslandColors.TEXT_TERTIARY,
                    maxLines = 4,
                    lineSpacingMultiplier = 1.1f
                ),
                lp(MATCH, WRAP, top = 8)
            )
        }
        if (runtimeState == LiveNotificationState.SUPPRESSED) {
            card.addView(
                Ui.textView(
                    this,
                    "你已从通知栏收起实时活动；相同活动不会自动重发。出现新的实时活动，或点击“重新显示通知”后会恢复。",
                    11f,
                    IslandColors.WARNING,
                    maxLines = 3,
                    lineSpacingMultiplier = 1.1f
                ),
                lp(MATCH, WRAP, top = 8)
            )
        }
        if (runtimeState == LiveNotificationState.POSTED && !LiveNotificationRuntime.promotionRequested &&
            permissions.liveUpdatesSupported && !permissions.promotionAllowed
        ) {
            card.addView(
                Ui.textView(
                    this,
                    "当前以标准系统通知发布。允许“实时更新（Live Updates）”后，系统才会把这条活动提升到状态栏/灵动岛。",
                    11f,
                    IslandColors.TEXT_TERTIARY,
                    maxLines = 3,
                    lineSpacingMultiplier = 1.1f
                ),
                lp(MATCH, WRAP, top = 8)
            )
        }
        val errorDetail = LiveNotificationRuntime.lastError
        if (runtimeState == LiveNotificationState.ERROR && !errorDetail.isNullOrBlank()) {
            card.addView(
                Ui.textView(this, "错误：$errorDetail", 11.5f, IslandColors.DANGER, maxLines = 3, lineSpacingMultiplier = 1.1f),
                lp(MATCH, WRAP, top = 8)
            )
        }
        addToggleRow(
            card,
            R.drawable.ic_bell,
            "实时活动通知",
            "把进行中的订单、外卖、取餐与导航汇总为一条可提升的系统通知；普通聊天由独立开关控制，音乐保留播放器的媒体通知。",
            appSettings.liveNotificationsEnabled,
            showDivider = false
        ) { checked ->
            appSettings.setLiveNotificationsEnabled(checked)
            notifySettingsChanged()
            if (checked) {
                EventNotificationPublisher.sync(applicationContext, clearDismissal = true)
            } else {
                EventNotificationPublisher.sync(applicationContext)
            }
            showTab(TAB_HOME, preserveScroll = true)
        }

        val buttonTitle: String
        val iconRes: Int
        val buttonAction: () -> Unit
        when {
            !permissions.listenerAccess -> {
                buttonTitle = "开启通知访问"
                iconRes = R.drawable.ic_bell
                buttonAction = { SystemPermissions.openNotificationListenerSettings(this) }
            }
            !permissions.postNotifications -> {
                buttonTitle = "开启系统通知"
                iconRes = R.drawable.ic_bell
                buttonAction = { requestPostNotificationsOrSettings() }
            }
            !sourcesConfigured -> {
                buttonTitle = "选择通知来源"
                iconRes = R.drawable.ic_apps
                buttonAction = { showTab(TAB_SOURCES, preserveScroll = false) }
            }
            !appSettings.liveNotificationsEnabled -> {
                buttonTitle = "开启实时活动通知"
                iconRes = R.drawable.ic_bolt
                buttonAction = {
                    appSettings.setLiveNotificationsEnabled(true)
                    notifySettingsChanged()
                    EventNotificationPublisher.sync(applicationContext, clearDismissal = true)
                    showToast("实时活动通知已开启")
                    showTab(TAB_HOME, preserveScroll = true)
                }
            }
            runtimeState == LiveNotificationState.ERROR -> {
                buttonTitle = "重试同步"
                iconRes = R.drawable.ic_refresh
                buttonAction = { resyncLiveNotification(clearDismissal = false, message = "已重新同步系统通知") }
            }
            runtimeState == LiveNotificationState.CHANNEL_BLOCKED ||
                runtimeState == LiveNotificationState.SYSTEM_NOTIFICATIONS_OFF -> {
                buttonTitle = "打开系统通知设置"
                iconRes = R.drawable.ic_info
                buttonAction = { SystemPermissions.openAppNotificationSettings(this) }
            }
            permissions.liveUpdatesSupported && !permissions.promotionAllowed -> {
                buttonTitle = "开启 Live Updates"
                iconRes = R.drawable.ic_bolt
                buttonAction = { SystemPermissions.openNotificationPromotionSettings(this) }
            }
            runtimeState == LiveNotificationState.SUPPRESSED -> {
                buttonTitle = "重新显示通知"
                iconRes = R.drawable.ic_refresh
                buttonAction = { resyncLiveNotification(clearDismissal = true, message = "已重新发布实时活动通知") }
            }
            else -> {
                buttonTitle = "立即同步通知"
                iconRes = R.drawable.ic_refresh
                buttonAction = { resyncLiveNotification(clearDismissal = false, message = "已按当前活动同步系统通知") }
            }
        }
        card.addView(
            styledButton(buttonTitle, iconRes, primaryButtonBackground(), Color.WHITE, Color.WHITE, buttonAction),
            lp(MATCH, WRAP, top = 12)
        )
        card.addView(
            Ui.textView(
                this,
                "普通聊天/提醒不会成为 Live Updates（Android 规则），但会以 One Island 普通系统通知镜像发布（可在下方显示偏好关闭）；音乐由播放器自己的系统媒体通知/Now Bar 负责。",
                10.5f,
                IslandColors.TEXT_TERTIARY,
                maxLines = 4,
                lineSpacingMultiplier = 1.1f
            ),
            lp(MATCH, WRAP, top = 8)
        )
        return card
    }

    private fun buildNowPlayingCard(event: IslandEvent): View {
        val card = surfaceCard()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            Ui.textView(this, "正在播放", 15.5f, IslandColors.TEXT, "bold", 1),
            lp(0, WRAP, 1f)
        )
        top.addView(
            Ui.pill(
                this,
                event.playbackStatus.label,
                EventUi.typeColor(IslandEventType.MUSIC),
                IslandColors.alpha(EventUi.typeColor(IslandEventType.MUSIC), 0.14f),
                sizeSp = 10f,
                paddingH = 9,
                paddingV = 4
            )
        )
        card.addView(top, lp(MATCH, WRAP))
        card.addView(
            Ui.textView(this, "来自真实 MediaSession 的歌曲、歌手与可用控制", 11f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(MATCH, WRAP, top = 2)
        )
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(11), 0, dp(4))
        }
        row.addView(musicArtwork(event, 60), lp(60, 60))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(Ui.textView(this, event.trackTitle ?: event.title, 15f, IslandColors.TEXT, "medium", 2))
        column.addView(
            Ui.textView(
                this,
                event.artist?.takeIf { it.isNotBlank() } ?: "歌手信息未提供",
                11.5f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 1
            ),
            lp(WRAP, WRAP, top = 2)
        )
        column.addView(
            Ui.textView(
                this,
                listOfNotNull(
                    event.album?.takeIf { it.isNotBlank() },
                    event.sourceLabel.takeIf { it.isNotBlank() }
                ).joinToString(" · "),
                10.5f,
                IslandColors.TEXT_TERTIARY,
                maxLines = 1
            ),
            lp(WRAP, WRAP, top = 2)
        )
        row.addView(column, lp(0, WRAP, 1f, ms = 12))
        card.addView(row, lp(MATCH, WRAP))

        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(2))
        }
        val actions = event.mediaActions
        val playingLike = event.playbackStatus == PlaybackStatus.PLAYING ||
            event.playbackStatus == PlaybackStatus.BUFFERING
        val primaryAction = if (playingLike) {
            MediaAction.PAUSE.takeIf { it in actions }
        } else {
            MediaAction.PLAY.takeIf { it in actions }
        }
        val hasAny = primaryAction != null || MediaAction.NEXT in actions || MediaAction.PREVIOUS in actions
        if (!appSettings.musicControlsEnabled) {
            controls.addView(Ui.textView(this, "媒体播放控制已关闭", 11.5f, IslandColors.TEXT_TERTIARY, maxLines = 2))
        } else if (!hasAny) {
            controls.addView(Ui.textView(this, "此应用未提供播放控制", 11.5f, IslandColors.TEXT_TERTIARY, maxLines = 2))
        } else {
            if (MediaAction.PREVIOUS in actions) {
                controls.addView(
                    Ui.iconButton(
                        this,
                        R.drawable.ic_previous,
                        IslandColors.TEXT,
                        IslandColors.alpha(IslandColors.TEXT, 0.07f),
                        38,
                        18,
                        contentDescription = "上一首"
                    ) { sendMediaCommand(event, MediaAction.PREVIOUS) },
                    lp(38, 38, me = 8)
                )
            }
            primaryAction?.let { action ->
                val isPause = action == MediaAction.PAUSE
                controls.addView(
                    Ui.iconButton(
                        this,
                        if (isPause) R.drawable.ic_pause else R.drawable.ic_play,
                        Color.WHITE,
                        IslandColors.PRIMARY,
                        42,
                        20,
                        contentDescription = if (isPause) "暂停" else "播放"
                    ) { sendMediaCommand(event, action) },
                    lp(42, 42, me = 8)
                )
            }
            if (MediaAction.NEXT in actions) {
                controls.addView(
                    Ui.iconButton(
                        this,
                        R.drawable.ic_next,
                        IslandColors.TEXT,
                        IslandColors.alpha(IslandColors.TEXT, 0.07f),
                        38,
                        18,
                        contentDescription = "下一首"
                    ) { sendMediaCommand(event, MediaAction.NEXT) },
                    lp(38, 38)
                )
            }
        }
        card.addView(controls, lp(MATCH, WRAP))
        card.addView(
            Ui.textView(
                this,
                "这里操作的是播放器真实声明的 MediaSession 控制；系统媒体通知/Now Bar 仍由播放器提供，One Island 不重复发布音乐实时活动。",
                10.5f,
                IslandColors.TEXT_TERTIARY,
                maxLines = 3,
                lineSpacingMultiplier = 1.1f
            ),
            lp(MATCH, WRAP, top = 6)
        )
        return card
    }

    private fun buildActiveCard(events: List<IslandEvent>, now: Long): View {
        val card = surfaceCard()
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleColumn.addView(Ui.textView(this, "实时事件", 15.5f, IslandColors.TEXT, "bold", 1))
        titleColumn.addView(
            Ui.textView(this, "订单、外卖、取餐、导航与普通通知；音乐见「正在播放」", 11f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(WRAP, WRAP, top = 2)
        )
        top.addView(titleColumn, lp(0, WRAP, 1f))
        top.addView(Ui.pill(this, events.size.toString(), IslandColors.PRIMARY, IslandColors.alpha(IslandColors.PRIMARY, 0.15f), sizeSp = 10f, paddingH = 9, paddingV = 4))
        card.addView(top, lp(MATCH, WRAP))
        if (events.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(16), dp(8), dp(8))
            }
            empty.addView(Ui.iconView(this, R.drawable.ic_bell, IslandColors.TEXT_TERTIARY, 28), lp(28, 28))
            empty.addView(
                Ui.textView(this, "暂无活动事件", 13f, IslandColors.TEXT, "medium", 1),
                lp(WRAP, WRAP, top = 8)
            )
            empty.addView(
                Ui.textView(
                    this,
                    "收到真实通知，或开始播放音乐、导航、点外卖后，这里会出现对应事件。",
                    11f,
                    IslandColors.TEXT_SECONDARY,
                    maxLines = 3
                ).apply { gravity = Gravity.CENTER },
                lp(MATCH, WRAP, top = 4)
            )
            card.addView(empty, lp(MATCH, WRAP))
        } else {
            card.addView(Ui.spacer(this, 6))
            events.take(MAX_VISIBLE_ACTIVE_ROWS).forEachIndexed { index, event ->
                card.addView(buildActiveRow(event, now), lp(MATCH, WRAP, top = if (index == 0) 4 else 8))
            }
            if (events.size > MAX_VISIBLE_ACTIVE_ROWS) {
                card.addView(
                    Ui.textView(
                        this,
                        "还有 ${events.size - MAX_VISIBLE_ACTIVE_ROWS} 项活动事件，可在历史页查看。",
                        10.5f,
                        IslandColors.TEXT_TERTIARY,
                        maxLines = 2
                    ),
                    lp(MATCH, WRAP, top = 8)
                )
            }
        }
        return card
    }

    private fun buildActiveRow(event: IslandEvent, now: Long): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(9), dp(9), dp(9))
            background = Ui.rounded(
                IslandColors.alpha(IslandColors.SURFACE_HIGH, 0.62f),
                dp(15).toFloat(),
                IslandColors.alpha(IslandColors.TEXT, 0.06f),
                dp(1).toFloat()
            )
        }
        row.addView(iconBubble(EventUi.typeIcon(event.type), EventUi.typeColor(event.type), 32), lp(32, 32))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(Ui.textView(this, event.displayTitle.ifBlank { event.sourceLabel }, 13.5f, IslandColors.TEXT, "medium", 2))
        column.addView(
            Ui.textView(this, activeRowSubtitle(event), 11f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(WRAP, WRAP, top = 2)
        )
        row.addView(column, lp(0, WRAP, 1f, ms = 10))
        val code = event.pickupCode
        if (!code.isNullOrBlank()) {
            row.addView(
                Ui.pill(
                    this,
                    code,
                    IslandColors.CYAN,
                    IslandColors.alpha(IslandColors.CYAN, 0.14f),
                    sizeSp = 11f,
                    paddingH = 8,
                    paddingV = 4,
                    weight = "bold",
                    strokeColor = IslandColors.alpha(IslandColors.CYAN, 0.25f)
                ),
                lp(WRAP, WRAP, ms = 8)
            )
        } else {
            row.addView(
                Ui.pill(
                    this,
                    event.type.label,
                    EventUi.typeColor(event.type),
                    IslandColors.alpha(EventUi.typeColor(event.type), 0.14f),
                    sizeSp = 9.5f,
                    paddingH = 7,
                    paddingV = 3
                ),
                lp(WRAP, WRAP, ms = 8)
            )
        }
        return row
    }

    private fun activeRowSubtitle(event: IslandEvent): String = when (event.type) {
        IslandEventType.MUSIC -> listOfNotNull(
            event.artist?.takeIf { it.isNotBlank() },
            event.playbackStatus.label
        ).joinToString(" · ").ifBlank { event.sourceLabel }
        IslandEventType.NAVIGATION -> {
            val parts = mutableListOf<String>()
            event.destination?.takeIf { it.isNotBlank() }?.let { parts += "前往 $it" }
            event.displaySubtitle.takeIf { it.isNotBlank() }?.let { parts += it }
            if (parts.isEmpty()) {
                event.body.lineSequence().firstOrNull { it.isNotBlank() } ?: event.sourceLabel
            } else {
                parts.joinToString(" · ")
            }
        }
        IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP -> {
            val bodyLine = event.body.lineSequence().firstOrNull { it.isNotBlank() }
            if (!event.pickupCode.isNullOrBlank()) {
                IslandEvent.statusLabel(event.progress)
            } else {
                listOfNotNull(
                    IslandEvent.statusLabel(event.progress).takeIf { event.progress != com.oneisland.core.events.OrderProgress.UNKNOWN },
                    bodyLine?.takeIf { it != event.title && it != event.pickupCode }
                ).joinToString(" · ").ifBlank { event.sourceLabel }
            }
        }
        IslandEventType.GENERAL -> event.body.lineSequence().firstOrNull { it.isNotBlank() } ?: event.sourceLabel
    }

    private fun buildPreferencesCard(): View {
        val card = surfaceCard()
        card.addView(Ui.textView(this, "显示偏好", 15.5f, IslandColors.TEXT, "bold", 1))
        card.addView(
            Ui.textView(this, "关闭来源过滤只影响新事件；变更会立即同步到系统实时活动通知。", 11f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(MATCH, WRAP, top = 2)
        )
        card.addView(Ui.spacer(this, 5))
        addToggleRow(
            card,
            R.drawable.ic_music,
            "音乐媒体会话",
            "在应用内读取真实歌曲、歌手、专辑封面与播放状态；媒体通知/Now Bar 仍由播放器负责。",
            appSettings.mediaEnabled,
            showDivider = true
        ) { checked ->
            appSettings.setMediaEnabled(checked)
            notifySettingsChanged()
            showTab(TAB_HOME, preserveScroll = true)
        }
        addToggleRow(
            card,
            R.drawable.ic_nav,
            "导航信息识别",
            "从导航通知中提取指令、距离与 ETA；关闭后按普通通知处理，不发布导航实时活动。",
            appSettings.navigationRecognitionEnabled,
            showDivider = true
        ) { checked ->
            appSettings.setNavigationRecognitionEnabled(checked)
            notifySettingsChanged()
            reconcileLiveNotification()
            showTab(TAB_HOME, preserveScroll = true)
        }
        addToggleRow(
            card,
            R.drawable.ic_bell,
            "常规通知",
            "读取并记录普通聊天/提醒通知（用于应用内列表与历史）；不读取则不会出现普通通知，也不会镜像。",
            appSettings.generalNotificationsEnabled,
            showDivider = true
        ) { checked ->
            appSettings.setGeneralNotificationsEnabled(checked)
            notifySettingsChanged()
        }
        addToggleRow(
            card,
            R.drawable.ic_bell,
            "普通通知系统镜像",
            "把普通聊天/提醒发布为 One Island 普通系统通知（不会成为 Live Update，可能和来源 App 原通知重复）；关闭后只保留来源 App 原通知。音乐不重复。",
            appSettings.generalSystemNotificationsEnabled,
            showDivider = true
        ) { checked ->
            appSettings.setGeneralSystemNotificationsEnabled(checked)
            notifySettingsChanged()
            EventNotificationPublisher.sync(applicationContext)
            showTab(TAB_HOME, preserveScroll = true)
        }
        addToggleRow(
            card,
            R.drawable.ic_play,
            "媒体播放控制",
            "在“正在播放”卡片中显示播放器声明的可用控制，不会模拟播放状态。",
            appSettings.musicControlsEnabled,
            showDivider = false
        ) { checked ->
            appSettings.setMusicControlsEnabled(checked)
            notifySettingsChanged()
            showTab(TAB_HOME, preserveScroll = true)
        }
        return card
    }

    private fun addToggleRow(
        card: LinearLayout,
        iconRes: Int,
        title: String,
        detail: String,
        checked: Boolean,
        showDivider: Boolean,
        onChange: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(iconBubble(iconRes, IslandColors.PRIMARY, 30), lp(30, 30))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(Ui.textView(this, title, 13f, IslandColors.TEXT, "medium", 1))
        column.addView(
            Ui.textView(this, detail, 10.5f, IslandColors.TEXT_SECONDARY, maxLines = 2, lineSpacingMultiplier = 1.08f),
            lp(WRAP, WRAP, top = 2)
        )
        row.addView(column, lp(0, WRAP, 1f, ms = 10))
        val switch = IslandSwitch(this).apply {
            setChecked(checked)
            contentDescription = title
            onCheckedChange = { value ->
                onChange(value)
                showToast(if (value) "${title}已开启" else "${title}已关闭")
            }
        }
        row.addView(switch, lp(46, 27, ms = 10))
        card.addView(row, lp(MATCH, WRAP))
        if (showDivider) card.addView(Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.06f)), lp(MATCH, 1))
    }

    private fun musicArtwork(event: IslandEvent, sizeDp: Int): View {
        val art = loadArtwork(event.artworkPath)
        if (art != null) {
            return ImageView(this).apply {
                setImageBitmap(art)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = "专辑封面"
                Ui.clipToRounded(this, dp(sizeDp * 0.26f).toFloat())
            }
        }
        return AppIcons.avatar(this, event.sourcePackage, event.sourceLabel, sizeDp)
    }

    private fun loadArtwork(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        artworkCache.get(path)?.let { return it }
        val bitmap = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        artworkCache.put(path, bitmap)
        return bitmap
    }

    private fun sendMediaCommand(event: IslandEvent, action: MediaAction) {
        if (!appSettings.musicControlsEnabled) {
            showToast("媒体播放控制已关闭")
            return
        }
        val ok = MediaSessionRegistry.dispatch(event.id, action)
        if (ok) {
            diagnostics.log("媒体控制：${action.name}（${event.sourcePackage}）")
            uiHandler.postDelayed({
                if (currentTab == TAB_HOME && !isFinishing && !isDestroyed) {
                    showTab(TAB_HOME, preserveScroll = true)
                }
            }, 350L)
        } else {
            diagnostics.recordError("媒体控制失败：${event.sourcePackage} 未响应 ${action.name}")
            showToast("播放器未响应，请确认应用仍在播放")
        }
    }

    private fun buildPrivacyCard(): View {
        val card = surfaceCard(radiusDp = 22, paddingDp = 14)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        row.addView(iconBubble(R.drawable.ic_shield, IslandColors.CYAN, 32), lp(32, 32))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(Ui.textView(this, "本地处理，不上传内容", 13f, IslandColors.TEXT, "medium", 1))
        column.addView(
            Ui.textView(
                this,
                "通知内容、媒体信息与取餐码只保存在本机。应用不申请网络权限、不包含统计 SDK；诊断日志仅记录来源包名、事件类型与错误摘要。",
                10.8f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 4,
                lineSpacingMultiplier = 1.1f
            ),
            lp(MATCH, WRAP, top = 3)
        )
        row.addView(column, lp(0, WRAP, 1f, ms = 10))
        card.addView(row, lp(MATCH, WRAP))
        return card
    }

    // -- shared building blocks -----------------------------------------------

    private fun surfaceCard(radiusDp: Int = 24, paddingDp: Int = 16): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
            background = Ui.gradient(
                intArrayOf(0xFF131B2D.toInt(), 0xFF0E1423.toInt()),
                GradientDrawable.Orientation.TL_BR,
                dp(radiusDp).toFloat(),
                IslandColors.alpha(IslandColors.TEXT, 0.07f),
                dp(1).toFloat()
            )
        }

    private fun iconBubble(iconRes: Int, color: Int, sizeDp: Int = 34): ImageView =
        ImageView(this).apply {
            setImageResource(iconRes)
            imageTintList = ColorStateList.valueOf(color)
            scaleType = ImageView.ScaleType.FIT_CENTER
            background = Ui.rounded(
                IslandColors.alpha(color, 0.14f),
                dp(sizeDp * 0.32f).toFloat(),
                IslandColors.alpha(color, 0.24f),
                dp(1).toFloat()
            )
            val pad = dp(sizeDp * 0.24f)
            setPadding(pad, pad, pad, pad)
            contentDescription = null
        }

    private fun smallActionButton(title: String, primary: Boolean, onClick: () -> Unit): TextView {
        val textColor = if (primary) Color.WHITE else IslandColors.TEXT_SECONDARY
        val bg = if (primary) {
            Ui.rounded(IslandColors.PRIMARY, dp(12).toFloat(), IslandColors.alpha(IslandColors.PRIMARY, 0.55f), dp(1).toFloat())
        } else {
            Ui.rounded(IslandColors.alpha(IslandColors.TEXT, 0.07f), dp(12).toFloat(), IslandColors.alpha(IslandColors.TEXT, 0.08f), dp(1).toFloat())
        }
        return Ui.textView(this, title, 11.5f, textColor, "medium", 1).apply {
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = Ui.ripple(bg, 0x33FFFFFF)
            setOnClickListener { onClick() }
        }
    }

    private fun styledButton(
        title: String,
        iconRes: Int?,
        background: Drawable,
        textColor: Int,
        iconTint: Int,
        onClick: (() -> Unit)?
    ): TextView = Ui.textView(this, title, 14f, textColor, "medium", 1).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(13), dp(16), dp(13))
        minimumHeight = dp(48)
        if (iconRes != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
            compoundDrawableTintList = ColorStateList.valueOf(iconTint)
            compoundDrawablePadding = dp(8)
        }
        if (onClick != null) {
            this.background = Ui.ripple(background, 0x33FFFFFF)
            setOnClickListener { onClick() }
        } else {
            this.background = background
            isEnabled = false
            alpha = 0.58f
        }
    }

    private fun primaryButtonBackground(): Drawable = Ui.gradient(
        intArrayOf(IslandColors.PRIMARY, IslandColors.PRIMARY_DEEP),
        radiusPx = dp(16).toFloat(),
        strokeColor = IslandColors.alpha(IslandColors.TEXT, 0.20f),
        strokeWidthPx = dp(1).toFloat()
    )

    private fun secondaryButtonBackground(): Drawable = Ui.rounded(
        IslandColors.alpha(IslandColors.TEXT, 0.07f),
        dp(16).toFloat(),
        IslandColors.alpha(IslandColors.TEXT, 0.11f),
        dp(1).toFloat()
    )

    private fun visibleActiveEvents(now: Long = System.currentTimeMillis()): List<IslandEvent> {
        val settings = appSettings
        return repository.active(now).filter { event ->
            (settings.mediaEnabled || event.type != IslandEventType.MUSIC) &&
                (settings.generalNotificationsEnabled || event.type != IslandEventType.GENERAL)
        }
    }

    private fun addPageHeader(title: String, subtitle: String) {
        pageHost.addView(Ui.textView(this, title, 25f, IslandColors.TEXT, "bold", 1))
        pageHost.addView(
            Ui.textView(this, subtitle, 12f, IslandColors.TEXT_SECONDARY, maxLines = 3, lineSpacingMultiplier = 1.12f),
            lp(MATCH, WRAP, top = 4, bottom = 12)
        )
    }

    // -- sources page ---------------------------------------------------------

    private fun buildSourcesPage() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val headerColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        headerColumn.addView(Ui.textView(this, "通知来源", 25f, IslandColors.TEXT, "bold", 1))
        headerColumn.addView(
            Ui.textView(this, "选择允许 One Island 读取通知与媒体会话的应用。", 12f, IslandColors.TEXT_SECONDARY, maxLines = 2),
            lp(WRAP, WRAP, top = 3)
        )
        header.addView(headerColumn, lp(0, WRAP, 1f))
        header.addView(
            Ui.iconButton(
                this,
                R.drawable.ic_refresh,
                IslandColors.TEXT_SECONDARY,
                IslandColors.alpha(IslandColors.TEXT, 0.06f),
                38,
                20,
                contentDescription = "刷新应用列表"
            ) { loadSources(force = true) },
            lp(38, 38, ms = 8)
        )
        pageHost.addView(header, lp(MATCH, WRAP, bottom = 12))

        val masterCard = surfaceCard(radiusDp = 22, paddingDp = 14)
        val masterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        masterRow.addView(iconBubble(R.drawable.ic_apps, IslandColors.PRIMARY, 34), lp(34, 34))
        val masterColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        masterColumn.addView(Ui.textView(this, "允许所有应用", 13.5f, IslandColors.TEXT, "medium", 1))
        masterColumn.addView(
            Ui.textView(
                this,
                "处理所有第三方应用通知（系统核心与系统界面除外）。关闭后只处理下方已勾选的应用。",
                11f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 3,
                lineSpacingMultiplier = 1.1f
            ),
            lp(MATCH, WRAP, top = 2)
        )
        masterRow.addView(masterColumn, lp(0, WRAP, 1f, ms = 10))
        val allowAll = sourceSettings.allowAll
        val masterSwitch = IslandSwitch(this).apply {
            setChecked(allowAll)
            contentDescription = "允许所有应用"
            onCheckedChange = { checked ->
                sourceSettings.setAllowAll(checked)
                updateSourceCount()
                renderSourceRows()
                notifySettingsChanged()
                showToast(if (checked) "已允许所有第三方应用来源" else "已恢复单独选择来源")
            }
        }
        masterRow.addView(masterSwitch, lp(46, 27, ms = 10))
        masterCard.addView(masterRow, lp(MATCH, WRAP))
        pageHost.addView(masterCard, lp(MATCH, WRAP))

        sourceModeNote = Ui.textView(this, "", 11f, IslandColors.TEXT_TERTIARY, maxLines = 3, lineSpacingMultiplier = 1.1f)
        pageHost.addView(sourceModeNote, lp(MATCH, WRAP, top = 8))

        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(2), dp(12), dp(2))
            background = Ui.rounded(
                IslandColors.SURFACE,
                dp(16).toFloat(),
                IslandColors.alpha(IslandColors.TEXT, 0.08f),
                dp(1).toFloat()
            )
        }
        searchRow.addView(Ui.iconView(this, R.drawable.ic_search, IslandColors.TEXT_TERTIARY, 20), lp(20, 20))
        val search = EditText(this).apply {
            setText(sourceQuery)
            setSelection(text.length)
            hint = "搜索应用名称或包名"
            setHintTextColor(IslandColors.TEXT_TERTIARY)
            setTextColor(IslandColors.TEXT)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            includeFontPadding = false
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(0, dp(11), 0, dp(11))
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                sourceQuery = s?.toString().orEmpty()
                if (sourceEntries != null) renderSourceRows()
            }
        })
        search.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard()
                true
            } else {
                false
            }
        }
        searchRow.addView(search, lp(0, WRAP, 1f, ms = 8))
        pageHost.addView(searchRow, lp(MATCH, WRAP, top = 12))

        val countRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        sourceCountLabel = Ui.textView(this, "", 12f, IslandColors.TEXT_SECONDARY, "medium", 1)
        countRow.addView(sourceCountLabel, lp(0, WRAP, 1f))
        countRow.addView(
            Ui.textView(this, "清空已选", 11.5f, IslandColors.PRIMARY, "medium", 1).apply {
                setPadding(dp(9), dp(5), dp(9), dp(5))
                background = Ui.ripple(Ui.rounded(IslandColors.alpha(IslandColors.PRIMARY, 0.10f), dp(10).toFloat()), 0x22FFFFFF)
                setOnClickListener {
                    sourceSettings.clearSelection()
                    renderSourceRows()
                    updateSourceCount()
                    notifySettingsChanged()
                    showToast("已清空单独选择")
                }
            },
            lp(WRAP, WRAP, ms = 8)
        )
        pageHost.addView(countRow, lp(MATCH, WRAP, top = 12, bottom = 8))

        val listCard = surfaceCard(radiusDp = 22, paddingDp = 6)
        sourceListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        listCard.addView(sourceListContainer, lp(MATCH, WRAP))
        pageHost.addView(listCard, lp(MATCH, WRAP))

        pageHost.addView(
            Ui.textView(
                this,
                "关闭来源只影响之后的新通知；已有事件不会自动删除。音乐媒体会话同样遵循来源选择。改动会立即生效。",
                10.5f,
                IslandColors.TEXT_TERTIARY,
                maxLines = 3,
                lineSpacingMultiplier = 1.1f
            ),
            lp(MATCH, WRAP, top = 10)
        )
        updateSourceCount()
        loadSources(force = false)
    }

    private fun loadSources(force: Boolean) {
        if (!force && sourceEntries != null) {
            renderSourceRows()
            updateSourceCount()
            return
        }
        val generation = ++sourceLoadGeneration
        sourceEntries = null
        sourceLoadError = null
        val container = sourceListContainer
        container?.removeAllViews()
        container?.addView(
            Ui.textView(this, "正在读取已安装应用…", 12f, IslandColors.TEXT_SECONDARY).apply {
                setPadding(dp(8), dp(16), dp(8), dp(16))
            }
        )
        updateSourceCount()
        executor.execute {
            val result = runCatching { querySources() }
            uiHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (generation != sourceLoadGeneration) return@post
                if (currentTab != TAB_SOURCES) return@post
                result.onSuccess { sourceEntries = it }
                    .onFailure { sourceLoadError = it.javaClass.simpleName }
                renderSourceRows()
                updateSourceCount()
            }
        }
    }

    private fun querySources(): List<SourceEntry> {
        val pm = applicationContext.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
        val map = LinkedHashMap<String, SourceEntry>()
        resolved.forEach { info ->
            val pkg = info.activityInfo.applicationInfo.packageName
            if (pkg == packageName || map.containsKey(pkg)) return@forEach
            val label = runCatching {
                pm.getApplicationLabel(info.activityInfo.applicationInfo).toString()
            }.getOrDefault(pkg)
            map[pkg] = SourceEntry(pkg, label)
        }
        sourceSettings.enabledPackages().forEach { pkg ->
            if (pkg == packageName || map.containsKey(pkg)) return@forEach
            val label = runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull()
            if (label != null) map[pkg] = SourceEntry(pkg, label)
        }
        val collator = Collator.getInstance(Locale.getDefault())
        return map.values.sortedWith(Comparator { a, b -> collator.compare(a.label, b.label) })
    }

    private fun renderSourceRows() {
        val container = sourceListContainer ?: return
        if (currentTab != TAB_SOURCES) return
        container.removeAllViews()
        val entries = sourceEntries
        if (entries == null) {
            val message = if (sourceLoadError != null) {
                "读取应用列表失败：$sourceLoadError。请点击右上角刷新重试。"
            } else {
                "正在读取已安装应用…"
            }
            container.addView(
                Ui.textView(this, message, 12f, IslandColors.TEXT_SECONDARY).apply {
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                },
                lp(MATCH, WRAP)
            )
            return
        }
        val query = sourceQuery.trim().lowercase(Locale.ROOT)
        val filtered = if (query.isEmpty()) entries else entries.filter {
            it.label.lowercase(Locale.ROOT).contains(query) || it.packageName.lowercase(Locale.ROOT).contains(query)
        }
        if (filtered.isEmpty()) {
            container.addView(
                Ui.textView(this, "没有匹配的应用", 12f, IslandColors.TEXT_SECONDARY).apply {
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                },
                lp(MATCH, WRAP)
            )
            updateSourceCount()
            return
        }
        val allowAll = sourceSettings.allowAll
        filtered.forEachIndexed { index, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(9), dp(8), dp(9))
                alpha = if (allowAll) 0.55f else 1f
            }
            row.addView(AppIcons.avatar(this, entry.packageName, entry.label, 38), lp(38, 38))
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            column.addView(Ui.textView(this, entry.label, 13.5f, IslandColors.TEXT, "medium", 1))
            column.addView(
                Ui.textView(this, entry.packageName, 10.5f, IslandColors.TEXT_TERTIARY, maxLines = 1),
                lp(WRAP, WRAP, top = 1)
            )
            row.addView(column, lp(0, WRAP, 1f, ms = 10))
            val switch = IslandSwitch(this).apply {
                setChecked(sourceSettings.isEnabled(entry.packageName))
                isEnabled = !allowAll
                contentDescription = "${entry.label} 通知来源"
                onCheckedChange = { checked ->
                    sourceSettings.setEnabled(entry.packageName, checked)
                    updateSourceCount()
                    notifySettingsChanged()
                }
            }
            row.addView(switch, lp(46, 27, ms = 8))
            container.addView(row, lp(MATCH, WRAP))
            if (index < filtered.lastIndex) {
                container.addView(
                    Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.055f)),
                    LinearLayout.LayoutParams(MATCH, dp(1)).apply { marginStart = dp(56) }
                )
            }
        }
        updateSourceCount()
    }

    private fun updateSourceCount() {
        val count = sourceSettings.enabledPackages().size
        val allowAll = sourceSettings.allowAll
        sourceCountLabel?.text = if (allowAll) {
            "已允许全部应用 · 单独勾选 $count 个"
        } else {
            "已选择 $count 个应用"
        }
        sourceModeNote?.apply {
            text = if (allowAll) {
                "全部来源已开启：系统核心与系统界面仍保持关闭；下方单独勾选将在关闭「允许所有应用」后生效。"
            } else {
                "只处理下方已开启应用的通知；来源关闭只影响之后的新通知。"
            }
            setTextColor(if (allowAll) IslandColors.PRIMARY else IslandColors.TEXT_TERTIARY)
        }
    }

    // -- history page ---------------------------------------------------------

    private fun buildHistoryPage() {
        addPageHeader(
            "历史记录",
            "已完成、已关闭、已过期或来源被移除的事件会保留在这里；可恢复为活动事件或永久删除。"
        )
        val now = System.currentTimeMillis()
        val history = repository.history(now)
        if (history.isEmpty()) {
            val emptyCard = surfaceCard()
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(8), dp(18), dp(8), dp(10))
            }
            box.addView(Ui.iconView(this, R.drawable.ic_history, IslandColors.TEXT_TERTIARY, 32), lp(32, 32))
            box.addView(
                Ui.textView(this, "还没有历史记录", 14f, IslandColors.TEXT, "medium", 1),
                lp(WRAP, WRAP, top = 10)
            )
            box.addView(
                Ui.textView(
                    this,
                    "通过系统通知或应用内操作完成、关闭，或等待事件过期后，就会出现在这里。",
                    11.5f,
                    IslandColors.TEXT_SECONDARY,
                    maxLines = 3
                ).apply { gravity = Gravity.CENTER },
                lp(MATCH, WRAP, top = 4)
            )
            emptyCard.addView(box, lp(MATCH, WRAP))
            pageHost.addView(emptyCard, lp(MATCH, WRAP))
            return
        }
        val summaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        summaryRow.addView(
            Ui.textView(this, "共 ${history.size} 条已结束事件", 12f, IslandColors.TEXT_SECONDARY, "medium", 1),
            lp(0, WRAP, 1f)
        )
        summaryRow.addView(
            Ui.textView(this, "清空历史", 11.5f, IslandColors.DANGER, "medium", 1).apply {
                setPadding(dp(9), dp(5), dp(9), dp(5))
                background = Ui.ripple(Ui.rounded(IslandColors.alpha(IslandColors.DANGER, 0.10f), dp(10).toFloat()), 0x22FFFFFF)
                setOnClickListener { confirmClearHistory() }
            },
            lp(WRAP, WRAP, ms = 8)
        )
        pageHost.addView(summaryRow, lp(MATCH, WRAP, bottom = 8))
        history.forEach { event ->
            pageHost.addView(buildHistoryCard(event, now), lp(MATCH, WRAP, bottom = 8))
        }
    }

    private fun buildHistoryCard(event: IslandEvent, now: Long): View {
        val bg = Ui.rounded(
            IslandColors.SURFACE,
            dp(20).toFloat(),
            IslandColors.alpha(IslandColors.TEXT, 0.065f),
            dp(1).toFloat()
        )
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(11))
            background = Ui.ripple(bg, 0x22FFFFFF)
            setOnClickListener { showHistoryDetail(event) }
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(iconBubble(EventUi.typeIcon(event.type), EventUi.typeColor(event.type), 32), lp(32, 32))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            Ui.textView(this, event.sourceLabel.ifBlank { event.sourcePackage }, 11f, IslandColors.TEXT_SECONDARY, "medium", 1)
        )
        column.addView(
            Ui.textView(this, TimeFormat.relative(now, event.lifecycleChangedAtMillis ?: event.updatedAtMillis), 10f, IslandColors.TEXT_TERTIARY, maxLines = 1),
            lp(WRAP, WRAP, top = 1)
        )
        top.addView(column, lp(0, WRAP, 1f, ms = 9))
        val closeColor = EventUi.closeReasonColor(event.closeReason)
        top.addView(
            Ui.pill(
                this,
                closeReasonLabel(event.closeReason),
                closeColor,
                IslandColors.alpha(closeColor, 0.14f),
                sizeSp = 10f,
                paddingH = 8,
                paddingV = 4
            )
        )
        card.addView(top, lp(MATCH, WRAP))
        card.addView(
            Ui.textView(this, event.displayTitle.ifBlank { event.sourceLabel }, 14.5f, IslandColors.TEXT, "medium", 2),
            lp(MATCH, WRAP, top = 9)
        )
        val code = event.pickupCode
        if (!code.isNullOrBlank()) {
            card.addView(
                Ui.pill(
                    this,
                    "取餐码 $code",
                    IslandColors.CYAN,
                    IslandColors.alpha(IslandColors.CYAN, 0.13f),
                    sizeSp = 10.5f,
                    paddingH = 8,
                    paddingV = 4,
                    strokeColor = IslandColors.alpha(IslandColors.CYAN, 0.25f)
                ),
                lp(WRAP, WRAP, top = 6)
            )
        }
        val snippet = historySnippet(event, now)
        if (snippet.isNotBlank() && snippet != event.displayTitle) {
            card.addView(
                Ui.textView(this, snippet, 11.5f, IslandColors.TEXT_SECONDARY, maxLines = 2, lineSpacingMultiplier = 1.1f),
                lp(MATCH, WRAP, top = 5)
            )
        }
        return card
    }

    private fun historySnippet(event: IslandEvent, now: Long): String {
        val parts = mutableListOf<String>()
        when (event.type) {
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP -> {
                parts += IslandEvent.statusLabel(event.progress)
                if (event.pickupCode.isNullOrBlank()) {
                    event.body.lineSequence().firstOrNull { it.isNotBlank() && it != event.title }?.let { parts += it.take(80) }
                }
            }
            IslandEventType.MUSIC -> {
                event.artist?.takeIf { it.isNotBlank() }?.let { parts += it }
                parts += event.playbackStatus.label
            }
            IslandEventType.NAVIGATION -> {
                event.navigationInstruction?.takeIf { it.isNotBlank() }?.let { parts += it.take(80) }
                event.destination?.takeIf { it.isNotBlank() }?.let { parts += "前往 $it" }
            }
            IslandEventType.GENERAL -> {
                event.body.lineSequence().firstOrNull { it.isNotBlank() }?.let { parts += it.take(90) }
            }
        }
        return parts.distinct().joinToString(" · ")
    }

    private fun closeReasonLabel(reason: CloseReason?): String = EventUi.closeReasonLabel(reason)

    private fun showHistoryDetail(event: IslandEvent) {
        val content = buildEventDetailContent(event)
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            addView(content, FrameLayout.LayoutParams(MATCH, WRAP))
        }
        AlertDialog.Builder(this)
            .setTitle("事件详情")
            .setView(scroll)
            .setPositiveButton("恢复活动") { _, _ -> restoreEvent(event) }
            .setNegativeButton("永久删除") { _, _ -> confirmDeleteEvent(event) }
            .setNeutralButton("关闭", null)
            .show()
    }

    private fun buildEventDetailContent(event: IslandEvent): View {
        val now = System.currentTimeMillis()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(12))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(2), 0, dp(8))
        }
        top.addView(AppIcons.avatar(this, event.sourcePackage, event.sourceLabel, 36), lp(36, 36))
        val topColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        topColumn.addView(Ui.textView(this, event.sourceLabel.ifBlank { event.sourcePackage }, 12.5f, IslandColors.TEXT_SECONDARY, "medium", 1))
        topColumn.addView(
            Ui.textView(this, "${event.type.label} · ${TimeFormat.orderTime(event.updatedAtMillis)}", 10.5f, IslandColors.TEXT_TERTIARY, maxLines = 1),
            lp(WRAP, WRAP, top = 1)
        )
        top.addView(topColumn, lp(0, WRAP, 1f, ms = 10))
        container.addView(top, lp(MATCH, WRAP))
        container.addView(Ui.textView(this, event.displayTitle.ifBlank { event.sourceLabel }, 18f, IslandColors.TEXT, "bold", 3, 1.08f))
        if (!event.pickupCode.isNullOrBlank()) {
            container.addView(
                Ui.textView(this, "取餐码 ${event.pickupCode}", 20f, IslandColors.CYAN, "mono", 1).apply { letterSpacing = 0.04f },
                lp(WRAP, WRAP, top = 8)
            )
        }
        val fields = mutableListOf<Pair<String, String>>()
        when (event.type) {
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP -> {
                fields += "状态" to IslandEvent.statusLabel(event.progress)
                event.providerOrderId?.let { fields += "订单号" to it }
            }
            IslandEventType.MUSIC -> {
                fields += "播放状态" to event.playbackStatus.label
                event.artist?.let { fields += "歌手" to it }
                event.album?.let { fields += "专辑" to it }
                fields += "可用控制" to if (event.mediaActions.isEmpty()) "播放器未声明" else event.mediaActions.joinToString(" / ") { it.name }
            }
            IslandEventType.NAVIGATION -> {
                event.navigationInstruction?.let { fields += "路线指令" to it }
                event.navigationDistance?.let { fields += "距离" to it }
                event.navigationEta?.let { fields += "预计时间" to it }
                event.destination?.let { fields += "目的地" to it }
            }
            IslandEventType.GENERAL -> Unit
        }
        if (event.body.isNotBlank()) {
            fields += "来源内容" to event.body
        }
        fields += "开始时间" to TimeFormat.orderTime(event.createdAtMillis)
        fields += "最近更新" to TimeFormat.orderTime(event.updatedAtMillis)
        (event.lifecycleChangedAtMillis)?.let { fields += "结束时间" to TimeFormat.orderTime(it) }
        fields.forEach { (label, value) ->
            container.addView(
                Ui.textView(this, label, 10.5f, IslandColors.TEXT_TERTIARY, "medium", 1),
                lp(MATCH, WRAP, top = 10)
            )
            container.addView(
                Ui.textView(this, value, 12.5f, IslandColors.TEXT, maxLines = 8, lineSpacingMultiplier = 1.12f),
                lp(MATCH, WRAP, top = 2)
            )
        }
        container.addView(
            Ui.textView(
                this,
                "记录时间：${TimeFormat.relative(now, event.lifecycleChangedAtMillis ?: event.updatedAtMillis)}",
                10.5f,
                IslandColors.TEXT_TERTIARY,
                maxLines = 1
            ),
            lp(MATCH, WRAP, top = 12)
        )
        return container
    }

    private fun restoreEvent(event: IslandEvent) {
        val restored = runCatching {
            repository.updateLifecycle(event.id, com.oneisland.core.events.UserLifecycle.ACTIVE, System.currentTimeMillis())
        }.getOrElse {
            diagnostics.recordError("恢复事件失败：${it.javaClass.simpleName}")
            false
        }
        if (restored) {
            reconcileLiveNotification(clearDismissal = true)
            sendBroadcast(Intent(AppActions.EVENTS_CHANGED).setPackage(packageName))
            showToast("已恢复为活动事件；符合条件时会重新发布实时活动通知")
            showTab(TAB_HISTORY, preserveScroll = true)
        } else {
            showToast("恢复失败，事件可能已被删除")
        }
    }

    private fun confirmDeleteEvent(event: IslandEvent) {
        AlertDialog.Builder(this)
            .setTitle("永久删除")
            .setMessage("删除后无法恢复。仅删除本机保存的这条事件记录。")
            .setPositiveButton("删除") { _, _ ->
                if (repository.delete(event.id)) {
                    showToast("已删除")
                    showTab(TAB_HISTORY, preserveScroll = true)
                } else {
                    showToast("事件不存在或已删除")
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun confirmClearHistory() {
        AlertDialog.Builder(this)
            .setTitle("清空历史")
            .setMessage("将永久删除全部已结束事件记录，不影响当前活动事件。")
            .setPositiveButton("清空") { _, _ ->
                val removed = repository.clearHistory()
                diagnostics.log("用户清空历史：$removed 条")
                showToast("已清空 $removed 条历史记录")
                showTab(TAB_HISTORY, preserveScroll = true)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // -- diagnostics page -----------------------------------------------------

    private fun buildDiagnosticsPage() {
        addPageHeader("诊断中心", "检查权限、监听与系统通知/实时更新状态，查看不含通知内容的诊断日志，并复制反馈信息。")
        val now = System.currentTimeMillis()
        val permissions = readPermissions()
        val summary = diagnostics.summary()
        val activeCount = visibleActiveEvents(now).size
        val historyCount = repository.history(now).size
        val statusCard = surfaceCard()
        statusCard.addView(Ui.textView(this, "运行状态", 15.5f, IslandColors.TEXT, "bold", 1))
        statusCard.addView(Ui.spacer(this, 5))
        addInfoRow(
            statusCard,
            "通知访问",
            if (permissions.listenerAccess) "已授权" else "未授权",
            if (permissions.listenerAccess) IslandColors.SUCCESS else IslandColors.DANGER,
            true
        )
        val listenerConnection = when {
            !permissions.listenerAccess -> "未启动" to IslandColors.DANGER
            ListenerRuntime.connected -> "已连接" to IslandColors.SUCCESS
            else -> "等待系统连接" to IslandColors.WARNING
        }
        addInfoRow(statusCard, "监听服务", listenerConnection.first, listenerConnection.second, true)
        addInfoRow(
            statusCard,
            "系统通知",
            if (permissions.postNotifications) "已允许" else "未允许",
            if (permissions.postNotifications) IslandColors.SUCCESS else IslandColors.WARNING,
            true
        )
        val liveUpdateValue = when {
            !permissions.liveUpdatesSupported -> "系统不支持"
            permissions.promotionAllowed -> "已允许"
            else -> "未允许"
        }
        val liveUpdateColor = when {
            !permissions.liveUpdatesSupported -> IslandColors.TEXT_TERTIARY
            permissions.promotionAllowed -> IslandColors.SUCCESS
            else -> IslandColors.WARNING
        }
        addInfoRow(statusCard, "实时更新", liveUpdateValue, liveUpdateColor, true)
        val runtimeValue = buildString {
            append(if (!appSettings.liveNotificationsEnabled) "已暂停" else LiveNotificationRuntime.state.label)
            if (appSettings.liveNotificationsEnabled && LiveNotificationRuntime.state == LiveNotificationState.POSTED) {
                when {
                    LiveNotificationRuntime.promoted -> append(" · Live Update")
                    LiveNotificationRuntime.promotionRequested -> append(" · 已请求 Live Update")
                    else -> append(" · 标准通知")
                }
            }
        }
        val runtimeColor = when {
            !appSettings.liveNotificationsEnabled -> IslandColors.TEXT_SECONDARY
            LiveNotificationRuntime.state == LiveNotificationState.POSTED -> IslandColors.SUCCESS
            LiveNotificationRuntime.state == LiveNotificationState.ERROR -> IslandColors.DANGER
            LiveNotificationRuntime.state == LiveNotificationState.SUPPRESSED -> IslandColors.TEXT_SECONDARY
            LiveNotificationRuntime.state == LiveNotificationState.NO_NOTIFICATION_PERMISSION ||
                LiveNotificationRuntime.state == LiveNotificationState.SYSTEM_NOTIFICATIONS_OFF ||
                LiveNotificationRuntime.state == LiveNotificationState.CHANNEL_BLOCKED -> IslandColors.WARNING
            else -> IslandColors.TEXT_SECONDARY
        }
        addInfoRow(statusCard, "实时活动通知", runtimeValue, runtimeColor, true)
        addInfoRow(
            statusCard,
            "普通通知系统镜像",
            if (appSettings.generalSystemNotificationsEnabled) "开启" else "关闭",
            if (appSettings.generalSystemNotificationsEnabled) IslandColors.SUCCESS else IslandColors.TEXT_SECONDARY,
            true
        )
        addInfoRow(
            statusCard,
            "电池优化",
            if (permissions.batteryUnrestricted) "不受限制" else "可能受限",
            if (permissions.batteryUnrestricted) IslandColors.SUCCESS else IslandColors.WARNING,
            true
        )
        addInfoRow(statusCard, "活动 / 历史事件", "$activeCount / $historyCount", IslandColors.TEXT, true)
        addInfoRow(statusCard, "已接收 / 已忽略", "${summary.acceptedCount} / ${summary.ignoredCount}", IslandColors.TEXT, true)
        addInfoRow(
            statusCard,
            "最近连接",
            summary.lastListenerConnectedAtMillis?.let { TimeFormat.dateTime(it) } ?: "尚未连接",
            IslandColors.TEXT_SECONDARY,
            true
        )
        addInfoRow(
            statusCard,
            "设备 / 系统",
            "${Build.MANUFACTURER} ${Build.MODEL} · ${androidVersionLabel()}",
            IslandColors.TEXT_SECONDARY,
            false
        )
        val lastError = summary.lastError
        if (!lastError.isNullOrBlank()) {
            val errorBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = Ui.rounded(IslandColors.alpha(IslandColors.DANGER, 0.11f), dp(13).toFloat(), IslandColors.alpha(IslandColors.DANGER, 0.26f), dp(1).toFloat())
            }
            errorBox.addView(Ui.textView(this, "最近错误", 10.5f, IslandColors.DANGER, "medium", 1))
            errorBox.addView(
                Ui.textView(this, lastError, 11.5f, IslandColors.TEXT, maxLines = 5, lineSpacingMultiplier = 1.1f),
                lp(MATCH, WRAP, top = 3)
            )
            summary.lastErrorAtMillis?.let {
                errorBox.addView(
                    Ui.textView(this, TimeFormat.dateTime(it), 10f, IslandColors.TEXT_TERTIARY, maxLines = 1),
                    lp(MATCH, WRAP, top = 3)
                )
            }
            statusCard.addView(errorBox, lp(MATCH, WRAP, top = 10))
        }
        pageHost.addView(statusCard, lp(MATCH, WRAP))

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(
            styledButton("复制诊断", R.drawable.ic_copy, secondaryButtonBackground(), IslandColors.TEXT, IslandColors.TEXT_SECONDARY) {
                copyDiagnostics()
            },
            lp(0, WRAP, 1f, me = 6)
        )
        actions.addView(
            styledButton("清空日志", R.drawable.ic_trash, secondaryButtonBackground(), IslandColors.TEXT, IslandColors.TEXT_SECONDARY) {
                confirmClearLogs()
            },
            lp(0, WRAP, 1f, ms = 6)
        )
        pageHost.addView(actions, lp(MATCH, WRAP, top = 12))

        val helpCard = surfaceCard()
        helpCard.addView(Ui.textView(this, "三星 / One UI 9.5 排查", 15.5f, IslandColors.TEXT, "bold", 1))
        helpCard.addView(
            Ui.textView(this, "如果实时活动没有显示、没有进入状态栏/灵动岛，或在 Android 13+ 无法开启通知访问，请逐项检查：", 11f, IslandColors.TEXT_SECONDARY, maxLines = 3, lineSpacingMultiplier = 1.1f),
            lp(MATCH, WRAP, top = 2)
        )
        val tips = listOf(
            "One UI 9.5 的灵动岛基于 Android 的系统通知/实时活动实现。本应用不再绘制悬浮窗，而是发布系统通知并请求 Live Update。",
            "One UI 省电：设置 → 应用 → One Island → 电池 → 不受限制，并在最近任务中锁定应用，避免通知监听被停止。",
            "通知访问开关为灰色：应用信息 → 右上角 ⋮ → 允许受限设置（侧载 APK 在 Android 13+ 可能被限制）。",
            "Android 16/17 的通知访问详情页新增「实时 / 通知 / 静默」类型过滤，请确保都保持开启，否则对应通知不会到达。",
            "确认 One Island 的系统通知和 Live Updates 已允许（设置 → 通知 → One Island），且实时活动通知渠道未被关闭。",
            "Live Updates 只适合进行中的活动：One Island 只为订单/外卖/取餐/导航请求提升；普通聊天与提醒不会成为 Live Update，但会以 One Island 普通系统通知镜像（默认开启，可在显示偏好关闭）；音乐由系统媒体通知负责。",
            "如果从通知栏收起了实时活动，相同活动不会自动重发；出现新实时活动，或在应用内点击“重新显示通知”后会恢复。",
            "只在「来源」中启用的应用会被处理；关闭来源不会删除已有事件。部分导航/通知使用 RemoteViews 绘制，Android 不会暴露具体文字，此时只展示可读取字段。"
        )
        tips.forEachIndexed { index, tip -> addTipRow(helpCard, index + 1, tip, index < tips.lastIndex) }
        addLinkRow(helpCard, "打开应用信息") { SystemPermissions.openAppDetails(this) }
        addLinkRow(helpCard, "打开通知访问设置") { SystemPermissions.openNotificationListenerSettings(this) }
        addLinkRow(helpCard, "打开系统通知设置") { SystemPermissions.openAppNotificationSettings(this) }
        if (permissions.liveUpdatesSupported) {
            addLinkRow(helpCard, "打开实时更新（Live Updates）设置") { SystemPermissions.openNotificationPromotionSettings(this) }
        }
        addLinkRow(helpCard, "打开电池优化设置", showDivider = false) { SystemPermissions.openBatterySettings(this) }
        pageHost.addView(helpCard, lp(MATCH, WRAP, top = 12))

        val logCard = surfaceCard()
        val logTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        logTop.addView(
            Ui.textView(this, "最近日志", 15.5f, IslandColors.TEXT, "bold", 1),
            lp(0, WRAP, 1f)
        )
        logTop.addView(Ui.pill(this, "不含通知正文", IslandColors.TEXT_SECONDARY, IslandColors.alpha(IslandColors.TEXT, 0.06f), sizeSp = 9.5f, paddingH = 8, paddingV = 4))
        logCard.addView(logTop, lp(MATCH, WRAP))
        logCard.addView(Ui.spacer(this, 5))
        val logs = diagnostics.recent(120)
        if (logs.isEmpty()) {
            logCard.addView(
                Ui.textView(this, "暂无诊断日志。监听服务连接、系统通知发布与媒体控制状态变化会记录在这里。", 11.5f, IslandColors.TEXT_TERTIARY, maxLines = 3),
                lp(MATCH, WRAP, top = 6)
            )
        } else {
            logs.forEach { entry -> addLogRow(logCard, entry.timestampMillis, entry.level, entry.message) }
        }
        pageHost.addView(logCard, lp(MATCH, WRAP, top = 12))
    }

    private fun addInfoRow(container: LinearLayout, label: String, value: String, valueColor: Int, showDivider: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(
            Ui.textView(this, label, 11.5f, IslandColors.TEXT_SECONDARY, maxLines = 1),
            lp(WRAP, WRAP)
        )
        row.addView(View(this), lp(0, 1, 1f))
        row.addView(
            Ui.textView(this, value, 12f, valueColor, "medium", 3).apply { gravity = Gravity.END },
            lp(0, WRAP, 1f, ms = 10).apply { gravity = Gravity.END }
        )
        container.addView(row, lp(MATCH, WRAP))
        if (showDivider) container.addView(Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.055f)), lp(MATCH, 1))
    }

    private fun addTipRow(container: LinearLayout, number: Int, text: String, showDivider: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(9), 0, dp(9))
        }
        row.addView(
            Ui.pill(
                this,
                number.toString(),
                IslandColors.PRIMARY,
                IslandColors.alpha(IslandColors.PRIMARY, 0.14f),
                sizeSp = 10f,
                paddingH = 7,
                paddingV = 4,
                weight = "bold"
            ),
            lp(WRAP, WRAP, ms = 0)
        )
        row.addView(
            Ui.textView(this, text, 11.3f, IslandColors.TEXT_SECONDARY, maxLines = 4, lineSpacingMultiplier = 1.12f),
            lp(0, WRAP, 1f, ms = 9)
        )
        container.addView(row, lp(MATCH, WRAP))
        if (showDivider) container.addView(Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.055f)), lp(MATCH, 1))
    }

    private fun addLinkRow(container: LinearLayout, title: String, showDivider: Boolean = true, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
            background = Ui.ripple(Ui.rounded(Color.TRANSPARENT, dp(10).toFloat()), 0x22FFFFFF)
            setOnClickListener { onClick() }
        }
        row.addView(Ui.textView(this, title, 12.5f, IslandColors.TEXT, "medium", 1), lp(0, WRAP, 1f))
        row.addView(Ui.iconView(this, R.drawable.ic_chevron_right, IslandColors.TEXT_TERTIARY, 18), lp(18, 18))
        container.addView(row, lp(MATCH, WRAP))
        if (showDivider) container.addView(Ui.divider(this, IslandColors.alpha(IslandColors.TEXT, 0.055f)), lp(MATCH, 1))
    }

    private fun addLogRow(container: LinearLayout, timestamp: Long, level: String, message: String) {
        val color = when (level) {
            "E" -> IslandColors.DANGER
            "W" -> IslandColors.WARNING
            else -> IslandColors.TEXT_SECONDARY
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            setPadding(0, dp(5), 0, dp(5))
        }
        row.addView(
            Ui.textView(this, TimeFormat.dateTime(timestamp), 9.5f, IslandColors.TEXT_TERTIARY, "mono", 1),
            lp(78, WRAP)
        )
        val dot = View(this).apply { background = Ui.rounded(color, dp(3).toFloat()) }
        row.addView(dot, lp(6, 6, top = 4))
        row.addView(
            Ui.textView(this, message, 10.8f, color, maxLines = 4, lineSpacingMultiplier = 1.1f),
            lp(0, WRAP, 1f, ms = 6)
        )
        container.addView(row, lp(MATCH, WRAP))
    }

    private fun copyDiagnostics() {
        val snapshot = diagnostics.summary()
        val logs = diagnostics.recent(120)
        val text = buildString {
            appendLine("One Island 诊断信息")
            appendLine("时间: ${TimeFormat.dateTime(System.currentTimeMillis())}")
            appendLine("版本: $versionName")
            appendLine("设备: ${Build.MANUFACTURER} ${Build.MODEL} / ${androidVersionLabel()}")
            appendLine("通知访问: ${if (SystemPermissions.hasNotificationListenerAccess(this@MainActivity)) "已授权" else "未授权"}")
            appendLine("监听服务: ${if (ListenerRuntime.connected) "已连接" else "未连接"}")
            appendLine("系统通知: ${if (SystemPermissions.canPostSystemNotifications(this@MainActivity)) "已允许" else "未允许"}")
            appendLine("实时更新支持: ${if (SystemPermissions.supportsLiveUpdates()) "是（Android 16.1+/17+）" else "否"}")
            appendLine("实时更新权限: ${if (SystemPermissions.canPostPromotedNotifications(this@MainActivity)) "已允许" else "未允许"}")
            appendLine("实时活动通知: ${if (!appSettings.liveNotificationsEnabled) "已暂停" else LiveNotificationRuntime.state.label}" +
                if (LiveNotificationRuntime.state == LiveNotificationState.POSTED && LiveNotificationRuntime.promotionRequested) "（已请求 Live Update）" else "")
            appendLine("普通通知系统镜像: ${if (appSettings.generalSystemNotificationsEnabled) "开启" else "关闭"}")
            appendLine("电池优化: ${if (SystemPermissions.isIgnoringBatteryOptimizations(this@MainActivity)) "不受限制" else "可能受限"}")
            appendLine("通知来源: ${if (sourceSettings.allowAll) "全部（单独勾选 ${sourceSettings.enabledPackages().size} 个）" else "已选 ${sourceSettings.enabledPackages().size} 个"}")
            appendLine("已接收/忽略: ${snapshot.acceptedCount}/${snapshot.ignoredCount}")
            appendLine("最近错误: ${snapshot.lastError ?: "无"}")
            appendLine("---- 日志（不含通知正文）----")
            logs.forEach { entry ->
                appendLine("${TimeFormat.dateTime(entry.timestampMillis)} [${entry.level}] ${entry.message}")
            }
        }
        runCatching {
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText("One Island 诊断信息", text))
        }.onSuccess {
            showToast("诊断信息已复制（不含通知内容）")
        }.onFailure {
            showToast("复制失败，请重试")
        }
    }

    private fun confirmClearLogs() {
        AlertDialog.Builder(this)
            .setTitle("清空日志")
            .setMessage("只清空诊断日志和最近错误记录；不影响事件、历史与设置。")
            .setPositiveButton("清空") { _, _ ->
                diagnostics.clearLogs()
                showToast("诊断日志已清空")
                showTab(TAB_DIAGNOSTICS, preserveScroll = true)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // -- small helpers --------------------------------------------------------

    private fun androidVersionLabel(): String {
        if (Build.VERSION.SDK_INT >= 36) {
            val minor = Build.getMinorSdkVersion(Build.VERSION.SDK_INT_FULL)
            return "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}${if (minor > 0) ".$minor" else ""})"
        }
        return "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
    }

    private fun dp(value: Int): Int = Ui.dp(this, value)

    private fun dp(value: Float): Int = Ui.dp(this, value)

    private fun lp(
        wDp: Int = WRAP,
        hDp: Int = WRAP,
        weight: Float = 0f,
        top: Int = 0,
        bottom: Int = 0,
        ms: Int = 0,
        me: Int = 0
    ): LinearLayout.LayoutParams {
        val width = if (wDp == MATCH || wDp == WRAP) wDp else dp(wDp)
        val height = if (hDp == MATCH || hDp == WRAP) hDp else dp(hDp)
        return LinearLayout.LayoutParams(width, height, weight).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
            marginStart = dp(ms)
            marginEnd = dp(me)
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
}
