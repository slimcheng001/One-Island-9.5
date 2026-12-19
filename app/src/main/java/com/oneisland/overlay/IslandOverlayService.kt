package com.oneisland.overlay

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.oneisland.MainActivity
import com.oneisland.R
import com.oneisland.core.AppActions
import com.oneisland.core.diagnostics.DiagnosticsStore
import com.oneisland.core.diagnostics.ListenerRuntime
import com.oneisland.core.events.EventPolicy
import com.oneisland.core.events.EventRepository
import com.oneisland.core.events.IslandEvent
import com.oneisland.core.events.IslandEligibility
import com.oneisland.core.events.IslandEventType
import com.oneisland.core.events.MediaAction
import com.oneisland.core.events.OrderProgress
import com.oneisland.core.events.PlaybackStatus
import com.oneisland.core.events.UserLifecycle
import com.oneisland.core.settings.AppSettings
import com.oneisland.core.util.TimeFormat
import com.oneisland.media.MediaSessionRegistry
import com.oneisland.notifications.IslandNotificationListener
import com.oneisland.ui.AppIcons
import com.oneisland.ui.EventUi
import com.oneisland.ui.IslandColors
import com.oneisland.ui.IslandLogoView
import com.oneisland.ui.MaxHeightScrollView
import com.oneisland.ui.SystemPermissions
import com.oneisland.ui.Ui

/**
 * Transient, self-drawn One UI 9.5-style island.
 *
 * It is started only while there is at least one island-worthy activity (ongoing
 * order/delivery/pickup/navigation or live media), shows a compact black pill, morphs into
 * an expanded card on tap and cycles activities on horizontal swipe. When the last activity
 * ends, is dismissed or disappears, the island animates away and this service stops.
 *
 * Logic and motion values are adapted from Mohnish Island (MIT, see IslandMotion.kt). The
 * OS-native Live Updates notification path is intentionally not used: this is our own
 * temporary overlay, not One UI's system island.
 */
