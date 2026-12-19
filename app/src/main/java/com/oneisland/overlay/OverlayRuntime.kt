package com.oneisland.overlay

enum class OverlayState(val label: String) {
    STOPPED("已停止"),
    STARTING("正在启动"),
    RUNNING("运行中"),
    ERROR("启动失败")
}

/** In-process overlay status surfaced in Home/Diagnostics and updated by the service. */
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
