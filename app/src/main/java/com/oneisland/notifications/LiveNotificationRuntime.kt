package com.oneisland.notifications

/** In-process status of the system notification presenter; contains no notification text. */
enum class LiveNotificationState(val label: String) {
    IDLE("尚未同步"),
    DISABLED("已暂停"),
    NO_NOTIFICATION_PERMISSION("通知权限未开启"),
    SYSTEM_NOTIFICATIONS_OFF("系统通知已关闭"),
    CHANNEL_BLOCKED("实时活动渠道已关闭"),
    SUPPRESSED("已从通知栏收起"),
    EMPTY("等待实时活动"),
    POSTED("已发布"),
    ERROR("发布失败")
}

object LiveNotificationRuntime {
    @Volatile var state: LiveNotificationState = LiveNotificationState.IDLE

    @Volatile var lastSyncedAtMillis: Long = 0L
    @Volatile var eligibleCount: Int = 0
    @Volatile var promotionRequested: Boolean = false
    @Volatile var promoted: Boolean = false
    @Volatile var lastError: String? = null

    fun update(
        newState: LiveNotificationState,
        syncedAtMillis: Long = System.currentTimeMillis(),
        eligible: Int = 0,
        requestedPromotion: Boolean = false,
        observedPromotion: Boolean = false,
        error: String? = null
    ) {
        state = newState
        lastSyncedAtMillis = syncedAtMillis
        eligibleCount = eligible
        promotionRequested = requestedPromotion
        promoted = observedPromotion
        lastError = error
    }

    fun reset() {
        state = LiveNotificationState.IDLE
        lastSyncedAtMillis = 0L
        eligibleCount = 0
        promotionRequested = false
        promoted = false
        lastError = null
    }
}
