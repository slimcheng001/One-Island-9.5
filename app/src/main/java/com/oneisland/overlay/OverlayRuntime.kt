package com.oneisland.overlay

enum class OverlayState(val label: String) {
    STOPPED("自动待命"),
    STARTING("正在显示"),
    RUNNING("灵动岛显示中"),
    ERROR("显示失败")
}

/**
 * In-process overlay status surfaced in Home/Diagnostics and updated by the transient
 * island service. STOPPED is the normal idle state: there is no pill on screen when no
 * island-worthy activity exists.
 */
object OverlayRuntime {
    @Volatile
    var state: OverlayState = OverlayState.STOPPED
        private set

    @Volatile
    var detail: String? = null
        private set

    @Synchronized
    fun set(newState: OverlayState, newDetail: String? = null) {
        state = newState
        detail = newDetail
    }
}
