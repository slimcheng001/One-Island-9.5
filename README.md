# One Island 9.5

[![Android Build & Tests](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml/badge.svg?branch=main)](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml)
[![Release](https://img.shields.io/github/v/release/slimcheng001/One-Island-9.5?include_prereleases&label=release)](https://github.com/slimcheng001/One-Island-9.5/releases)

面向 **Samsung SM-S9480 / Android 17 / One UI 9** 的灵动岛通知助手：把真实通知、外卖订单与取餐码、媒体会话、导航提示统一成可交互的活动事件，显示在顶部紧凑灵动岛和可展开卡片中。

> 当前版本 **v1.0.0**（versionCode 100）是 **debug 签名开发构建**。已在 **Android 15 (API 35) 模拟器**上完成交互与数据链路验证，**尚未在 Samsung SM-S9480 真机 / Android 17 / One UI 9 上验证**。请以 [验证报告](docs/v1.0.0-verification.md) 为准。

## 截图

以下截图来自 API 35 模拟器验证：通知由 `adb shell cmd notification post` 真实注入 Android 通知系统，媒体信息来自测试用 `MediaSession` fixture（非 Spotify/YouTube Music 真机数据）。详见验证报告。

| 主界面 · 权限引导 | 多事件灵动岛 | 音乐与播放控制 |
| --- | --- | --- |
| ![home](docs/screenshots/home-permissions.png) | ![overlay](docs/screenshots/overlay-expanded.png) | ![music](docs/screenshots/music-controls.png) |

| 通知来源 | 历史记录 | 诊断中心 |
| --- | --- | --- |
| ![sources](docs/screenshots/sources.png) | ![history](docs/screenshots/history.png) | ![diagnostics](docs/screenshots/diagnostics.png) |

## 功能

### 1. 真实通知与权限
- `NotificationListenerService` 监听用户授权来源的通知，支持标题、正文、BigText、SubText、SummaryText、InfoText、Ticker、文本行，并自动折叠重复/重叠字段。
- 独立实时检查：通知访问、悬浮窗、系统通知权限、电池优化、监听服务连接和悬浮窗运行状态。从系统设置返回后立即刷新并给出下一步提示。
- 完整引导：通知访问设置、悬浮窗设置、Android 13+ 运行时 `POST_NOTIFICATIONS` 授权、应用通知设置、电池优化设置。Android 13+ 侧载安装若通知访问开关为灰色，应用内排查清单会提示“允许受限设置”。
- 悬浮窗使用 `TYPE_APPLICATION_OVERLAY` + 前台服务 `specialUse`，`startForeground`、`addView`、`updateViewLayout`、`removeView` 均有异常捕获与持久化诊断。运行中检测到权限被撤销会立即停止并显示错误。
- 常驻通知提供“停止灵动岛”操作，点击通知可回到控制中心。
- 启动、停止、重复启动均幂等；Android 15+ 仅从可见 Activity/用户操作启动前台服务，后台启动失败会被捕获并显示。

### 2. 外卖 / 订单 / 取餐码
- 统一解析订单状态：已下单、已确认/商家接单、制作/配餐中、可取餐、已取餐、已送达、已取消；状态只前进不回滚，延迟通知不会覆盖新状态。
- 取餐码只从明确标签提取：`取餐码 / 取餐号 / 取餐编号 / 取货码 / 提货码 / pickup code / collection code` 等；要求包含数字且长度 3–8，拒绝“取餐码将在备好后发送”等无实际码的文本，也拒绝订单号、总价、长数字串误识别。
- 已覆盖并测试的中文真实措辞（来自公开资料/开源测试语料）：`您的餐已配好，请取餐。`、`配餐中`、`已出餐`、`请到吧台取餐`、`骑手已取餐，正在配送中`、`已送达`、`已核销`、`请准备取餐` 等。
- 已知品牌/来源：KFC 中国（`com.yek.android.kfc.activitys`）、麦当劳中国（`com.mcdonalds.gma.cn`）、KFC 其他地区、麦当劳其他地区、美团（`com.sankuai.meituan` / `.takeoutnew`）、饿了么（`me.ele`）、瑞幸（按标签/包名识别）、Uber Eats、DoorDash、foodpanda、星巴克。
- 来源包名与名称均做宽松识别；KFC/McDonald's 等品牌只用于来源归属和分类，**不会生成源通知里没有的订单号或取餐码**。
- 取餐码在灵动岛卡片中以独立高亮码框显示；通知被用户清除后，未完成订单/取餐码仍保留到过期或用户关闭；已取餐/已送达订单在通知移除时进入“已完成”历史。

### 3. 真实音乐信息与控制
- 通过已授权的 `NotificationListenerService` 调用 `MediaSessionManager.getActiveSessions(listenerComponent)`，**不申请 `MEDIA_CONTENT_CONTROL`**。
- 读取真实 `MediaMetadata`：歌曲名、歌手（ARTIST → ALBUM_ARTIST → DISPLAY_SUBTITLE）、专辑、真实封面（ART → ALBUM_ART → DISPLAY_ICON）。封面缩放到 ≤256 px，按内容哈希缓存到应用私有目录，最多保留约 80 张。
- 读取真实 `PlaybackState`：播放中、已暂停、缓冲中、连接中（显示为未知）、停止/错误时移除卡片。
- 播放/暂停/上一首/下一首**只在控制器通过 `PlaybackState.actions` 声明对应能力时显示**；点击后通过 `MediaController.TransportControls` 发送，并用真实回调更新界面。
- 同曲目位置刷新（无信息变化）不会重复写入/广播/重建卡片；降级到无封面时保留旧封面仅限同一曲目，切歌会清除旧封面。
- 媒体会话来源同样遵循“通知来源”选择；音乐开关关闭会移除当前音乐卡片并停止监控。
- 已修复“暂停超过 30 分钟自动过期后恢复播放”场景：过期属于自动生命周期，新更新会重新激活；用户主动关闭/完成的卡片不会被重新打开。

### 4. 导航
- 已知导航来源：Google Maps、高德地图、百度地图、腾讯地图、Waze、HERE WeGo 等；其他包只要有明确转向指令也可识别。
- 解析来源实际提供的字段：路线指令、距离、ETA、目的地。支持 Google Maps 的可见 extras 结构（`android.title = 距离`、`android.text = 道路/指令`、`android.subText = "13 min · 4.6 mi · 11:55 ETA"`），非断行空格已归一化。
- 只显示真实文本；未解析到的字段留空，不用猜测填充。若通知只包含通用标题/正文，卡片仍诚实展示原文。
- 导航关闭后不丢弃通知，而是回退为普通通知。
- 不承诺所有导航 App 的逐向导航：大量导航内容绘制在 RemoteViews 中，`NotificationListenerService` 无法读取；AMap/Baidu 实机通知格式尚未验证。

### 5. 多事件、去重、优先级、过期与历史
- 活动事件同屏展示，紧凑岛显示最高优先级事件 + 数量徽标；展开卡片最多 6 项，超出会提示其余数量。
- 优先级：导航 > 取消/可取餐订单 > 音乐播放 > 普通进行中订单 > 暂停音乐 > 普通通知。同级按最近更新排序。
- 去重/合并：稳定身份（订单号、通知 key、媒体会话）、同通知 key 更新、同一通知先普通后订单可升级、通用通知短窗口相同文本去重；冲突的订单号不会错误合并。通知更新保持用户已完成/已关闭生命周期。
- 过期时间：导航 45 分钟、普通通知 2 小时、订单默认 6 小时/可取餐 12 小时、音乐播放 12 小时/暂停 30 分钟；到期自动进入历史并在下次刷新时更新界面。
- 历史记录保留最多 250 条已结束/过期/移除事件，支持恢复与永久删除、清空历史；恢复会刷新过期时间。
- 用户清除通知时：普通通知与导航进入历史；未完成订单/取餐码保留；已取餐/已送达订单进入“已完成”历史。

### 6. 界面
- 单 Activity 原生 View 实现（无 AndroidX/Compose 依赖）：深色渐变主题、自定义灵动岛 Logo、自适应/单色 Launcher Icon、圆角卡片、状态胶囊、自定义开关与图标。
- 四个标签页：**概览 / 来源 / 历史 / 诊断**。
- 概览：实时事件、权限清单与下一步提示、悬浮窗启停、显示偏好、隐私说明。
- 来源：允许所有应用、按名称/包名搜索、逐个开关、清空已选、刷新应用列表、单个来源开启数量。
- 历史：事件卡片、关闭原因、详情弹窗（完整源内容、取餐码、导航字段、音乐字段、时间）、恢复/删除/清空。
- 诊断：监听/权限/悬浮窗/电池/事件计数、最近错误、复制诊断信息、清空日志、三星/One UI 排查清单及直达系统设置入口、最近日志（不包含通知正文/标题/取餐码/歌曲信息）。
- 悬浮岛：紧凑态（来源图标/封面、标题、副标题、数量、展开箭头）和展开态（事件卡片、取餐码大码框、音乐封面与控制、导航指令与距离/ETA 胶囊、完成/关闭/打开来源应用）。支持点击展开、外部点击收起、12 秒默认自动收起（可在设置中切换为关闭/8/12/20/30 秒）、展开/收起动效。
- 当 One Island 处于前台时，界面顶部会为紧凑灵动岛预留空间，避免遮挡自身标题栏；打开控制中心会收起已展开的灵动岛；外部点击可收起。
- 支持边到边布局与系统栏/刘海/IME insets；深色系统栏图标适配 Android 15/16 边到边要求。

### 7. 隐私与安全
- 不申请 `INTERNET` 权限；通知内容、媒体信息、取餐码、历史只保存在本机。
- 未集成统计、广告、崩溃上报或远程配置 SDK。
- 诊断日志仅保存应用包名、事件类型、状态迁移和错误摘要，不保存通知正文、标题、取餐码、订单号、歌曲名或封面。
- `allowBackup=false`，不参与云备份；签名材料不入库。

## 安装与权限配置

### 获取 APK
- 首选 GitHub Release：[v1.0.0](https://github.com/slimcheng001/One-Island-9.5/releases/tag/v1.0.0)（CI 在 tag 上构建并上传 `One-Island-9.5-v1.0.0-debug-apk`）。
- 或已验证成功的 Artifacts：[Actions run 50448056431](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50448056431) → `One-Island-9.5-debug-apk`（保留 30 天；该 run 已通过单元测试、Android Lint、assembleDebug 与 artifact 上传）。
- 全部工作流记录：[Actions](https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml)。
- 本地构建产物：`One-Island-9.5-v1.0.0-debug.apk`（仓库根目录，未纳入 Git）。本次本地最终产物：
  - 大小：1,081,298 字节
  - SHA-256：`17C32CC50625F4814C506E8C848A95C6A0B055264ECD22D50FBAEF43DF52CECE`
  - 签名：Android Debug（APK Signature Scheme v2）
  - **注意**：CI 构建会使用 Runner 的 debug keystore，因此 CI APK 的哈希与本地不同，但功能等价；两者都只能用于开发/侧载，不是发布签名。

安装（启用 USB 调试）：
```powershell
adb install -r One-Island-9.5-v1.0.0-debug.apk
```
也可把 APK 传到手机后点击安装；首次需允许“安装未知应用”。

### 首次配置步骤
1. **通知访问**：打开 One Island → 概览 → “通知访问 / 去开启” → 在系统列表开启 **One Island 9.5**。Android 13+ 侧载 APK 如果开关是灰色：进入 应用信息 → 右上角 ⋮ → **允许受限设置**，再回来开启。
   - Android 16/17 的通知访问详情页包含“实时 / 通知 / 静默”等类型过滤（部分系统还显示“会话”），请确保需要的类型保持开启；否则对应通知不会到达监听服务。
2. **悬浮窗权限**：概览 → “悬浮窗权限 / 去开启” → 开启“显示在其他应用上层”。
3. **系统通知权限**（Android 13+）：可在概览手动“去开启”，或首次点击“启动灵动岛”时按系统弹窗授权。拒绝后悬浮窗仍可运行，但常驻运行通知不会显示；建议授权。
4. **后台运行**（One UI 强烈建议）：设置 → 应用 → One Island → 电池 → **不受限制**；在最近任务中锁定 One Island；如有“休眠应用/深度休眠应用”，将 One Island 排除。概览提供“去设置”入口和状态检测。
5. **通知来源**：来源页逐个开启应用，或打开“允许所有应用”。默认保持隐私优先的空选择，必须配置来源后才能接收通知。开启“允许所有应用”时，`android` 与 `com.android.systemui` 仍保持默认排除（可单独勾选）；音乐媒体会话同样遵守来源选择。
6. **启动灵动岛**：概览 → “启动灵动岛”。首次在 Android 13+ 会请求系统通知权限。启动后顶部出现紧凑岛，点击展开。

### 三星 / One UI 9 使用建议
- **通知访问开关受限**：见上文“允许受限设置”。应用内“诊断 → 三星 / One UI 排查”提供直达入口与说明。
- **后台被杀**：One UI 的休眠/深度休眠会阻止监听和悬浮窗；必须把 One Island 设为不受限制并锁定最近任务。Android 17 的内存限制也可能杀掉长驻进程，本应用会尽量通过前台服务降低概率。
- **Now Bar / Live Updates 重叠**：One UI 9 自带媒体/导航 Now Bar 可能与灵动岛同时显示。可在系统 Now Bar 设置中关闭重复的媒体卡片；本应用不修改系统设置。
- **悬浮窗层级**：`TYPE_APPLICATION_OVERLAY` 位于状态栏和输入法之下，因此灵动岛显示在状态栏下方的顶部区域，不能覆盖状态栏图标；它可能覆盖其他应用顶部内容。打开 One Island 自身时界面会预留位置。
- **屏幕叠加层授权报错**：若授权时出现“屏幕叠加层”提示，先关闭灵动岛，或临时关闭 One Island 的“显示在其他应用上层”，授权后再开启。
- **通知访问断开**：实现 `onListenerDisconnected` 时调用 `requestRebind`，提示重新绑定并写入诊断；应用更新/重装后请重新检查通知访问来源过滤。

### 来源包名参考
| 应用 | 包名 |
| --- | --- |
| KFC 中国（肯德基） | `com.yek.android.kfc.activitys` |
| 麦当劳中国 | `com.mcdonalds.gma.cn` |
| 美团 / 美团外卖 | `com.sankuai.meituan` / `com.sankuai.meituan.takeoutnew` |
| 饿了么 | `me.ele` |
| Google Maps | `com.google.android.apps.maps` |
| 高德地图 | `com.autonavi.minimap` |
| 百度地图 | `com.baidu.BaiduMap` |
| Waze | `com.waze` |
| Spotify | `com.spotify.music` |
| YouTube Music | `com.google.android.apps.youtube.music` |
| QQ 音乐 | `com.tencent.qqmusic` |
| 网易云音乐 | `com.netease.cloudmusic` |

应用也会通过应用名识别（例如“肯德基”“麦当劳”“美团”“高德地图”）；若上述包名或名称变化，仍可在来源页按实际应用开启。

## 构建与测试

环境：JDK 17、Android SDK platform 35 + build-tools 35.0.0、Gradle 8.9（Wrapper）、AGP 8.7.3、Kotlin 2.0.21、minSdk 26 / targetSdk 35 / compileSdk 35。

```bash
./gradlew --no-daemon clean testDebugUnitTest lintDebug assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```
Windows 本地可用 `gradlew.bat`；本次本地使用同版本 Gradle 8.9 直接运行相同任务。

最近一次本地结果：
- **单元测试：147 / 147 通过**（10 个测试类，0 失败 0 跳过）
  - `EventMergerTest` 27
  - `MediaPlaybackMapperTest` 27
  - `NotificationEventParserTest` 25
  - `NotificationSnapshotTest` 7
  - `NotificationTaskParserTest` 11（保留 v0.3.x 兼容 API）
  - `OrderNotificationParserTest` 16
  - `NavigationNotificationParserTest` 16
  - `BrandResolverTest` 5
  - `TimeFormatTest` 6
  - `TaskMergerTest` 7（保留旧模型兼容）
- **Android Lint：通过**（0 errors，25 warnings；警告主要为未使用资源、Logo 绘制期分配与旧版备份属性提示）
- **assembleDebug：成功**，产物体积 1,081,298 字节，`apksigner verify` 通过（v2 签名 / Android Debug）。

GitHub Actions 工作流 [`.github/workflows/android-build.yml`](.github/workflows/android-build.yml)：
- push / PR / 手动触发：安装 platform 35 & build-tools 35，执行 `clean testDebugUnitTest lintDebug assembleDebug`；
- 上传 `One-Island-9.5-debug-apk` 和测试/Lint 报告；
- push `v*` tag：额外创建/更新 GitHub Release 并上传 APK。
- 所有 Actions：<https://github.com/slimcheng001/One-Island-9.5/actions/workflows/android-build.yml>
- **CI 已验证通过**：`ed539d0` 的 [Android Build & Tests run #51](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50448056431) 中，单元测试、Android Lint、assembleDebug、APK/test/lint artifact 上传全部成功；Artifacts 为 `One-Island-9.5-debug-apk` 与 `One-Island-9.5-test-and-lint-reports`。
- **v1.0.0 Release 已验证通过**：tag `v1.0.0` 的 [run #53](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50448365850) 成功；GitHub API 确认 [Release v1.0.0](https://github.com/slimcheng001/One-Island-9.5/releases/tag/v1.0.0) 已创建（pre-release）并上传资产 `One-Island-9.5-v1.0.0-debug.apk`（1,081,298 字节，状态 uploaded）。

## 验证等级与证据
- **本地构建/单元测试/Lint**：通过（147 tests；0 lint errors）。
- **GitHub Actions CI**：通过（run 50448056431，见上）。
- **模拟器验证**：Android 15 (API 35) `sdk_gphone64_x86_64`，WHPX 加速，Pixel 6 AVD，headless；验证了权限引导、前台服务悬浮窗、真实 Android 通知（adb 注入）、多事件、订单/取餐/配送/导航/普通通知解析、通知更新去重、清除通知生命周期、完成/关闭/历史恢复、诊断、真实 `MediaSession` 元数据/封面/播放控制/会话移除、权限撤销时停止悬浮窗。
- **Samsung SM-S9480 真机**：**未验证**（本环境无该设备）。One UI 9 的实际后台策略、Now Bar 重叠、三星通知格式与受限设置流程仍需真机确认。
- **第三方 App 实机数据**：未安装/登录 KFC、麦当劳、美团、高德、百度地图、Spotify 等真实应用，因此这些 App 的**线上推送格式未验证**；解析规则基于公开测试语料与可验证的 Google Maps extras 结构。详见 [验证报告](docs/v1.0.0-verification.md)。

## 已知限制
- 仅 debug 签名；没有 release keystore。发布到应用商店前需要正式签名和 targetSdk 升级（Android 17/Google Play 新要求；当前 targetSdk 35 可侧载运行，但 Play 更新需 target 36+）。
- 目标设备未真机测试；Samsung/One UI 9 的省电、休眠、Now Bar、通知访问更新行为可能需要在真机上补充适配。
- 导航与部分通知内容由 RemoteViews 自定义绘制，系统不向 `NotificationListenerService` 暴露文本；本应用只展示可读取的 extras，并已在 UI 中明示。
- 手机号验证码类通知可能被 Android 15+ 对不可信应用自动脱敏；本应用不针对 OTP 做提取。
- 外卖/取餐码解析为启发式规则，依赖通知中实际包含的标签与状态词；不保证所有门店/版本/语言的措辞，也不会凭空生成码。
- 媒体控制取决于播放器是否公开 MediaSession 并声明 `ACTION_*`；未声明时不显示对应按钮。没有直接验证 Spotify/YouTube Music 等真实 App 的本机行为。
- 不使用 Android 16/17 的 Live Updates / Now Bar 官方 API（需要 compileSdk 36+ 与额外权限/样式）；当前实现是独立的 `SYSTEM_ALERT_WINDOW` 叠加层。
- 灵动岛布局为顶部居中固定位置，未实现拖动；悬浮窗不能覆盖状态栏。
- 没有网络、云同步、账号或自动更新功能（符合本地处理隐私定位）。
- 未在真机上验证自动过期计时器长时间运行；过期/历史规则由单元测试覆盖，模拟器上通过短时状态与真实清除事件验证了刷新路径。

## 项目结构
```
app/src/main/java/com/oneisland/
  MainActivity.kt                    控制中心 UI、权限流程、来源/历史/诊断
  core/events/                       统一事件模型、EventPolicy、EventMerger、EventRepository
  core/tasks/                        旧 v0.3.x 订单模型（兼容层）与 BrandResolver
  core/settings/AppSettings.kt       显示偏好
  core/diagnostics/DiagnosticsStore  持久化诊断与监听运行时状态
  core/util/TimeFormat.kt            时间格式
  notifications/
    IslandNotificationListener.kt    通知监听、订单/导航/通用路由、媒体监控宿主
    NotificationSnapshot*.kt         Notification extras 提取与归一化
    OrderNotificationParser.kt       订单/取餐码/状态解析
    NavigationNotificationParser.kt  导航字段解析
    NotificationEventParser.kt       分类路由
    NotificationTaskParser.kt        旧解析 API 兼容层
  media/                             MediaSessionManager/Controller、封面存储、控制分发、纯映射
  overlay/IslandOverlayService.kt    灵动岛前台服务与 UI
  overlay/OverlayRuntime.kt          运行状态
  ui/                                主题、组件、Logo、开关、权限/图标工具
app/src/test/java/com/oneisland/     147 个纯 JVM 单元测试
docs/                                实现/验证/发布说明与截图
.github/workflows/android-build.yml  CI 构建、测试、Lint、APK Artifact、Release
```

## 开发文档
- [v1.0.0 验证报告](docs/v1.0.0-verification.md)
- [v1.0.0 发布说明](docs/release-notes-v1.0.0.md)
- [CHANGELOG](CHANGELOG.md)
- [NEXT_SPRINT](NEXT_SPRINT.md)（原始任务清单与完成状态）
- [AGENTS.md](AGENTS.md)（仓库开发规范）
