package com.oneisland.notifications

import android.app.Notification
import android.service.notification.StatusBarNotification

/** Extracts the visible text fields from a StatusBarNotification for parsing. */
object NotificationSnapshotFactory {
    fun from(sbn: StatusBarNotification, sourceLabel: String = ""): NotificationSnapshot {
        val notification = sbn.notification
        val extras = notification.extras
        fun clean(value: String): String =
            value.replace('\u00A0', ' ').replace('\u202F', ' ').trim()
        fun text(key: String): String =
            clean(extras.getCharSequence(key)?.toString().orEmpty())

        val title = text(Notification.EXTRA_TITLE_BIG).ifBlank { text(Notification.EXTRA_TITLE) }
        val key = sbn.key.takeIf { it.isNotBlank() }
            ?: "${sbn.packageName}|${sbn.id}|${sbn.tag.orEmpty()}|${sbn.userId}"
        return NotificationSnapshot(
            packageName = sbn.packageName,
            key = key,
            postTimeMillis = sbn.postTime,
            title = title,
            text = text(Notification.EXTRA_TEXT),
            bigText = text(Notification.EXTRA_BIG_TEXT),
            subText = text(Notification.EXTRA_SUB_TEXT),
            summaryText = text(Notification.EXTRA_SUMMARY_TEXT),
            infoText = text(Notification.EXTRA_INFO_TEXT),
            tickerText = clean(notification.tickerText?.toString().orEmpty()),
            textLines = extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.mapNotNull { line -> line?.toString()?.let(::clean)?.takeIf { it.isNotEmpty() } }
                .orEmpty(),
            isGroupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isOngoing = sbn.isOngoing,
            category = notification.category,
            hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                notification.category == Notification.CATEGORY_TRANSPORT,
            sourceLabel = sourceLabel
        )
    }
}
