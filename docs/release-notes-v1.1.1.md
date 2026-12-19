# One Island 9.5 v1.1.1

> **历史文档：** v1.2.0 已按用户选择 C 改为自绘临时灵动岛；系统通知镜像/Live Updates 路线已移除。请以 [v1.2.0 验证报告](v1.2.0-verification.md) 为准。

## 修复：v1.1.0 用户反馈“权限已开，但通知栏没有 One Island 通知”

v1.1.0 采用通知优先后，只对进行中的订单/外卖/取餐/导航发布一条实时活动通知，并且默认不读取任何来源。实际使用中最容易出现的两个问题是：**没有选择通知来源**（所以 One Island 收不到任何通知），以及**只收到普通聊天/提醒通知**（这类通知被有意排除在实时活动通知之外）。v1.1.1 直接修复了这两个问题，并补齐 OEM 兼容回退。

### 主要变化
- **通知来源变成必选第 3 步**：必选计数 `x / 3`（通知访问、系统通知、通知来源）；来源卡片与通知卡片明确显示“未选择 / 尚未选择来源”；提供“去选择”按钮直接进入来源页。没选来源时首页显示“待配置”，不再显示“一切就绪”。
- **普通通知镜像**：普通聊天/提醒/短信等 `GENERAL` 事件默认发布为 **One Island 普通系统通知**（单独“普通通知”渠道、逐条通知、可滑动关闭、可“打开”来源；“关闭”会结束对应 One Island 事件）。它们**不会**成为 Live Update；可在“显示偏好 → 普通通知系统镜像”关闭。来源 App 原通知不会被取消，所以同一条消息会看到来源原通知 + One Island 镜像两条。
- 支持所有活动普通通知一起镜像到通知栏，自动归入 “One Island 9.5” 通知组；通知动作在应用内做生命周期更新和清理。
- **Live Update 构建/发布失败回退**：如果 OEM 系统广告支持提升 API 却在实际构建或 notify 时抛异常/拒绝，会记录诊断、重试为标准常驻通知并继续显示；不再只显示“发布失败”而没有通知。
- **更清楚的空状态**：实时活动通知状态“等待实时活动”，并解释只有进行中的订单/外卖/取餐/导航进入实时活动通知；普通聊天走普通通知镜像；音乐交由播放器的媒体通知/Now Bar。
- **诊断增强**：显示“普通通知系统镜像 开启/关闭”；复制诊断增加该状态。
- **仍然没有悬浮窗**：没有 `SYSTEM_ALERT_WINDOW`、没有前台悬浮服务；权限仍只有 `POST_NOTIFICATIONS`、`POST_PROMOTED_NOTIFICATIONS`。
- 版本：versionCode 111 / versionName 1.1.1。

### 验证
- 本地 JVM 测试：162 / 162 通过；Android Lint 0 errors（26 warnings）；assembleDebug 成功。
- 本地 APK：1,124,227 字节；SHA-256 `1B6EC76FD907D7BB8578E4AC381399F762EEC24F0BAF795EDD4843BF50E804F3`。
- Android 15 (API 35) 模拟器：
  - 全新安装显示“必选 2 / 3”“通知来源 未选择”“尚未选择通知来源”；点击“去选择”到来源页打开允许所有应用后，adb 注入普通通知 `Bob / Hello from One Island v1.1.1` 在通知栏出现 One Island 9.5 分组通知（`id=4102`、`tag=one_island_general:…`、`channel=one_island_general_notifications`、title=Bob、subText=Shell、text=Hello from One Island v1.1.1）。
  - 实时活动通知 + 普通通知镜像可同时存在：One Island 9.5 分组中显示 “Alice See you at 8” 与 “Shell · 可取餐 取餐码 F901 · 另有 1 项”。
- Android 17 (API 37.2) AOSP ATD：v1.1.1 安装并注入 KFC 取餐 + Bob 普通通知；实时活动通知仍为 `flags=ONGOING_EVENT|ONLY_ALERT_ONCE|PROMOTED_ONGOING`、`shortCriticalText=V111`，普通通知镜像同时出现（`only_alert_once`、channel general、title Bob）。
- **仍未在 Samsung SM-S9480 / One UI 9.5 真机上验证**；本次整轮（v1.1.0 与 v1.1.1）均未能在用户手机上建立 ADB 接口读取真机日志/复现。Android 17 Google APIs 模拟器的 SurfaceFlinger DMA 崩溃限制仍在；Live Update 视觉层仍用无 SystemUI 的 ATD 验证标志。
- 详见 [v1.1.1 验证报告](v1.1.1-verification.md)。

## 升级提示
- 安装 v1.1.1 后，在概览确认“通知来源”已选择（或允许所有应用）；这是 One Island 能收到任何通知的前提。
- 如果只想看外卖/取餐/导航的实时活动通知，可关闭“显示偏好 → 普通通知系统镜像”和“常规通知”。
- 若仍没有 One Island 通知：在应用“诊断”页查看/复制诊断；普通通知镜像默认开启，必须能看到来源原通知才会得到镜像。
