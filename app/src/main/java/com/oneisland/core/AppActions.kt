package com.oneisland.core

/** In-process broadcast actions and notification-action extras shared across app components. */
object AppActions {
    const val SETTINGS_CHANGED = "com.oneisland.action.SETTINGS_CHANGED"
    const val EVENTS_CHANGED = "com.oneisland.action.EVENTS_CHANGED"
    const val LISTENER_STATE_CHANGED = "com.oneisland.action.LISTENER_STATE_CHANGED"
    const val ISLAND_SYNC = "com.oneisland.action.ISLAND_SYNC"

    const val ACTION_EVENT_COMPLETE = "com.oneisland.action.EVENT_COMPLETE"
    const val ACTION_EVENT_DISMISS = "com.oneisland.action.EVENT_DISMISS"
    const val ACTION_LIVE_NOTIFICATION_DISMISSED = "com.oneisland.action.LIVE_NOTIFICATION_DISMISSED"
    const val EXTRA_EVENT_ID = "com.oneisland.extra.EVENT_ID"
}
