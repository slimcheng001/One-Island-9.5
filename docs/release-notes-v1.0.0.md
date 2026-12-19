# One Island 9.5 v1.0.0

首个完整开发版本：从 v0.3.x 的订单预览升级为统一的灵动岛通知助手。

## Highlights
- 真实通知监听（`NotificationListenerService`）+ 来源白名单 / 允许所有应用。
- 统一事件模型：订单、外卖、取餐、音乐、导航、普通通知；优先级、去重、过期、历史、恢复。
- 外卖/取餐码：KFC、麦当劳、美团/饿了么、瑞幸等来源识别；取餐码仅从明确标签提取，不猜测。
- 真实媒体：`MediaSessionManager` 曲目/歌手/专辑/封面/播放状态，播放器声明的播放/暂停/上一首/下一首控制。
- 导航：展示来源实际可见的指令、距离、ETA、目的地；支持 Google Maps extras 结构，RemoteViews 内容不编造。
- 完整权限引导：通知访问、悬浮窗、Android 13+ 通知权限、电池优化；权限撤销/启动失败有诊断和可见状态。
- 现代深色 UI、四标签控制中心、自定义自适应/单色图标、可交互灵动岛、来源搜索、历史详情、诊断日志与复制。
- 隐私：无 INTERNET 权限、无统计 SDK、日志不记录通知正文或取餐码。

## 验证
- 147 个 JVM 单元测试全部通过。
- Android Lint 通过（0 errors）。
- 本地 debug APK 构建成功；Android 15 (API 35) 模拟器完成权限、通知、多事件、媒体、历史、诊断与权限撤销验证。
- **未在 Samsung SM-S9480 / Android 17 / One UI 9 真机上验证；未使用真实 KFC/麦当劳/美团/Spotify 等 App 的线上数据验证。**
- 详细记录：[docs/v1.0.0-verification.md](v1.0.0-verification.md)

## APK
- 本 Release 资产：`One-Island-9.5-v1.0.0-debug.apk`（debug 签名，可直接侧载）。
- 安装：`adb install -r One-Island-9.5-v1.0.0-debug.apk`，或传输到手机点击安装。
- 首次配置请遵循 [README](../README.md) 的“安装与权限配置”。

## Notes
- 当前 `targetSdk 35`；可侧载运行于 Android 17，但 Google Play 新提交需 targetSdk 36+。
- 正式发布前需要 release keystore；本 APK 不是发布签名版本。
- One UI 9 的 Now Bar/省电/休眠策略可能与悬浮岛重叠或停止服务，请按 README 的 One UI 建议设置，并在真机上复核。
