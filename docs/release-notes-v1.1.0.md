# One Island 9.5 v1.1.0

**通知优先（notification-first）版本**：按用户要求，参考 One UI 9.5 的“通知驱动灵动岛”思路，移除常驻悬浮窗，改用 Android 系统通知与公开的 Live Updates API。

## 主要变化
- **彻底移除悬浮窗**：删除 overlay 服务/运行状态、`SYSTEM_ALERT_WINDOW`、前台服务权限、悬浮窗启动/关闭 UI、自动收起设置与相关截图。应用不再绘制在其他应用上方，也不再在其他应用上方常驻运行。
- **系统实时活动通知**：将进行中的订单、外卖（含“骑手已取餐，正在配送中”）、取餐与导航汇总为一条持续系统通知；顶部事件优先导航/取餐，状态栏短文本显示取餐码/ETA/状态。
- **Android Live Updates**：在 Android 16 QPR2（API 36.1）+ / Android 17 上检查 `POST_PROMOTED_NOTIFICATIONS` 与用户允许状态，使用 `setRequestPromotedOngoing(true)`、`setShortCriticalText(...)`、`setOngoing(true)`、`BigTextStyle` 请求系统提升；系统允许时可由 One UI 9.5 的灵动岛/Now Bar 展示。
- **通知动作**：完成/结束、关闭；来源 App 有启动入口时提供打开。动作直接完成/关闭对应活动并更新通知，无需打开应用。
- **收起与恢复**：从通知栏收起实时活动后不会自动重发相同活动；出现新活动或点击应用内“重新显示通知”后恢复。应用内可见“已从通知栏收起”状态。
- **普通通知与音乐不重复**：普通聊天/提醒保留系统原生通知并在应用内汇总；音乐保留播放器自己的媒体通知/Now Bar，One Island 在应用内新增“正在播放”卡片（真实封面、元数据、播放器声明的控制）。
- **权限模型精简**：仅 `POST_NOTIFICATIONS` + `POST_PROMOTED_NOTIFICATIONS`；无网络权限、无前台服务、无悬浮窗。首次配置改为通知访问 + 系统通知 + 实时更新 + 电池。
- **诊断与排查**：显示系统通知、实时更新、实时活动通知状态与 Live Update 提升结果；提供 One UI 9.5 排查清单与设置直达入口。
- **工程升级**：Gradle 8.14.3、AGP 8.13.2、Kotlin 2.2.21、compileSdk 36.1、targetSdk 36、build-tools 36.0.0；CI 安装 `platforms;android-36.1`。
- **测试**：162 个纯 JVM 单元测试（新增实时活动通知模型/抑制规则与外卖配送中策略测试）；Android Lint 0 errors / 26 warnings。

## 验证
- 本地测试/构建/Lint 通过；APK 已构建并实际安装。
- Android 15 (API 35) 模拟器：标准系统通知、真实通知动作点击、滑动收起/重新显示、来源/历史/诊断、真实 MediaSession 控制验证。
- Android 17 (API 37.2) AOSP ATD：系统 `dumpsys notification` 确认 `PROMOTED_ONGOING`（Live Update 已提升），完成动作会更新通知；该 ATD 无 SystemUI，无法目视灵动岛/状态栏胶囊。
- **未在 Samsung SM-S9480 / One UI 9.5 真机验证；未使用真实 KFC/麦当劳/美团/Spotify 等 App 的线上数据。**
- 详见 [v1.1.0 验证报告](v1.1.0-verification.md) 与 [README](../README.md)。

## 说明
- 这是 debug 签名构建（非商店发布包）。
- One UI 9.5 的灵动岛是系统层行为；本应用使用 Android 公开 Live Updates API，不调用 Samsung 私有接口，也不保证所有设备/设置下都会被提升。
- 来源应用的原通知不会被 One Island 取消；用户可能在通知栏同时看到来源通知与 One Island 的汇总实时活动通知。
- 旧版 v1.0 的悬浮窗功能已按用户要求移除；v1.0.0 历史验证记录仍保留在仓库中。
