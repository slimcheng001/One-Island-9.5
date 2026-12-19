# One Island 9.5

[![Android Build & Tests](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml/badge.svg?branch=main)](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml)
[![Release](https://img.shields.io/github/v/release/slimcheng001/One-Island-9.5?include_prereleases&label=release)](https://github.com/slimcheng001/One-Island-9.5/releases)

面向 **Samsung SM-S9480 / Android 17 / One UI 9.5** 的通知助手：通过**系统通知 + Android Live Updates**呈现进行中的外卖、取餐、配送与导航，不再在本机绘制常驻悬浮窗。普通聊天/提醒会以 One Island 普通系统通知镜像显示（可关闭）；音乐由 Android 原生媒体通知/控制负责，One Island 在应用内汇总、提供历史与控制。

> 当前版本 **v1.1.1**（versionCode 111，debug 签名开发构建）。已在 **Android 15 (API 35) 模拟器**完成界面、标准系统通知、普通通知镜像、操作按钮、滑动移除、恢复、媒体控制验证；在 **Android 17 (API 37.2) AOSP ATD 模拟器**验证了 Android Live Update 提升标志 `PROMOTED_ONGOING`。**尚未在 Samsung SM-S9480 / One UI 9.5 真机上验证**。详见 [v1.1.1 验证报告](docs/v1.1.1-verification.md)。

## 为什么改为通知方式

公开报道显示，One UI 9.5 的“灵动岛”是把 Android 已有的**进行中通知、媒体播放、计时器**等系统功能合并到顶部区域，而不是开放一个第三方悬浮窗接口（例如 [9to5Google 对 One UI 9.5 灵动岛的实际演示报道](https://9to5google.com/2026/12/08/samsungs-dynamic-island-clone-gets-a-hands-on-leak-video/)）。Android 官方面向 App 的公开入口是 **Live Updates**：

- [Android Live Updates 官方文档](https://developer.android.com/develop/ui/views/notifications/live-update)
- API 级别：Android 16 QPR2（API 36.1）起，Android 17（API 37+）继续支持；base API 36 尚不包含这些方法。
- 要求：`POST_PROMOTED_NOTIFICATIONS` 普通权限、`setRequestPromotedOngoing(true)`、`setOngoing(true)`、`contentTitle`、无自定义 `RemoteViews`、非组摘要、非 `IMPORTANCE_MIN` 渠道；可用 `setShortCriticalText` 提供状态栏胶囊短文本。
- 适用场景：进行中的导航、配送/取餐跟踪等；Android 明确不建议用于聊天、广告、快捷入口。

因此 v1.1.0 **移除了悬浮窗与前台悬浮服务**，v1.1.1 又补齐了普通通知镜像与失败回退，改为：

1. `NotificationListenerService` 读取真实来源通知并生成统一事件；
2. 对**进行中的订单/外卖/取餐/导航**发布**一条**系统实时活动通知（`BigTextStyle`，按优先级取顶部事件，状态栏短文本显示取餐码/ETA/状态）；
3. 在 Android 16.1+/17+ 请求提升为 **Live Update**；系统未允许或设备不支持时，自动退化为普通常驻通知；
4. 普通聊天通知不成为 Live Update（Android 规则），但从 v1.1.1 起默认以 **One Island 普通系统通知镜像**显示（可在显示偏好关闭）；来源 App 原通知不会被取消。音乐由播放器自己的媒体通知/系统媒体控制负责，One Island 不重复发布音乐实时活动。

> One UI 9.5 尚未提供公开的第三方“画到灵动岛里”的接口；本实现严格使用 Android 公共 API，并通过标准系统通知/Live Update 让 One UI 9.5 有机会将其显示为灵动岛/Now Bar 活动。**这不等于已在 One UI 9.5 真机上验证**。

## v1.1.1 修复：用户反馈“权限已开但通知栏没有 One Island 通知”

- **来源改成必选第 3 步**：首次安装若未选择任何来源，首页徽标显示“待配置”，来源卡片显示“未选择 / 去选择”，通知卡直接提示“还没有选择通知来源”，不再说“一切就绪”。必选计数改为 `x / 3`。这是最可能的原因——v1.1.0 默认不读取任何 App，却没把选择来源列为必选步骤。
- **普通通知现在也会出现**：聊天/提醒等普通通知默认以 **One Island 普通系统通知镜像**发布（独立“普通通知”渠道，可逐条“关闭/打开”，可在显示偏好关闭“普通通知系统镜像”）。它们**不会**成为 Live Update；来源 App 原通知仍保留，所以会有两条（One Island 镜像 + 来源原通知）。音乐仍不重复，由播放器自己的媒体通知/Now Bar 负责。
- **Live Update 失败不再沉默**：如果 OEM 在构建或发布提升通知时抛异常/拒绝，自动回退成标准常驻通知并记录诊断，不再出现“状态标成发布失败但通知栏什么都没有”。
- **更明确的状态**：没有进行中实时活动时显示“等待实时活动”，并解释普通聊天走普通通知镜像；诊断增加“普通通知系统镜像 开/关”。
- 对应的新截图：请先看下方“权限/首次安装”和“系统通知”两张。

## 截图

以下截图来自 **Android 15 (API 35) 模拟器**：该版本没有 Live Updates API，因此实时活动以**标准系统通知**展示。测试通知由 adb 注入，媒体来自测试用 `MediaSession` fixture，不是 KFC/美团/Spotify 的真实线上数据。`home-setup.png` 与 `notification-shade.png` 是 **v1.1.1** 新截图；其余界面截图来自 v1.1.0 构建（界面结构相同）。

| 概览 · v1.1.1 首次安装：未选来源 | 通知栏：普通通知镜像 + 实时活动 | 正在播放 · 真实 MediaSession |
| --- | --- | --- |
| ![home setup](docs/screenshots/home-setup.png) | ![mirror notification](docs/screenshots/notification-shade.png) | ![now playing](docs/screenshots/now-playing.png) |

| 通知来源 | 历史记录 | 诊断中心 |
| --- | --- | --- |
| ![sources](docs/screenshots/sources.png) | ![history](docs/screenshots/history.png) | ![diagnostics](docs/screenshots/diagnostics.png) |

## 功能

### 1. 系统实时活动通知（Live Updates）
- 不再申请 `SYSTEM_ALERT_WINDOW`、不再使用前台服务/悬浮窗；应用只申请 `POST_NOTIFICATIONS` 与 `POST_PROMOTED_NOTIFICATIONS`。安装后不会在其他 App 上显示常驻窗口。
- 对当前活动事件中**可提升**的类型发布一条系统通知：
  - `NAVIGATION`：进行中的导航；
  - `ORDER` / `PICKUP` / `DELIVERY`：未到终态（未取餐/未送达/未取消）的订单与配送；**外卖“骑手已取餐、正在配送中”仍视为进行中**，不会提前结束。
- 优先展示导航；其次取餐/订单/外卖（按 `EventPolicy` 优先级与更新时间排序）。
- 标题含真实来源名称与状态（如“肯德基 · 可取餐”）；正文与大文本列出所有活动（最多 6 条，超出提示“另有 N 项”）；状态栏短文本：取餐码、导航 ETA/距离或状态。
- 支持的操作：
  - 通知内容点击 → 打开 One Island 控制中心；
  - 动作按钮 **完成/结束** → 将顶部事件标记完成并自动切换下一条实时活动；
  - 动作按钮 **关闭** → 将顶部事件关闭并自动切换；
  - 来源 App 有启动入口时提供 **打开** 按钮。
- 通知持续到最后一个实时活动结束/过期（按最晚过期时间设置 `setTimeoutAfter`，并在事件变化时更新）。
- 若 OEM 在构建/发布 Live Update 时拒绝或抛异常，会**回退为标准常驻通知**并记录诊断，而不是无通知。
- 用户从通知栏**滑动移除**后，相同活动不会自动重发；出现新的实时活动，或在应用内按“重新显示通知”后恢复。应用内可看到“已从通知栏收起”的状态。
- Android 16.1+/17+ 的 Live Update 提升：
  - 检查 `NotificationManager.canPostPromotedNotifications()`；
  - 在用户允许时设置 `setRequestPromotedOngoing(true)`、`setShortCriticalText(...)`、`setOngoing(true)`、`contentTitle`、`BigTextStyle`，不使用自定义视图；
  - 发布后读取 `FLAG_PROMOTED_ONGOING` 记录是否被系统提升；`hasPromotableCharacteristics()` 用于结构检查；
  - 解析失败、渠道被关闭、系统通知关闭、通知权限未开启等状态都有可见 UI 与诊断；通知渠道被系统关闭时提供直达设置按钮。
- 待确认/不支持 Live Updates 的设备（Android 15 及以下、base Android 16）会以普通系统通知显示，不会崩溃或伪造提升状态。

### 1.1 普通通知系统镜像（v1.1.1）
- 对仍然活动中的 `GENERAL` 事件（聊天/提醒/短信等）发布**非持续、可滑动删除**的 One Island 系统通知；逐条独立，通知栏自动归入 “One Island 9.5” 分组。
- 内容来自源通知的真实标题/正文，子标题显示来源 App 名；操作有“关闭”和（来源可启动时的）“打开”；不会成为 Live Update，也不会触发状态栏胶囊。
- 独立通知渠道“普通通知”；默认开启，可在“显示偏好 → 普通通知系统镜像”关闭。关闭时仅保留来源 App 原通知。
- 不复制音乐；音乐使用播放器自己的媒体通知/Now Bar。
- 限制：同一条聊天会在通知栏出现来源 App 原通知和 One Island 镜像两条；One Island 不会取消来源通知。

### 2. 权限与首次配置
- 概览提供清晰的检查清单：
  1. **通知访问**（读取来源通知，必需）；
  2. **系统通知权限**（发布实时活动通知，必需；Android 13+ 运行时授权，包含应用级通知开关检查）；
  3. **通知来源**（必需；到“来源”逐个开启应用或打开“允许所有应用”。默认不读取任何来源——**不选来源就不会有任何 One Island 通知**）；
  4. **实时更新（Live Updates）**（Android 16.1+/17+ 建议/按需允许；打开系统对应的实时更新设置）；
  5. **后台运行**（可选；One UI 电池不受限制、最近任务锁定）。
- 系统通知权限按钮会触发 Android 13+ 运行时授权；被拒绝后再次操作会进入应用通知设置。系统拒绝、权限撤销、通知渠道关闭都有诊断与错误说明。
- 不再要求/引导悬浮窗权限；旧版 v1.0 已授予的悬浮窗权限可在系统设置中撤销，v1.1.x 不会使用。

### 3. 外卖 / 订单 / 取餐码
- 统一解析订单状态：已下单、商家接单、制作中、可取餐、已取餐、已送达、已取消；状态只前进不回滚，延迟通知不会覆盖新状态。
- 取餐码只从明确标签提取（`取餐码/取餐号/取餐编号/取货码/提货码/pickup code/collection code` 等），要求含数字且长度 3–8；拒绝“取餐码将在备好后发送”等无实际码文本，避免订单号、总价、长数字串误报。
- 真实品牌/包名：KFC 中国 `com.yek.android.kfc.activitys`、麦当劳中国 `com.mcdonalds.gma.cn`、美团 `com.sankuai.meituan` / `.takeoutnew`、饿了么 `me.ele`、瑞幸、KFC 其他地区、麦当劳其他地区、Uber Eats、DoorDash、foodpanda、星巴克等。
- 取餐码在通知短文本、通知大文本、应用内事件和详情中展示；不会推测或生成来源中没有的取餐码。
- 来源通知被清除时：普通通知与导航进入历史；未完成订单/取餐码保留；已取餐/已送达订单进入已完成历史；配送中的“已取餐”继续保留。

### 4. 音乐
- 读取真实 `MediaSession`（`MediaSessionManager.getActiveSessions(listenerComponent)`，不需要 `MEDIA_CONTENT_CONTROL`）：歌曲、歌手、专辑、真实封面、播放状态。
- **系统媒体通知/Now Bar 由播放器自己提供**；One Island 不重复发布音乐 Live Update，避免与系统媒体控制竞争。
- 应用内新增“正在播放”卡片，展示真实封面、元数据与可用控制（上一首/播放/暂停/下一首）；只有播放器通过 `PlaybackState.actions` 声明的动作才显示。操作通过真实 `MediaController.TransportControls` 发送。
- 保留封面缩放/缓存、来源过滤、位置刷新去重、会话释放清理与暂停过期后恢复等既有逻辑。

### 5. 导航
- 支持 Google Maps、高德地图、百度地图、腾讯地图、Waze、HERE WeGo 等来源；解析导航通知中真实可见的路线指令、距离、ETA、目的地。
- 支持 Google Maps 可见 extras 结构（`title=距离`、`text=道路/指令`、`subText="13 min · 4.6 mi · 11:55 ETA"`），并归一化非断行空格。
- 导航关闭后仍以普通通知处理，不丢弃；
- 部分导航 App 的内容在 `RemoteViews` 中，监听服务读不到；本应用不猜测、不伪造，只展示可读取字段。

### 6. 多事件、去重、优先级、过期与历史
- 活动事件在应用内实时列表展示；实时活动通知聚合所有可提升活动，顶部事件 + 其余项。
- 优先级：导航 > 取消/可取餐订单 > 音乐播放 > 进行中订单/外卖 > 已取餐订单 > 暂停音乐 > 普通通知。音乐/普通通知不进入系统实时活动通知。
- 去重/合并：通知 key 合并、订单号/通知 key/媒体会话稳定身份、通用通知短窗口去重、冲突订单号不错误合并；状态只前进。
- 过期：导航 45 分钟、普通通知 2 小时、订单 6 小时/可取餐 12 小时、音乐播放 12 小时/暂停 30 分钟；到期的实时活动会通过监听服务定时器与系统 `setTimeoutAfter` 退出通知。
- 历史最多 250 条，支持恢复、永久删除、清空；通知动作完成/关闭的事件进入历史；从通知栏收起通知不会关闭事件，只抑制自动重发。

### 7. 界面、设置与诊断
- 深色现代 UI、自定义自适应/单色应用图标、四标签：概览 / 来源 / 历史 / 诊断。
- 概览：系统实时活动卡片（状态、开关、权限入口、立即同步/重新显示通知）、正在播放、实时事件、显示偏好、隐私说明。
- 来源：允许所有应用（默认排除 `android` 与 `com.android.systemui`）、搜索、逐个开关、清空、刷新。
- 历史：事件卡片、关闭原因、详情弹窗、恢复、删除、清空。
- 诊断：通知访问/监听服务/系统通知/实时更新/实时活动通知/渠道状态、事件计数、接收/忽略、最近连接、设备/系统；复制诊断信息（不含通知正文）、清空日志、One UI 9.5 排查清单与系统设置直达入口。
- 隐私：无 `INTERNET` 权限；无统计/广告/崩溃上报 SDK；`allowBackup=false`；日志只含包名、事件类型、状态迁移与错误摘要，不含通知正文、标题、取餐码、歌曲名或封面。来源应用的原通知不会被 One Island 取消或改写。

## 安装与权限配置

### 获取 APK
- GitHub Release：[v1.1.1](https://github.com/slimcheng001/One-Island-9.5/releases/tag/v1.1.1)（CI 构建，tag 触发上传 `One-Island-9.5-v1.1.1-debug.apk`）。
- Actions Artifacts：[Actions](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml) → `One-Island-9.5-debug-apk`（保留 30 天）。
- 本地构建产物：`One-Island-9.5-v1.1.1-debug.apk`（仓库根目录，未纳入 Git）。本次最终本地产物：
  - 大小：**1,124,227 字节**
  - SHA-256：`1B6EC76FD907D7BB8578E4AC381399F762EEC24F0BAF795EDD4843BF50E804F3`
  - 签名：Android Debug / APK Signature Scheme v2
  - 权限：`POST_NOTIFICATIONS`、`POST_PROMOTED_NOTIFICATIONS`（无 `SYSTEM_ALERT_WINDOW`、无前台服务权限、无网络权限）

安装：
```powershell
adb install -r One-Island-9.5-v1.1.1-debug.apk
```
也可把 APK 传到手机后点击安装；首次需允许“安装未知应用”。

### 首次配置步骤
1. **通知访问**：概览 → “通知访问 / 去开启” → 开启 **One Island 9.5**。Android 13+ 侧载 APK 若开关灰色：应用信息 → 右上角 ⋮ → **允许受限设置**。Android 16/17 的通知访问详情页请保持“实时 / 通知 / 静默”等类型开启。
2. **系统通知权限**：概览 → “系统通知权限 / 去开启” → 允许系统通知（Android 13+ 运行时弹窗）。这是发布实时活动通知的必要条件。
3. **通知来源（必需）**：在概览点“通知来源 / 去选择”，或到“来源”页逐个开启应用，或打开“允许所有应用”。默认不读取任何来源——**不选来源就不会有任何 One Island 通知**。
4. **实时更新（Live Updates）**（Android 16.1+/17+）：概览 → “实时更新（Live Updates） / 去开启” → 在系统设置中允许 One Island 的实时更新/实时活动。若系统仍不提升，通知会作为普通常驻通知显示。
5. **后台运行**（One UI 建议）：设置 → 应用 → One Island → 电池 → **不受限制**；最近任务中锁定；在休眠/深度休眠中排除。通知监听由系统绑定，但省电策略仍可能停止它。
6. **无需悬浮窗权限**：v1.1.x 不再显示任何其他应用上方窗口。不要为它授予“显示在其他应用上层”。
7. 发送来源通知后：普通聊天会出现在“One Island 9.5”分组下的普通系统通知；进行中的订单/外卖/取餐/导航会汇总为一条实时活动通知。从通知栏可查看或直接操作。

### 三星 / One UI 9.5 使用建议
- **One UI 9.5 的灵动岛/Now Bar 是系统能力**：公开演示显示它合并了 Android 的进行中通知、媒体、计时器等；本应用使用官方 Live Updates 入口。请在系统设置中允许 One Island 的实时更新；某些 ROM/OEM 可能会增加额外条件。
- **系统未提升 Live Update**：仍会以普通常驻系统通知出现；无需悬浮窗。
- **Now Bar 重叠**：One UI 9.5 的媒体/导航 Now Bar 可能与 One Island 的实时活动通知同时出现；可在系统 Now Bar 设置中关闭重复项。One Island 不修改系统设置。
- **普通聊天通知**：不会成为 Live Update（Android 规则），但 v1.1.1 默认会额外发布一条 One Island 普通系统通知镜像；来源 App 原通知仍在。可在“显示偏好 → 普通通知系统镜像”关闭，只保留来源原通知。音乐由来源播放器的媒体通知/Now Bar 负责。
- **后台被停止**：通知监听与实时活动通知的后续更新依赖监听服务活着；请按上面的电池设置。如果监听服务重启，会重新同步现有通知和系统通知。
- **通知被隐藏**：检查 One Island 的系统通知权限、应用级通知开关，以及“实时活动”通知渠道是否被关闭；诊断页会显示状态并给出入口。
- **权限受限**：通知访问开关灰色时使用“允许受限设置”。

## 构建与测试

环境：JDK 17、Gradle 8.14.3（Wrapper）、AGP 8.13.2、Kotlin 2.2.21、Android SDK **compileSdk 36.1**、targetSdk 36、minSdk 26、build-tools 36.0.0。

```bash
./gradlew --no-daemon clean testDebugUnitTest lintDebug assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```
Windows 本地可用 `gradlew.bat`；本次最终本地验证使用同版本 Gradle 8.14.3（`.tooling/gradle-8.14.3`）。

最近一次本地结果：
- **单元测试：162 / 162 通过**（12 个测试类，0 失败 0 跳过）
  - `EventMergerTest` 27
  - `MediaPlaybackMapperTest` 27
  - `NotificationEventParserTest` 25
  - `NotificationSnapshotTest` 7
  - `NotificationTaskParserTest` 11（旧 API 兼容）
  - `OrderNotificationParserTest` 16
  - `NavigationNotificationParserTest` 16
  - `LiveActivityNotificationComposerTest` 10
  - `DeliveryTrackingPolicyTest` 5
  - `BrandResolverTest` 5
  - `TimeFormatTest` 6
  - `TaskMergerTest` 7（旧模型兼容）
- **Android Lint：通过**（0 errors，26 warnings；警告主要是旧资源/API 弃用与绘制期分配提示）
- **assembleDebug：成功**，产物 1,124,227 字节；`apksigner verify` 通过（v2 / Android Debug）。

GitHub Actions 工作流 [`.github/workflows/android-build.yml`](.github/workflows/android-build.yml)：
- push / PR / 手动触发：安装 `platforms;android-36.1` 与 `build-tools;36.0.0`，执行 `clean testDebugUnitTest lintDebug assembleDebug`；
- 上传 `One-Island-9.5-debug-apk` 与测试/Lint 报告；
- push `v*` tag：创建 GitHub Release 并上传 APK；
- 所有 Actions：<https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml>。
- **CI 已验证通过**：`9d5f726` 的 [Android Build & Tests run #55](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50457821068) 成功——在 Ubuntu Runner 上安装 Android 36.1 平台、执行 162 个单元测试、Android Lint、assembleDebug，并上传 `One-Island-9.5-debug-apk` 与 `One-Island-9.5-test-and-lint-reports`。
- **v1.1.0 Release 已验证**：tag `v1.1.0` 的 [run #57](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50458467596) 成功；[Release v1.1.0](https://github.com/slimcheng001/One-Island-9.5/releases/tag/v1.1.0) 已创建（pre-release），资产 `One-Island-9.5-v1.1.0-debug.apk` 已上传，大小 1,119,007 字节，状态 uploaded。
- **v1.1.1 CI 已验证通过**：`8b05ec3` 的 [Android Build & Tests run #59](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50495816674) 成功（platform 36.1、162 测试、Lint、assembleDebug、Artifacts 上传）。
- **v1.1.1 Release 已验证**：tag `v1.1.1` 的 [run #60](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50496096507) 成功；[Release v1.1.1](https://github.com/slimcheng001/One-Island-9.5/releases/tag/v1.1.1) 已创建（pre-release），资产 `One-Island-9.5-v1.1.1-debug.apk` 已上传，大小 1,124,227 字节，状态 uploaded。

## 验证等级与证据
- **本地构建/单元测试/Lint**：通过（162 tests；0 lint errors）。
- **GitHub Actions CI**：通过（v1.1.0 run #55、v1.1.1 run #59；见上；Artifacts 均已上传）。
- **Android 15 (API 35) 模拟器（v1.1.1）**：通过——新安装的必选 2/3“未选择来源”UI、点击“去选择”→允许所有应用、普通通知 Bob/Alice 以 One Island 普通系统通知镜像出现（`id=4102`、`one_island_general:<eventId>`、`channel=one_island_general_notifications`、title/正文/子文本正确）、与实时活动通知同时存在；v1.1.0 已在该模拟器验证真实动作点击、滑动收起/重新显示、历史、诊断、MediaSession 控制。截图见上。
- **Android 17 (API 37.2) AOSP ATD 模拟器**：验证了真实 `NotificationListenerService` → 事件 → 实时活动通知链路，`dumpsys notification` 显示：
  - `flags=ONGOING_EVENT|ONLY_ALERT_ONCE|PROMOTED_ONGOING`（系统已提升为 Live Update）；
  - `category=navigation`、`BigTextStyle`、`android.shortCriticalText=String (3 min)`；
  - 标题/正文为真实注入内容；点击动作对应接收器完成导航后，通知更新为 `Shell · 可取餐`、`shortCriticalText=C321`，并继续保持 `PROMOTED_ONGOING`。
  - 该 ATD 镜像没有 SystemUI，无法目视状态栏/灵动岛/Now Bar；只能验证系统授予的提升标志和通知内容。
- **Samsung SM-S9480 真机 / One UI 9.5**：**未验证**（本环境没有该设备）。One UI 9.5 对 Live Updates 的具体呈现、额外 OEM 条件和系统灵动岛 UI 仍未确认。
- **真实第三方 App 数据**：未登录/安装 KFC、麦当劳、美团、高德、百度、Spotify 等真实 App；通知用 adb 注入，媒体用真实 `MediaSession` fixture。详见 [v1.1.1 验证报告](docs/v1.1.1-verification.md)。
- **用户 v1.1.0 实测**：用户在 Samsung 上报告“应用能打开、权限已开，但通知栏没有 One Island 通知”；因手机未暴露 ADB 接口，未能读取真机日志确认具体原因。v1.1.1 针对最可能原因修复，仍需用户重新安装验证。

## 已知限制
- **无 Samsung/One UI 9.5 真机验证**：这是当前最大风险；Android 17 标准行为与 One UI 9.5 的实际呈现可能不同。
- **Live Update 提升不是应用可强制控制的**：Android/OEM 可因用户体验设置、通知频率、渠道、系统策略等拒绝或降级。应用提供结构化条件和可见状态，但不保证一定进入状态栏胶囊/灵动岛。
- **普通通知镜像会产生重复**：v1.1.1 默认把普通聊天/提醒额外发布为 One Island 普通系统通知；来源 App 原通知仍在，因此通知栏会有两条。可在“显示偏好 → 普通通知系统镜像”关闭。音乐不重复，由播放器自己的媒体通知/Now Bar 控制。One Island 不会取消或改写来源通知。
- **媒体控制只在 One Island 应用内**：v1.0 的悬浮窗控制已按要求移除；系统媒体通知仍可控制播放。若来源 App 不发布 `MediaSession` 或隐藏元数据，则无法提供真实音乐信息/控制。
- **导航 RemoteViews**：部分导航 App 不暴露文字；本应用不推造指令，只展示可读取字段。
- **Android 16 base（API 36.0）** 没有 Live Updates API，只有从 **API 36.1** 起可用；应用在 36.0 上以普通系统通知显示。
- **targetSdk 36**：可侧载到 Android 17，但 Play 商店未来目标 API 要求、正式签名与 Android 17 行为变化仍需发布前确认。当前为 Android Debug 签名，不是商店发布包。
- **模拟器环境问题**：本机 API 36.1/37.2 **Google APIs** 模拟器在 SurfaceFlinger `RegionSampling` 读取颜色缓冲区时因 `hasReadColorBufferDma` 断言崩溃，无法用于可视化测试；因此 Live Updates 运行时验证使用了无 SystemUI 的 AOSP ATD 镜像，未能在模拟器上看到状态栏胶囊/灵动岛。此为宿主模拟器/GPU 图形栈问题，不是本应用代码触发；不同宿主机可能正常运行。
- **未实现**：Now Bar/Live Updates 的官方第三方专用 API（不存在公开入口）；Widget；通知快捷回复；云端同步/账号；自动更新；应用内修改系统 Now Bar 设置。
- **One UI 9.5 未正式提供第三方灵动岛绘制接口**；本应用不尝试写系统私有 API、反射隐藏接口或自绘悬浮窗。

## 项目结构
```
app/src/main/java/com/oneisland/
  MainActivity.kt                    控制中心 UI、权限流程、来源/历史/诊断、正在播放控制
  core/AppActions.kt                 广播 Action 与通知动作常量
  core/events/                       统一事件模型、EventPolicy、EventMerger、EventRepository
  core/notifications/                纯 JVM 实时活动通知模型/文案/淘汰与抑制规则
  core/tasks/                        旧 v0.3.x 订单模型兼容层与 BrandResolver
  core/settings/AppSettings.kt       显示、实时活动通知与普通通知镜像偏好
  core/diagnostics/DiagnosticsStore  持久化诊断与监听状态
  core/util/TimeFormat.kt            时间格式
  notifications/
    IslandNotificationListener.kt    通知监听、订单/导航/通用路由、媒体监控宿主
    NotificationSnapshot*.kt         Notification extras 提取与归一化
    OrderNotificationParser.kt       订单/取餐码/状态解析
    NavigationNotificationParser.kt  导航字段解析
    NotificationEventParser.kt       分类路由
    EventNotificationPublisher.kt    实时活动通知、普通通知镜像、Live Updates、失败回退、动作/移除抑制
    EventNotificationActionReceiver.kt 通知动作/移除事件接收器
    LiveUpdatesSupport.kt            API 36.1+/37+ Live Updates 能力与权限检查
    LiveNotificationRuntime.kt       系统通知发布状态
    NotificationTaskParser.kt        旧解析 API 兼容层
  media/                             MediaSessionManager/Controller、封面存储、控制分发、纯映射
  ui/                                主题、组件、Logo、开关、权限/图标工具
app/src/test/java/com/oneisland/     162 个纯 JVM 单元测试
docs/                                验证报告/发布说明/截图
.github/workflows/android-build.yml  CI 构建、测试、Lint、APK Artifact、Release
```
v1.0 的 `overlay/` 包、`IslandOverlayService`、`OverlayRuntime`、`SYSTEM_ALERT_WINDOW`、前台服务权限与相关 UI 已删除；v1.0.0 的验证记录保留在 [历史验证报告](docs/v1.0.0-verification.md)。

## 开发文档
- [v1.1.1 验证报告](docs/v1.1.1-verification.md)
- [v1.1.1 发布说明](docs/release-notes-v1.1.1.md)
- [v1.1.0 验证报告](docs/v1.1.0-verification.md)
- [v1.1.0 发布说明](docs/release-notes-v1.1.0.md)
- [CHANGELOG](CHANGELOG.md)
- [NEXT_SPRINT](NEXT_SPRINT.md)
- [AGENTS.md](AGENTS.md)（仓库开发规范，已更新为通知优先方向）
- [v1.0.0 历史验证报告](docs/v1.0.0-verification.md)