class IslandOverlayService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val repository: EventRepository by lazy { EventRepository(applicationContext) }
    private val diagnostics: DiagnosticsStore by lazy { DiagnosticsStore(applicationContext) }
    private val appSettings: AppSettings by lazy { AppSettings(applicationContext) }
    private val artworkCache = LruCache<String, Bitmap>(12)

    private var windowManager: WindowManager? = null
    private var root: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null
    private var expanded = false
    private var running = false
    private var failed = false
    private var lastListenerAccess: Boolean? = null
    private var previousIds: Set<String> = emptySet()
    private var orderedEvents: List<IslandEvent> = emptyList()
    private var focusedEventId: String? = null
    private var closing = false

    private val eventsChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_COLLAPSE_OVERLAY -> if (expanded) setExpanded(false, animate = true)
                else -> if (running) refresh()
            }
        }
    }

    private val expiryRunnable = Runnable {
        runCatching { repository.purgeExpired() }
            .onFailure { diagnostics.recordError("清理过期事件失败：${it.javaClass.simpleName}") }
        notifyEventsChanged()
    }
    private val autoCollapseRunnable = Runnable { if (expanded) setExpanded(false, animate = true) }
    private val permissionCheck = object : Runnable {
        override fun run() {
            if (!running) return
            if (!SystemPermissions.hasOverlayAccess(this@IslandOverlayService)) {
                fail("悬浮窗权限已被撤销，灵动岛已停止")
                return
            }
            val listenerAccess = SystemPermissions.hasNotificationListenerAccess(this@IslandOverlayService)
            if (lastListenerAccess != listenerAccess) {
                lastListenerAccess = listenerAccess
                refresh()
            }
            handler.postDelayed(this, PERMISSION_CHECK_INTERVAL_MS)
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onCreate() {
        super.onCreate()
        if (!startForegroundSafely()) {
            failed = true
            stopSelf()
            return
        }
        if (!SystemPermissions.hasOverlayAccess(this)) {
            failed = true
            val message = "缺少悬浮窗权限，无法显示灵动岛"
            diagnostics.recordError(message)
            OverlayRuntime.set(OverlayState.ERROR, message)
            notifyStateChanged()
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        lastListenerAccess = SystemPermissions.hasNotificationListenerAccess(this)
        if (!appSettings.islandEnabled || lastListenerAccess != true || currentEligibleEvents().isEmpty()) {
            diagnostics.log("没有可显示的实时活动，灵动岛不出现")
            OverlayRuntime.set(OverlayState.STOPPED)
            stopSelf()
            return
        }
        val filter = IntentFilter(AppActions.ISLAND_SYNC).apply {
            addAction(AppActions.SETTINGS_CHANGED)
            addAction(ACTION_COLLAPSE_OVERLAY)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(eventsChangedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(eventsChangedReceiver, filter)
        }
        createOverlay()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            diagnostics.log("用户从常驻通知停止灵动岛")
            stopSelf()
            return START_NOT_STICKY
        }
        if (failed) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running) refresh()
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running) refresh()
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(eventsChangedReceiver) }
        removeOverlayView()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        if (!failed) {
            OverlayRuntime.set(OverlayState.STOPPED)
            notifyStateChanged()
            diagnostics.log("灵动岛悬浮窗已停止")
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    // -- lifecycle and window -------------------------------------------------

    private fun startForegroundSafely(): Boolean {
        return try {
            createNotificationChannel()
            val notification = buildRuntimeNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (error: Exception) {
            val message = "启动前台服务失败：${error.javaClass.simpleName}"
            failed = true
            diagnostics.recordError(message)
            OverlayRuntime.set(OverlayState.ERROR, message)
            notifyStateChanged()
            false
        }
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "灵动岛运行状态",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "显示 One Island 灵动岛正在运行的常驻通知"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildRuntimeNotification(): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, IslandOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_close),
            "停止灵动岛",
            stopIntent
        ).build()
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle("One Island 灵动岛显示中")
            .setContentText("正在进行的外卖、取餐、导航与音乐显示在灵动岛；无活动时自动消失")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setColor(IslandColors.PRIMARY)
            .addAction(stopAction)
            .build()
    }

    private fun createOverlay() {
        val manager = windowManager ?: return
        val view = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        val layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            x = 0
            y = topInsetPx() + dp(6)
            title = "One Island"
        }
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE && expanded) {
                setExpanded(false, animate = true)
            }
            false
        }
        root = view
        params = layoutParams
        try {
            manager.addView(view, layoutParams)
        } catch (error: Exception) {
            root = null
            params = null
            failed = true
            val message = "无法显示悬浮窗：${error.javaClass.simpleName}"
            diagnostics.recordError(message)
            OverlayRuntime.set(OverlayState.ERROR, message)
            notifyStateChanged()
            stopSelf()
            return
        }
        running = true
        OverlayRuntime.set(OverlayState.RUNNING)
        notifyStateChanged()
        diagnostics.log("灵动岛悬浮窗已启动")
        refresh(animate = true)
        handler.postDelayed(permissionCheck, PERMISSION_CHECK_INTERVAL_MS)
    }

    private fun fail(message: String) {
        if (failed) return
        failed = true
        running = false
        handler.removeCallbacksAndMessages(null)
        diagnostics.recordError(message)
        OverlayRuntime.set(OverlayState.ERROR, message)
        notifyStateChanged()
        removeOverlayView()
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun removeOverlayView() {
        val view = root
        root = null
        params = null
        if (view != null) {
            runCatching { windowManager?.removeView(view) }
                .onFailure { diagnostics.log("移除悬浮窗时出现异常：${it.javaClass.simpleName}", "W") }
        }
    }

    // -- rendering ------------------------------------------------------------

    private fun currentEligibleEvents(now: Long = System.currentTimeMillis()): List<IslandEvent> =
        IslandEligibility.eligible(repository.active(now), appSettings.mediaEnabled)

    private fun refresh(animate: Boolean = false) {
        if (!running) return
        if (!SystemPermissions.hasOverlayAccess(this)) {
            fail("悬浮窗权限已被撤销，灵动岛已停止")
            return
        }
        lastListenerAccess = SystemPermissions.hasNotificationListenerAccess(this)
        val settings = appSettings
        val now = System.currentTimeMillis()
        val base = currentEligibleEvents(now)
        if (!settings.islandEnabled || lastListenerAccess != true || base.isEmpty()) {
            hideAndStop()
            return
        }
        if (closing) {
            closing = false
            root?.animate()?.cancel()
            root?.alpha = 1f
            root?.scaleX = 1f
            root?.scaleY = 1f
            root?.translationX = 0f
        }
        val ids = base.mapTo(mutableSetOf()) { it.id }
        val newIds = ids - previousIds
        if (focusedEventId == null || base.none { it.id == focusedEventId }) {
            focusedEventId = base.first().id
        }
        // A newly arrived activity becomes the focus; user swipes keep their chosen card.
        if (!expanded && previousIds.isNotEmpty() && newIds.isNotEmpty()) {
            focusedEventId = base.first().id
        }
        val focusIndex = base.indexOfFirst { it.id == focusedEventId }.coerceAtLeast(0)
        val events = base.drop(focusIndex) + base.take(focusIndex)
        orderedEvents = base
        val view = root ?: return
        render(view, events, now)
        val layoutParams = params
        if (layoutParams != null) {
            layoutParams.width = if (expanded) expandedWidthPx() else WindowManager.LayoutParams.WRAP_CONTENT
            layoutParams.height = WindowManager.LayoutParams.WRAP_CONTENT
            layoutParams.y = topInsetPx() + dp(6)
            runCatching { windowManager?.updateViewLayout(view, layoutParams) }
                .onFailure {
                    fail("更新悬浮窗位置失败：${it.javaClass.simpleName}")
                    return
                }
        }
        scheduleExpiry(base, now)
        scheduleAutoCollapse()
        if (animate || previousIds.isEmpty()) animateReveal(view)
        else if (!expanded && newIds.isNotEmpty()) pulse(view)
        previousIds = ids
    }

    /**
     * The last activity ended or left: shrink the island away, then stop the foreground
     * service (and its runtime notification). There is never an "idle" pill left on screen.
     */
    private fun hideAndStop() {
        if (closing) return
        closing = true
        handler.removeCallbacks(autoCollapseRunnable)
        handler.removeCallbacks(expiryRunnable)
        val view = root
        if (view == null) {
            stopSelf()
            return
        }
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .scaleX(0.28f)
            .scaleY(0.28f)
            .setDuration(IslandMotion.EXIT_MS.toLong())
            .setInterpolator(IslandMotion.fastOutSlowIn())
            .withEndAction { stopSelf() }
            .start()
        diagnostics.log("灵动岛自动收起（没有进行中的实时活动）")
    }

    private fun render(view: LinearLayout, events: List<IslandEvent>, now: Long) {
        view.removeAllViews()
        view.orientation = LinearLayout.VERTICAL
        view.setPadding(0, 0, 0, 0)
        view.setOnClickListener(null)
        if (expanded) renderExpanded(view, events, now) else renderCompact(view, events, now)
    }

    private fun renderCompact(view: LinearLayout, events: List<IslandEvent>, now: Long) {
        val radius = dp(26).toFloat()
        val background = Ui.gradient(
            intArrayOf(0xFF141416.toInt(), 0xFF030304.toInt()),
            radiusPx = radius,
            strokeColor = IslandColors.alpha(IslandColors.TEXT, 0.11f),
            strokeWidthPx = dp(1).toFloat()
        )
        view.background = background
        view.contentDescription = "One Island 灵动岛，点击展开，左右滑动切换实时活动"
        view.setOnClickListener(null)

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), dp(7), dp(10), dp(7))
            minimumHeight = dp(44)
        }
        val primary = events.firstOrNull()
        val textMaxWidth = minOf(dp(208), screenWidthPx() - dp(150)).coerceAtLeast(dp(96))
        if (primary == null) {
            row.addView(IslandLogoView(this), LinearLayout.LayoutParams(dp(28), dp(28)))
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            column.addView(
                Ui.textView(this, "One Island", 13.5f, IslandColors.TEXT, "medium", maxLines = 1),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            )
            val listenerAccess = lastListenerAccess == true
            val subtitle = when {
                !listenerAccess -> "通知访问未开启"
                !ListenerRuntime.connected -> "等待通知监听连接"
                else -> "等待真实通知"
            }
            val subtitleView = Ui.textView(
                this,
                subtitle,
                10.5f,
                if (!listenerAccess) IslandColors.WARNING else IslandColors.TEXT_TERTIARY,
                maxLines = 1
            )
            subtitleView.maxWidth = textMaxWidth
            column.addView(
                subtitleView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(1) }
            )
            row.addView(column, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
        } else {
            row.addView(compactAvatar(primary, 28), LinearLayout.LayoutParams(dp(28), dp(28)))
            val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val title = Ui.textView(
                this,
                primary.displayTitle.ifBlank { primary.sourceLabel },
                13.5f,
                IslandColors.TEXT,
                "medium",
                maxLines = 1
            )
            title.maxWidth = textMaxWidth
            column.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            val subtitleView = Ui.textView(
                this,
                compactSubtitle(primary),
                10.5f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 1
            )
            subtitleView.maxWidth = textMaxWidth
            column.addView(
                subtitleView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(1) }
            )
            row.addView(column, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
            if (events.size > 1) {
                val count = Ui.pill(
                    this,
                    events.size.toString(),
                    IslandColors.TEXT,
                    IslandColors.alpha(IslandColors.PRIMARY, 0.24f),
                    sizeSp = 10.5f,
                    paddingH = 7,
                    paddingV = 3,
                    weight = "bold"
                )
                row.addView(count, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(7)
                })
            }
        }
        val chevron = Ui.iconView(this, R.drawable.ic_chevron_down, IslandColors.TEXT_TERTIARY, 14)
        row.addView(chevron, LinearLayout.LayoutParams(dp(14), dp(14)).apply { marginStart = dp(6) })
        view.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        installCompactGestures(row, events.size)
    }

    private fun renderExpanded(view: LinearLayout, events: List<IslandEvent>, now: Long) {
        view.background = Ui.gradient(
            intArrayOf(0xFC17171A.toInt(), 0xFC050506.toInt()),
            radiusPx = dp(28).toFloat(),
            strokeColor = IslandColors.alpha(IslandColors.TEXT, 0.11f),
            strokeWidthPx = dp(1).toFloat()
        )
        view.contentDescription = "灵动岛已展开"
        view.isClickable = false
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(2), dp(2), dp(6))
            setOnClickListener { setExpanded(false, animate = true) }
        }
        header.addView(IslandLogoView(this), LinearLayout.LayoutParams(dp(28), dp(28)))
        val titleColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleColumn.addView(Ui.textView(this, "One Island", 14.5f, IslandColors.TEXT, "medium", maxLines = 1))
        titleColumn.addView(
            Ui.textView(
                this,
                if (events.isEmpty()) "暂无活动事件" else "${events.size} 项活动事件",
                10.5f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 1
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(1) }
        )
        header.addView(
            titleColumn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(9) }
        )
        header.addView(
            Ui.iconButton(this, R.drawable.ic_tune, IslandColors.TEXT_SECONDARY, IslandColors.alpha(IslandColors.TEXT, 0.06f), 30, 15, contentDescription = "打开 One Island") {
                openApp()
            },
            LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(4) }
        )
        header.addView(
            Ui.iconButton(this, R.drawable.ic_chevron_up, IslandColors.TEXT_SECONDARY, IslandColors.alpha(IslandColors.TEXT, 0.06f), 30, 15, contentDescription = "收起灵动岛") {
                setExpanded(false, animate = true)
            },
            LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginStart = dp(4) }
        )
        container.addView(header, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val scroll = MaxHeightScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            isVerticalScrollBarEnabled = false
            maxHeightPx = maxListHeightPx()
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(2))
        }
        if (events.isEmpty()) {
            list.addView(buildEmptyState(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        } else {
            events.take(MAX_EXPANDED_EVENTS).forEach { event ->
                list.addView(
                    buildEventCard(event, now),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { bottomMargin = dp(8) }
                )
            }
            if (events.size > MAX_EXPANDED_EVENTS) {
                list.addView(
                    Ui.textView(
                        this,
                        "还有 ${events.size - MAX_EXPANDED_EVENTS} 项活动事件，可在 One Island 中查看",
                        11f,
                        IslandColors.TEXT_TERTIARY,
                        maxLines = 2
                    ),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { setMargins(dp(6), dp(0), dp(6), dp(4)) }
                )
            }
        }
        scroll.addView(list, FrameLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        container.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        container.addView(buildStatusFooter(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        view.addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    private fun buildEmptyState(): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(20), dp(18), dp(20))
        }
        box.addView(Ui.iconView(this, R.drawable.ic_bell, IslandColors.TEXT_TERTIARY, 30))
        box.addView(
            Ui.textView(this, "还没有活动事件", 14f, IslandColors.TEXT, "medium"),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
        box.addView(
            Ui.textView(
                this,
                "收到真实通知后会显示在这里；音乐播放、导航和外卖订单也会自动出现。",
                11.5f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 3
            ).apply {
                gravity = Gravity.CENTER
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(4) }
        )
        return box
    }

    private fun buildStatusFooter(): View {
        val listenerAccess = lastListenerAccess == true
        val text: String
        val color: Int
        when {
            !listenerAccess -> {
                text = "通知访问权限未开启，请在 One Island 中重新授权"
                color = IslandColors.DANGER
            }
            !ListenerRuntime.connected -> {
                text = "通知监听服务等待系统连接"
                color = IslandColors.WARNING
            }
            else -> {
                text = "通知监听已连接 · 内容仅在本机处理"
                color = IslandColors.TEXT_TERTIARY
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(2))
        }
        val dot = View(this).apply {
            background = Ui.rounded(color, dp(4).toFloat())
        }
        row.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)))
        row.addView(
            Ui.textView(this, text, 10.5f, color, maxLines = 2),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(6) }
        )
        return row
    }

    // -- event cards ----------------------------------------------------------

    private fun buildEventCard(event: IslandEvent, now: Long): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(11))
            background = Ui.rounded(
                IslandColors.CARD,
                dp(20).toFloat(),
                IslandColors.alpha(IslandColors.TEXT, 0.07f),
                dp(1).toFloat()
            )
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            AppIcons.avatar(this, event.sourcePackage, event.sourceLabel, 30),
            LinearLayout.LayoutParams(dp(30), dp(30))
        )
        val sourceColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sourceColumn.addView(
            Ui.textView(this, event.sourceLabel.ifBlank { event.sourcePackage }, 11.5f, IslandColors.TEXT_SECONDARY, "medium", maxLines = 1)
        )
        sourceColumn.addView(
            Ui.textView(this, TimeFormat.relative(now, event.updatedAtMillis), 10f, IslandColors.TEXT_TERTIARY, maxLines = 1),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(1) }
        )
        top.addView(
            sourceColumn,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(9) }
        )
        val typeColor = EventUi.typeColor(event.type)
        top.addView(
            Ui.pill(
                this,
                event.type.label,
                typeColor,
                IslandColors.alpha(typeColor, 0.16f),
                sizeSp = 10f,
                paddingH = 8,
                paddingV = 4
            )
        )
        card.addView(top, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        when (event.type) {
            IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
                addOrderBody(card, event)
            IslandEventType.MUSIC -> addMusicBody(card, event)
            IslandEventType.NAVIGATION -> addNavigationBody(card, event)
            IslandEventType.GENERAL -> addGeneralBody(card, event)
        }
        addCardActions(card, event)
        return card
    }

    private fun addOrderBody(card: LinearLayout, event: IslandEvent) {
        val title = Ui.textView(this, event.displayTitle, 15.5f, IslandColors.TEXT, "medium", maxLines = 2)
        card.addView(
            title,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
        val statusColor = EventUi.statusColor(event.progress)
        val code = event.pickupCode
        if (!code.isNullOrBlank()) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = Ui.gradient(
                    intArrayOf(
                        IslandColors.alpha(IslandColors.CYAN, 0.20f),
                        IslandColors.alpha(IslandColors.PRIMARY, 0.10f)
                    ),
                    radiusPx = dp(16).toFloat(),
                    strokeColor = IslandColors.alpha(IslandColors.CYAN, 0.36f),
                    strokeWidthPx = dp(1).toFloat()
                )
            }
            val codeColumn = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            codeColumn.addView(Ui.textView(this, "取餐码", 10f, IslandColors.TEXT_SECONDARY, "medium", maxLines = 1))
            val codeView = Ui.textView(this, code, 25f, IslandColors.TEXT, "mono", maxLines = 1).apply {
                letterSpacing = 0.05f
            }
            codeColumn.addView(
                codeView,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(1) }
            )
            box.addView(
                codeColumn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            box.addView(
                Ui.pill(
                    this,
                    IslandEvent.statusLabel(event.progress),
                    statusColor,
                    IslandColors.alpha(statusColor, 0.18f),
                    sizeSp = 10.5f,
                    paddingH = 8,
                    paddingV = 4
                )
            )
            card.addView(
                box,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(10) }
            )
        } else {
            card.addView(
                Ui.pill(
                    this,
                    IslandEvent.statusLabel(event.progress),
                    statusColor,
                    IslandColors.alpha(statusColor, 0.16f),
                    sizeSp = 10.5f,
                    paddingH = 9,
                    paddingV = 5
                ),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(9) }
            )
        }
        val body = if (!code.isNullOrBlank()) orderExtraText(event) else event.body.trim()
        if (body.isNotEmpty() && body != event.title.trim() && body != event.displayTitle.trim()) {
            card.addView(
                Ui.textView(this, body, 12f, IslandColors.TEXT_SECONDARY, maxLines = 3, lineSpacingMultiplier = 1.12f),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
            )
        }
    }

    /**
     * When a pickup code is already shown in the accent box, drop body fragments
     * that only repeat the code/status. Store names or item details survive.
     */
    private fun orderExtraText(event: IslandEvent): String {
        val code = event.pickupCode
        val noise = listOf(
            "取餐码", "取餐号", "取餐编号", "取货码", "提货码", "已可取餐", "可取餐", "请取餐",
            "已备好", "餐品已备好", "餐已备好", "已配好", "餐已配好", "已出餐", "出餐完成",
            "已准备好", "请到店取餐", "请到吧台取餐", "请前往取餐", "请准备取餐", "制作中",
            "配餐中", "已下单", "已确认", "配送中", "已送达", "已取餐"
        )
        return event.body.split(Regex("[\\n•·|]+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .filter { segment ->
                var probe = segment
                if (code != null) probe = probe.replace(code, "")
                noise.forEach { probe = probe.replace(it, "") }
                probe.replace(Regex("[\\s:：,，。.;；!！?？、]+"), "").isNotEmpty()
            }
            .joinToString(" · ")
    }

    private fun addMusicBody(card: LinearLayout, event: IslandEvent) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        row.addView(musicArtwork(event, 58), LinearLayout.LayoutParams(dp(58), dp(58)))
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            Ui.textView(this, event.trackTitle ?: event.title, 15.5f, IslandColors.TEXT, "medium", maxLines = 2)
        )
        column.addView(
            Ui.textView(
                this,
                event.artist?.takeIf { it.isNotBlank() } ?: "歌手信息未提供",
                12.5f,
                IslandColors.TEXT_SECONDARY,
                maxLines = 1
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(2) }
        )
        event.album?.takeIf { it.isNotBlank() }?.let { album ->
            column.addView(
                Ui.textView(this, album, 10.5f, IslandColors.TEXT_TERTIARY, maxLines = 1),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(2) }
            )
        }
        val statusColor = when (event.playbackStatus) {
            PlaybackStatus.PLAYING -> IslandColors.SUCCESS
            PlaybackStatus.BUFFERING -> IslandColors.CYAN
            PlaybackStatus.PAUSED -> IslandColors.TEXT_SECONDARY
            PlaybackStatus.UNKNOWN -> IslandColors.TEXT_TERTIARY
        }
        column.addView(
            Ui.pill(
                this,
                event.playbackStatus.label,
                statusColor,
                IslandColors.alpha(statusColor, 0.15f),
                sizeSp = 10f,
                paddingH = 8,
                paddingV = 3
            ),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(6) }
        )
        row.addView(
            column,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(11) }
        )
        card.addView(
            row,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
        addMusicControls(card, event)
    }

    private fun addMusicControls(card: LinearLayout, event: IslandEvent) {
        val controls = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (!appSettings.musicControlsEnabled) {
            controls.addView(Ui.textView(this, "音乐控制已在 One Island 设置中关闭", 11.5f, IslandColors.TEXT_TERTIARY, maxLines = 2))
        } else {
            val actions = event.mediaActions
            val playingLike = event.playbackStatus == PlaybackStatus.PLAYING ||
                event.playbackStatus == PlaybackStatus.BUFFERING
            val primaryAction = if (playingLike) {
                MediaAction.PAUSE.takeIf { it in actions }
            } else {
                MediaAction.PLAY.takeIf { it in actions }
            }
            val hasAny = primaryAction != null ||
                MediaAction.NEXT in actions || MediaAction.PREVIOUS in actions
            if (!hasAny) {
                controls.addView(Ui.textView(this, "此应用未提供播放控制", 11.5f, IslandColors.TEXT_TERTIARY, maxLines = 2))
            } else {
                if (MediaAction.PREVIOUS in event.mediaActions) {
                    controls.addView(
                        Ui.iconButton(
                            this,
                            R.drawable.ic_previous,
                            IslandColors.TEXT,
                            IslandColors.alpha(IslandColors.TEXT, 0.07f),
                            36,
                            18,
                            contentDescription = "上一首"
                        ) { sendMediaCommand(event, MediaAction.PREVIOUS) },
                        LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(8) }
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
                            40,
                            20,
                            contentDescription = if (isPause) "暂停" else "播放"
                        ) { sendMediaCommand(event, action) },
                        LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) }
                    )
                }
                if (MediaAction.NEXT in event.mediaActions) {
                    controls.addView(
                        Ui.iconButton(
                            this,
                            R.drawable.ic_next,
                            IslandColors.TEXT,
                            IslandColors.alpha(IslandColors.TEXT, 0.07f),
                            36,
                            18,
                            contentDescription = "下一首"
                        ) { sendMediaCommand(event, MediaAction.NEXT) },
                        LinearLayout.LayoutParams(dp(36), dp(36))
                    )
                }
            }
        }
        if (controls.childCount > 0) {
            card.addView(
                controls,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(10) }
            )
        }
    }

    private fun addNavigationBody(card: LinearLayout, event: IslandEvent) {
        val instruction = event.navigationInstruction?.takeIf { it.isNotBlank() }
        val destination = event.destination?.takeIf { it.isNotBlank() }
        val distance = event.navigationDistance?.takeIf { it.isNotBlank() }
        val eta = event.navigationEta?.takeIf { it.isNotBlank() }
        val title = event.title.takeIf { it.isNotBlank() && !it.equals(event.sourceLabel, ignoreCase = true) }
        val hasParsed = instruction != null || destination != null || distance != null || eta != null
        val body = event.body.trim()

        val primary: String
        var secondary: String? = null
        if (hasParsed) {
            primary = instruction ?: destination?.let { "前往 $it" } ?: title ?: body.lineSequence().firstOrNull { it.isNotBlank() } ?: event.sourceLabel
            val tokens = listOfNotNull(instruction, distance, eta, destination, event.title).filter { it.isNotBlank() }
            // Keep only source fragments not already represented by a parsed field.
            // Splitting on bullets preserves extra route context such as "13 min · 4.6 mi".
            secondary = body.split(Regex("[\\n•·|]+"))
                .map { it.trim().trim(',', '，', ';', '；') }
                .filter { segment -> segment.isNotEmpty() && tokens.none { token -> segment.contains(token) } }
                .distinct()
                .joinToString(" · ")
                .takeIf { it.isNotBlank() }
        } else {
            if (title != null) {
                primary = title
                secondary = body.takeIf { it.isNotBlank() && it != title }
            } else {
                primary = body.lineSequence().firstOrNull { it.isNotBlank() } ?: event.title.ifBlank { event.sourceLabel }
                secondary = body.lines().drop(1).joinToString(" · ").takeIf { it.isNotBlank() }
            }
        }
        card.addView(
            Ui.textView(this, primary, 16.5f, IslandColors.TEXT, "medium", maxLines = 3, lineSpacingMultiplier = 1.1f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
        if (destination != null && !primary.contains(destination)) {
            card.addView(
                Ui.textView(this, "去往 $destination", 12.5f, IslandColors.CYAN, "medium", maxLines = 1),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6) }
            )
        }
        if (distance != null || eta != null) {
            val chips = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            distance?.let {
                chips.addView(
                    Ui.pill(
                        this,
                        "距离 $it",
                        IslandColors.CYAN,
                        IslandColors.alpha(IslandColors.CYAN, 0.14f),
                        sizeSp = 10.5f,
                        paddingH = 9,
                        paddingV = 4
                    )
                )
            }
            eta?.let {
                chips.addView(
                    Ui.pill(
                        this,
                        "预计 $it",
                        IslandColors.PRIMARY,
                        IslandColors.alpha(IslandColors.PRIMARY, 0.16f),
                        sizeSp = 10.5f,
                        paddingH = 9,
                        paddingV = 4
                    ),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { marginStart = dp(6) }
                )
            }
            card.addView(
                chips,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) }
            )
        }
        secondary?.let {
            card.addView(
                Ui.textView(this, it, 11.5f, IslandColors.TEXT_SECONDARY, maxLines = 3, lineSpacingMultiplier = 1.1f),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(7) }
            )
        }
    }

    private fun addGeneralBody(card: LinearLayout, event: IslandEvent) {
        card.addView(
            Ui.textView(this, event.displayTitle, 15.5f, IslandColors.TEXT, "medium", maxLines = 2),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
        val body = event.body.trim()
        if (body.isNotBlank() && body != event.title.trim()) {
            card.addView(
                Ui.textView(this, body, 12.5f, IslandColors.TEXT_SECONDARY, maxLines = 4, lineSpacingMultiplier = 1.12f),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6) }
            )
        }
    }

    private fun addCardActions(card: LinearLayout, event: IslandEvent) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (launchIntentFor(event.sourcePackage) != null) {
            row.addView(
                actionButton("打开", IslandColors.TEXT_SECONDARY, IslandColors.alpha(IslandColors.TEXT, 0.06f)) {
                    openSourceApp(event.sourcePackage)
                }
            )
        }
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (EventPolicy.isOrderType(event.type) || event.type == IslandEventType.NAVIGATION) {
            val completeLabel = if (event.type == IslandEventType.NAVIGATION) "结束" else "完成"
            row.addView(
                actionButton(completeLabel, IslandColors.SUCCESS, IslandColors.alpha(IslandColors.SUCCESS, 0.15f)) {
                    completeEvent(event)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = dp(6) }
            )
        }
        row.addView(
            actionButton("关闭", IslandColors.TEXT_SECONDARY, IslandColors.alpha(IslandColors.TEXT, 0.08f)) {
                dismissEvent(event)
            },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(6) }
        )
        card.addView(
            row,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        )
    }

    private fun actionButton(title: String, textColor: Int, bgColor: Int, onClick: () -> Unit): TextView =
        Ui.textView(this, title, 11.5f, textColor, "medium", maxLines = 1).apply {
            gravity = Gravity.CENTER
            setPadding(dp(11), dp(6), dp(11), dp(6))
            background = Ui.ripple(
                Ui.rounded(bgColor, dp(12).toFloat(), IslandColors.alpha(IslandColors.TEXT, 0.05f), dp(1).toFloat()),
                0x22FFFFFF
            )
            setOnClickListener { onClick() }
        }

    private fun compactAvatar(event: IslandEvent, sizeDp: Int): View {
        if (event.type == IslandEventType.MUSIC) {
            val art = loadArtwork(event.artworkPath)
            if (art != null) {
                return ImageView(this).apply {
                    setImageBitmap(art)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    contentDescription = "专辑封面"
                    Ui.clipToRounded(this, dp(sizeDp * 0.32f).toFloat())
                }
            }
        }
        return AppIcons.avatar(this, event.sourcePackage, event.sourceLabel, sizeDp)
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
        return FrameLayout(this).apply {
            background = Ui.rounded(
                IslandColors.alpha(IslandColors.VIOLET, 0.18f),
                dp(sizeDp * 0.26f).toFloat(),
                IslandColors.alpha(IslandColors.VIOLET, 0.34f),
                dp(1).toFloat()
            )
            val iconSize = dp(sizeDp * 0.42f)
            addView(
                Ui.iconView(this@IslandOverlayService, R.drawable.ic_music, IslandColors.VIOLET, 22),
                FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
            )
        }
    }

    private fun loadArtwork(path: String?): Bitmap? {
        if (path.isNullOrBlank()) return null
        artworkCache.get(path)?.let { return it }
        val bitmap = runCatching { BitmapFactory.decodeFile(path) }.getOrNull() ?: return null
        artworkCache.put(path, bitmap)
        return bitmap
    }

    private fun compactSubtitle(event: IslandEvent): String = when (event.type) {
        IslandEventType.MUSIC -> listOfNotNull(
            event.artist?.takeIf { it.isNotBlank() },
            event.playbackStatus.label.takeIf { event.playbackStatus != PlaybackStatus.PLAYING }
        ).joinToString(" · ").ifBlank { event.sourceLabel }
        IslandEventType.NAVIGATION -> event.displaySubtitle.ifBlank {
            event.destination?.takeIf { it.isNotBlank() }?.let { "前往 $it" }
                ?: event.body.lineSequence().firstOrNull { it.isNotBlank() }
                ?: event.sourceLabel
        }
        IslandEventType.ORDER, IslandEventType.DELIVERY, IslandEventType.PICKUP ->
            event.pickupCode?.takeIf { it.isNotBlank() }?.let { "取餐码 $it" }
                ?: IslandEvent.statusLabel(event.progress)
        IslandEventType.GENERAL -> event.body.lineSequence().firstOrNull { it.isNotBlank() } ?: event.sourceLabel
    }

    // -- interactions ---------------------------------------------------------

    /**
     * Compact-pill gestures ported from Mohnish Island's pill gesture reducer:
     * tap to expand, rubber-banded horizontal drag, release above 22% of the pill width to
     * switch activity, otherwise spring back (and a short pull still counts as a tap).
     */
    private fun installCompactGestures(row: View, eventCount: Int) {
        val gesture = IslandPillGesture(
            pillWidthPx = { (root?.width?.takeIf { it > 0 } ?: dp(220)).toFloat() },
            touchSlopPx = ViewConfiguration.get(this).scaledTouchSlop.toFloat(),
            tapMovePx = dp(10).toFloat(),
            minSwipeThresholdPx = dp(28).toFloat(),
            maxDragPx = dp(18).toFloat()
        )
        row.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    gesture.onDown(event.x, event.y, event.eventTime)
                    row.animate().cancel()
                    row.animate()
                        .scaleX(0.975f).scaleY(0.975f)
                        .setDuration(IslandMotion.PRESS_IN_MS.toLong())
                        .setInterpolator(IslandMotion.fastOutSlowIn())
                        .start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (gesture.onMove(event.x, event.y) == IslandPillGesture.Effect.DRAG) {
                        row.translationX = gesture.dragOffsetPx
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    when (gesture.onUp(event.x, event.y, event.eventTime, eventCount)) {
                        IslandPillGesture.Effect.TAP -> setExpanded(true, animate = true)
                        IslandPillGesture.Effect.SPRING_BACK_TAP -> {
                            springBackRow(row)
                            setExpanded(true, animate = true)
                        }
                        IslandPillGesture.Effect.SPRING_BACK -> springBackRow(row)
                        IslandPillGesture.Effect.SWAP_NEXT -> swipeTo(1)
                        IslandPillGesture.Effect.SWAP_PREVIOUS -> swipeTo(-1)
                        else -> Unit
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    gesture.onCancel()
                    springBackRow(row)
                    true
                }
                else -> false
            }
        }
    }

    private fun springBackRow(row: View) {
        row.animate().cancel()
        row.animate()
            .scaleX(1f).scaleY(1f).translationX(0f)
            .setDuration(360L)
            .setInterpolator(IslandMotion.spring(1.0f, 400f, 360))
            .start()
    }

    /**
     * Swipe-swap sequence adapted from the reference: shrink/fade out, swap the focused
     * activity, then spring-grow with a small opposing shift. The expanded state is not
     * rebuilt here; swiping is a compact-pill gesture.
     */
    private fun swipeTo(direction: Int) {
        val list = orderedEvents
        if (list.size <= 1) return
        val current = list.indexOfFirst { it.id == focusedEventId }.coerceAtLeast(0)
        val next = (current + direction + list.size) % list.size
        focusedEventId = list[next].id
        val view = root ?: return
        root?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        view.animate().cancel()
        view.animate()
            .alpha(0f)
            .scaleX(0.74f).scaleY(0.74f)
            .translationX(direction * dp(18).toFloat())
            .setDuration(IslandMotion.SWAP_SHRINK_MS.toLong())
            .setInterpolator(IslandMotion.fastOutSlowIn())
            .withEndAction {
                if (!running) return@withEndAction
                refresh()
                val fresh = root ?: return@withEndAction
                fresh.alpha = 0f
                fresh.scaleX = 0.74f
                fresh.scaleY = 0.74f
                fresh.translationX = -direction * dp(12).toFloat()
                fresh.animate()
                    .alpha(1f)
                    .scaleX(1f).scaleY(1f)
                    .translationX(0f)
                    .setDuration(IslandMotion.SWAP_GROW_MS.toLong())
                    .setInterpolator(IslandMotion.spring(0.90f, 320f, IslandMotion.SWAP_GROW_MS))
                    .start()
            }
            .start()
    }

    private fun setExpanded(value: Boolean, animate: Boolean) {
        if (expanded == value) return
        val view = root
        if (!animate || view == null) {
            expanded = value
            refresh()
            return
        }
        if (value) {
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            expanded = true
            refresh()
            view.alpha = 0f
            view.scaleX = 0.72f
            view.scaleY = 0.72f
            view.translationX = 0f
            view.animate().cancel()
            view.animate()
                .alpha(1f)
                .scaleX(1f).scaleY(1f)
                .setDuration(IslandMotion.EXPAND_MS.toLong())
                .setInterpolator(IslandMotion.spring(0.88f, 300f, IslandMotion.EXPAND_MS))
                .start()
        } else {
            view.animate().cancel()
            view.animate()
                .alpha(0f)
                .scaleX(0.84f).scaleY(0.84f)
                .setDuration(IslandMotion.COLLAPSE_MS.toLong())
                .setInterpolator(IslandMotion.fastOutSlowIn())
                .withEndAction {
                    if (!running) return@withEndAction
                    expanded = false
                    refresh()
                    val fresh = root ?: return@withEndAction
                    fresh.alpha = 0f
                    fresh.scaleX = 0.86f
                    fresh.scaleY = 0.86f
                    fresh.animate()
                        .alpha(1f)
                        .scaleX(1f).scaleY(1f)
                        .setDuration(240L)
                        .setInterpolator(IslandMotion.spring(0.92f, 420f, 240))
                        .start()
                }
                .start()
        }
    }

    private fun completeEvent(event: IslandEvent) {
        val changed = runCatching {
            repository.updateLifecycle(event.id, UserLifecycle.COMPLETED, System.currentTimeMillis())
        }.getOrElse {
            diagnostics.recordError("完成任务失败：${it.javaClass.simpleName}")
            false
        }
        if (changed) {
            diagnostics.log("用户已完成事件：${event.sourcePackage}")
            haptic()
            notifyEventsChanged()
        } else {
            Toast.makeText(this, "无法完成任务，事件可能已过期", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dismissEvent(event: IslandEvent) {
        val changed = runCatching {
            repository.updateLifecycle(event.id, UserLifecycle.DISMISSED, System.currentTimeMillis())
        }.getOrElse {
            diagnostics.recordError("关闭事件失败：${it.javaClass.simpleName}")
            false
        }
        if (changed) {
            diagnostics.log("用户已关闭事件：${event.sourcePackage}")
            haptic()
            notifyEventsChanged()
        } else {
            Toast.makeText(this, "无法关闭事件，事件可能已过期", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendMediaCommand(event: IslandEvent, action: MediaAction) {
        if (!appSettings.musicControlsEnabled) return
        val ok = MediaSessionRegistry.dispatch(event.id, action)
        if (ok) {
            diagnostics.log("媒体控制：${action.name}（${event.sourcePackage}）")
            haptic()
            handler.postDelayed({ if (running) refresh() }, 350L)
        } else {
            diagnostics.recordError("媒体控制失败：${event.sourcePackage} 未响应 ${action.name}")
            Toast.makeText(this, "播放器未响应，请确认应用仍在播放", Toast.LENGTH_SHORT).show()
        }
    }

    private fun haptic() {
        root?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun openApp() {
        if (expanded) setExpanded(false, animate = false)
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                )
            )
        }.onFailure { diagnostics.recordError("打开 One Island 失败：${it.javaClass.simpleName}") }
    }

    private fun openSourceApp(packageName: String) {
        val intent = launchIntentFor(packageName)
        if (intent == null) {
            diagnostics.log("应用没有可启动入口：$packageName", "W")
            return
        }
        runCatching {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            diagnostics.recordError("打开来源应用失败：$packageName")
            Toast.makeText(this, "无法打开来源应用", Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchIntentFor(packageName: String): Intent? =
        runCatching { packageManager.getLaunchIntentForPackage(packageName) }.getOrNull()

    // -- scheduling and measurement -------------------------------------------

    private fun scheduleExpiry(events: List<IslandEvent>, now: Long) {
        handler.removeCallbacks(expiryRunnable)
        val nearest = events.mapNotNull { it.expiresAtMillis }.minOrNull() ?: return
        val delay = (nearest - now + 60L).coerceAtLeast(500L)
        handler.postDelayed(expiryRunnable, delay)
    }

    private fun scheduleAutoCollapse() {
        handler.removeCallbacks(autoCollapseRunnable)
        if (!expanded) return
        handler.postDelayed(autoCollapseRunnable, IslandMotion.AUTO_COLLAPSE_MS)
    }

    private fun animateReveal(view: View) {
        view.animate().cancel()
        view.alpha = 0f
        view.scaleX = 0.28f
        view.scaleY = 0.28f
        view.translationX = 0f
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(IslandMotion.REVEAL_MS.toLong())
            .setInterpolator(IslandMotion.spring(0.88f, 300f, IslandMotion.REVEAL_MS))
            .start()
    }

    private fun pulse(view: View) {
        view.animate().cancel()
        // A second activity can arrive while the reveal is still running; cancelling the
        // reveal would otherwise freeze a semi-transparent pill. Snap to fully visible,
        // then run the small arrival pulse.
        view.alpha = 1f
        view.animate()
            .scaleX(1.035f)
            .scaleY(1.035f)
            .setDuration(130L)
            .setInterpolator(IslandMotion.spring(0.8f, 400f, 130))
            .withEndAction {
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(180L)
                    .setInterpolator(IslandMotion.spring(0.92f, 420f, 180))
                    .start()
            }
            .start()
    }

    private fun topInsetPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val insets = windowManager?.currentWindowMetrics?.windowInsets
                ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
            if (insets != null) return insets.top
        }
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28)
    }

    private fun screenWidthPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager?.currentWindowMetrics?.bounds?.width()?.let { if (it > 0) return it }
        }
        return resources.displayMetrics.widthPixels
    }

    private fun screenHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager?.currentWindowMetrics?.bounds?.height()?.let { if (it > 0) return it }
        }
        return resources.displayMetrics.heightPixels
    }

    private fun expandedWidthPx(): Int =
        minOf(dp(376), screenWidthPx() - dp(24)).coerceAtLeast(dp(260))

    private fun maxListHeightPx(): Int =
        (screenHeightPx() - topInsetPx() - dp(175)).coerceIn(dp(220), dp(520))

    private fun dp(value: Int): Int = Ui.dp(this, value)

    private fun dp(value: Float): Int = Ui.dp(this, value)

    private fun notifyEventsChanged() {
        refresh()
        sendBroadcast(Intent(AppActions.EVENTS_CHANGED).setPackage(packageName))
    }

    private fun notifyStateChanged() {
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
    }

    companion object {
        const val ACTION_TASKS_CHANGED = "com.oneisland.action.TASKS_CHANGED"
        const val ACTION_STATE_CHANGED = "com.oneisland.action.OVERLAY_STATE_CHANGED"
        const val ACTION_STOP = "com.oneisland.action.STOP_OVERLAY"
        const val ACTION_COLLAPSE_OVERLAY = "com.oneisland.action.COLLAPSE_OVERLAY"

        private const val CHANNEL_ID = "one_island_overlay_runtime"
        private const val NOTIFICATION_ID = 9501
        private const val MAX_EXPANDED_EVENTS = 6
        private const val PERMISSION_CHECK_INTERVAL_MS = 5_000L
    }
}
