# One Island 9.5

[![Android Build & Tests](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml/badge.svg?branch=main)](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml)
[![Release](https://img.shields.io/github/v/release/slimcheng001/One-Island-9.5?include_prereleases&label=release)](https://github.com/slimcheng001/One-Island-9.5/releases)

面向 **Samsung SM-S9480 / Android 17 / One UI 9.5** 的**临时自绘灵动岛**：读取真实第三方通知与 MediaSession，只在出现进行中的活动时，在屏幕顶部显示一个黑色胶囊；点按展开，左右滑动切换活动，活动结束/取消/过期后**自动缩小消失**。没有活动时，屏幕上不会残留胶囊或窗口。

> 当前版本 **v1.2.0**（versionCode 120，debug 签名开发构建）。已在 **Android 15 (API 35) 模拟器**验证显示、展开、滑动切换、自动收起、完成、媒体控制、后台启动与无活动自动隐藏；**尚未在 Samsung SM-S9480 / One UI 9.5 真机上验证**。详见 [v1.2.0 验证报告](docs/v1.2.0-verification.md)。

## 它是“自绘灵动岛”，不是三星系统原生岛

One UI 9.5 的灵动岛是系统 UI，基于 Android 系统通知/Live Updates，第三方 App 不能直接把自己的视图画进系统灵动岛。用户在 v1.1.1 反馈后明确选择 **C：只做自绘临时岛**。本版因此：

- 不再发布 One Island 实时活动通知、Live Updates 或普通通知镜像——**普通聊天/提醒只保留来源 App 的原生通知**，不进入岛、不复制；
- 用 `SYSTEM_ALERT_WINDOW` 悬浮窗在**其他应用上方**自绘一个 One UI 9.5 风格的临时岛；
- 只在存在“实时活动”时出现，最后一项活动结束/取消/过期后整个窗口消失（前台服务及运行通知也一起停止）；
- 逻辑与动画参考开源项目 **[Mohnish Island](https://github.com/mohnish-ydv/mohnish-island)**（MIT，详见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)）：28dp 小点弹入、弹簧展开/收起、横向拖拽回弹、22% 阈值滑动切换。
- 由于 Android 限制，第三方悬浮窗位于状态栏下方，**无法覆盖状态栏/摄像头挖孔，也不是 One UI 9.5 的系统岛本身**。它是外观与交互的近似实现。

## v1.2.0 相比 v1.1.1 的变化

- **恢复并重做悬浮岛**：新增/恢复 `overlay/IslandOverlayService`、`OverlayRuntime`、`IslandPresentation`、`IslandMotion`、`IslandPillGesture`、`IslandEligibility`。
- **临时显示**：仅当存在可显示实时活动时启动服务并加悬浮窗；无活动时完全隐藏。启动前会检查岛开关、悬浮窗权限、通知访问权限与来源是否就绪。
- **只进岛真正的实时活动**：`ORDER / DELIVERY / PICKUP / NAVIGATION / MUSIC`；`GENERAL` 普通聊天永远不进岛；送达/取餐完成/取消的订单不进岛，外卖骑手已取餐仍保留。
- **去掉 v1.1.1 的系统通知路径**：删除 EventNotificationPublisher、Live Updates 支持、普通通知镜像、通知动作接收器及相应测试；`POST_PROMOTED_NOTIFICATIONS` 权限也已移除。升级时会清理旧的 one_island_live_activity / one_island_general_* 通知与旧渠道。
- **音乐进岛**：真实 MediaSession 的封面/曲名/歌手/播放状态与可用控制，在展开卡片中操作（已验证暂停会传到播放器）。
- **交互**：点按展开/收起；横向滑动切换活动（通过阈值后有收缩→切换→弹簧放大）；短拖回弹；点外部或约 6 秒自动收起；有多个活动时显示数量。
- **必选 3/3**：通知访问 + 悬浮窗权限 + 通知来源；系统通知是可选（只用于 Android 要求的前台服务运行通知）。
- 启动方式：通知监听/媒体/设置变化时 `IslandPresentation.sync()` 自动启动前台服务；无活动时通知服务自行停止。**不需要用户去“启动灵动岛”**。

## 截图（API 35 模拟器，v1.2.0）

| 自绘临时岛 · 肯德基取餐码（桌面顶部） | 点按展开 · 取餐码与完成/关闭 | 多活动 · 导航 + 取餐 + 音乐计数 |
| --- | --- | --- |
| ![compact](docs/screenshots/island-compact-kfc.png) | ![expanded](docs/screenshots/island-expanded-kfc.png) | ![stack](docs/screenshots/island-compact-nav-stack.png) |

| 左右滑动 · 下一个活动为导航 | 音乐胶囊（真实封面） | 展开 · 音乐卡片 + 导航/取餐卡 |
| --- | --- | --- |
| ![swiped](docs/screenshots/island-swiped-nav.png) | ![music compact](docs/screenshots/island-compact-music.png) | ![music expanded](docs/screenshots/island-expanded-music.png) |

| 控制中心首屏 · 必选 3/3 · 自动待命 |
| --- |
| ![home](docs/screenshots/island-home.png) |

以上测试通知由 adb 注入（Shell），音乐来自测试用 MediaSession fixture；不是 KFC/美团/Spotify 的真实线上数据。截图首次展示时岛在状态栏下方；这是 Android 对应用悬浮窗的限制。

## 功能

### 灵动岛呈现
- 黑色胶囊，位于屏幕顶部居中；显示 App 图标、主活动标题/副标题、多活动数量、展开箭头。
- 展开展示活动卡片：来源、时间、类型、实时内容（取餐码/导航指令距离 ETA/歌曲歌手专辑/媒体控制）以及“完成/结束”“关闭”“打开”等操作（根据来源与事件类型显示）。
- 左右滑动紧凑胶囊可切换活动；当前活动随新通知或用户滑动更新。
- 媒体：仅在真实 MediaSession 存在且“音乐媒体会话”开启时显示；播放/暂停/上一首/下一首按播放器声明的 actions 显示；验证了暂停回调。
- 自动收起：无操作约 6 秒；点岛外或右上角收起；活动结束/删除/过期则岛缩小消失。
- 无活动时服务、窗口、运行通知全部停止；不会显示空的“等待通知”胶囊。
- **普通聊天/提醒不会进入岛**（仅保留来源 App 原生通知与应用内列表/历史）；不会复制通知。

### 通知来源与权限
- 必选：
  1. **通知访问**（NotificationListenerService）；
  2. **悬浮窗权限**（`SYSTEM_ALERT_WINDOW`；“显示在其他应用上层”）；
  3. **通知来源**（逐个开启 App 或“允许所有应用”）。默认不读取任何应用。
- 可选：**系统通知权限**（`POST_NOTIFICATIONS`）用于显示 Android 要求的前台服务运行通知；拒绝后岛仍可显示，但通知栏不显示运行通知。
- 其他声明权限：`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`。
- 不申请 `INTERNET`、不使用账号/统计/云端；`allowBackup=false`；通知内容仅在本机处理。

### 适用范围
- 外卖/订单/取餐：`ORDER / DELIVERY / PICKUP`，未到终态；外卖配送中（已取餐）继续显示，送达/取消后移除。
- 导航：`NAVIGATION`，读取通知中真实可见的指令/距离/ETA；不伪造字段。
- 音乐：`MUSIC`，来自真实 MediaSession；关闭“音乐媒体会话”后不再出现。
- 其他聊天、提醒、普通通知：不进岛；在应用内“实时事件/历史/诊断”中仍可查看。

## 首次使用步骤
1. 安装 APK，打开 One Island → 概览 → “开始使用”确认必选 3/3：
   - **通知访问**：开启 One Island 通知访问（Android 13+ 若开关灰色，应用信息 → 右上角 ⋮ → 允许受限设置）；
   - **悬浮窗权限**：去开启“显示在其他应用上层”；
   - **通知来源**：点“去选择” → 打开“允许所有应用”或逐个选 KFC/美团/高德/音乐 App 等。
2. 保持“显示偏好 → 自动显示灵动岛”开启。
3. 返回桌面；当符合条件的来源通知到达时，顶部自动出现胶囊。点按可展开。
4. 若岛不出现：先看诊断页的“悬浮窗权限 / 灵动岛 / 通知访问 / 监听服务 / 通知来源”，再检查 One UI 电池设置（应用 → One Island → 电池 → 不受限制、最近任务锁定）。
5. 普通聊天不会进岛——这是设计，不是失败；应看到来源 App 的原生通知。

## 构建与测试

环境：JDK 17、Gradle 8.14.3（Wrapper）、AGP 8.13.2、Kotlin 2.2.21、compileSdk 36.1、targetSdk 36、minSdk 26、build-tools 36.0.0。

```bash
./gradlew --no-daemon clean testDebugUnitTest lintDebug assembleDebug
# app/build/outputs/apk/debug/app-debug.apk
```

2026-12-19 v1.2.0 本地结果：
- **单元测试：165 / 165 通过**
  - 新增 `IslandEligibilityTest`（6）与 `IslandPillGestureTest`（7）；
  - 删除已退休的通知路径的 `LiveActivityNotificationComposerTest`（10）；原 162 + 13 − 10 = 165。
- **Android Lint：0 errors，29 warnings**
- **assembleDebug 成功**；本地 APK `One-Island-9.5-v1.2.0-debug.apk`
  - 大小 **1,146,516 字节**
  - SHA-256 `9B85E3D68C4FBAEE8B5B64F20113E49B0D484FC1B076590A824CAF08947CAFE2`
  - `apksigner verify`：APK Signature Scheme v2 / Android Debug 证书；
  - `aapt2 dump badging`：versionCode 120 / versionName 1.2.0；权限仅 `POST_NOTIFICATIONS`、`SYSTEM_ALERT_WINDOW`、`FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_SPECIAL_USE`。

CI/发布：[Android Build & Tests](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml)。
- **v1.2.0 main CI**：[run #62](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50499820566)（`9cf8968`）成功；tests/lint/assemble/artifacts 均通过。
- **v1.2.0 Release**：tag [run #63](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50500065953) 成功；[Release v1.2.0](https://github.com/slimcheng001/One-Island-9.5/releases/tag/v1.2.0)（pre-release）资产 `One-Island-9.5-v1.2.0-debug.apk` 1,146,516 字节，状态 uploaded；[下载直链](https://github.com/slimcheng001/One-Island-9.5/releases/download/v1.2.0/One-Island-9.5-v1.2.0-debug.apk)。

## 项目结构

```
app/src/main/java/com/oneisland/
  MainActivity.kt                 控制中心 UI（权限/来源/历史/诊断/媒体）
  core/AppActions.kt              进程内广播 Action
  core/events/                    统一事件模型、合并/策略/仓库、IslandEligibility
  core/settings/AppSettings.kt    显示、音乐、导航、灵动岛偏好
  notifications/                  监听服务、快照/解析器
  overlay/
    IslandOverlayService.kt       临时自绘岛 + 前台服务生命周期
    IslandPresentation.kt         有无实时活动 → 启动/隐藏的协调器
    IslandMotion.kt               弹簧/时长/手势（Mohnish Island MIT 适配）
    OverlayRuntime.kt             岛状态（待命/显示中/失败）
  ui/                             组件、颜色、权限入口
app/src/test/java/com/oneisland/  165 个纯 JVM 单元测试
docs/                             验证报告/发布说明/截图
THIRD_PARTY_NOTICES.md            开源归属（Mohnish Island MIT）
```

## 已知限制
- **不是系统原生灵动岛**：无法把自己的视图画进三星系统岛；现在的方案是自绘悬浮窗，只能位于状态栏下方，不能覆盖挖孔/状态栏。真正系统岛仍只能依赖三星是否采纳第三方 Live Updates。
- **未在 Samsung SM-S9480 / One UI 9.5 真机验证**；本机 emulator 的 API 36.1/37.2 Google APIs 图形栈崩溃问题未用于可视化验证。v1.2.0 的界面/交互证据来自 Android 15 (API 35) headless emulator。
- **必须开悬浮窗权限**；无权限时无岛（UI/诊断会提示）。部分厂商/省电策略可能停止通知监听或前台服务。
- 岛显示期间 Android 要求有一条低优先级**运行通知**；它会在岛隐藏后一并移除。通知权限被拒绝时岛仍可运行，但运行通知可能不显示。
- **普通通知不进岛、不复制**。音乐进岛可能和播放器自己的系统媒体通知/Now Bar 同时出现（One UI 可能显示两条媒体界面）。
- 未安装/登录真实 KFC、美团、高德等 App；测试用 adb 通知与 MediaSession fixture。RemoteViews 隐藏文字的导航/通知只能展示可读取字段。
- Debug 签名；未做正式发布签名、Play 政策或续航长测。
- 动画参数适配自 Mohnish Island 的 spring/gesture 数据，但 One UI 9.5 系统动画的精确曲线/交互并非公开规格，不能声称逐帧一致。

## 开发文档
- [v1.2.0 验证报告](docs/v1.2.0-verification.md)
- [v1.2.0 发布说明](docs/release-notes-v1.2.0.md)
- [CHANGELOG](CHANGELOG.md) · [NEXT_SPRINT](NEXT_SPRINT.md) · [AGENTS.md](AGENTS.md)
- [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)
- v1.1.1 历史文档：[验证](docs/v1.1.1-verification.md) · [发布说明](docs/release-notes-v1.1.1.md)
- v1.1.0 历史文档：[验证](docs/v1.1.0-verification.md) · [发布说明](docs/release-notes-v1.1.0.md)
- v1.0.0 历史验证：[docs/v1.0.0-verification.md](docs/v1.0.0-verification.md)
