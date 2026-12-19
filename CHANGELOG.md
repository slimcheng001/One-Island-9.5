# Changelog

## v1.2.0 — 2026-12-19

### User-chosen direction C: self-drawn transient One UI 9.5-style island
- Restored/rebuilt a **temporary overlay dynamic island** (`overlay/IslandOverlayService`, `IslandPresentation`, `IslandMotion`, `IslandPillGesture`, `IslandEligibility`, `OverlayRuntime`). It requires `SYSTEM_ALERT_WINDOW`; a foreground service with a low-importance `one_island_overlay_runtime` notification exists only while the island is shown. When there is no eligible live activity, the window, service, and runtime notification are all removed — no idle pill.
- Only `ORDER / DELIVERY / PICKUP / NAVIGATION / MUSIC` can enter. GENERAL chats never enter and are never copied. Terminal orders/deliveries/pickups leave; a courier-picked-up delivery stays. Music uses real MediaSession metadata/actions and can be paused from the island (verified to reach the fixture player).
- Motion and gesture logic adapted from **Mohnish Island** (MIT, commit c5251b7): 28dp-dot reveal, spring expand (0.88/300), spring collapse (0.92/420), 18dp rubber-band drag, 22% swipe threshold swapping next/previous activity, shrink→grow swap (170/300 ms), ~6s auto-collapse. See `THIRD_PARTY_NOTICES.md`.
- **Removed the entire v1.1.x system-notification presentation**: EventNotificationPublisher, LiveUpdatesSupport, LiveNotificationRuntime, EventNotificationActionReceiver, LiveActivityNotificationComposer, `POST_PROMOTED_NOTIFICATIONS`, ordinary mirroring and live notification settings. Upgrade cleanup cancels old One Island 4101/4102 notifications and deletes old channels.
- Onboarding now requires 3/3: notification access + overlay permission + notification source. System notification permission is optional (runtime FGS notification only). The Home island card shows auto standby/displaying/error, clears up when the source/overlay permission is missing, and refuses to show when islandEnabled is off. Diagnostic rows/copy include overlay permission, island state, eligible live activities and optional run-notification permission.
- Fixed a mid-reveal bug found in testing: a second event arriving during the entrance animation cancelled it and froze a semi-transparent pill; pulse now snaps alpha=1 first.
- Added navigation “结束” action to the expanded overlay card.
- versionCode 120 / versionName 1.2.0; workflow asset/release path v1.2.0.

### Verification (v1.2.0)
- 165/165 JVM tests pass (new IslandEligibilityTest 6 + IslandPillGestureTest 7; retired composer tests 10 removed; 162+13−10). Android Lint 0 errors / 29 warnings. assembleDebug success; local APK 1,146,516 bytes; SHA-256 `9B85E3D68C4FBAEE8B5B64F20113E49B0D484FC1B076590A824CAF08947CAFE2`; v2 Android Debug; versionCode 120.
- API 35 emulator: no island while only GENERAL/hidden; background KFC pickup injection → black island with pickup code; tap expands; auto-collapse after ~6s; completion → service stop and island gone; multiple events show count and horizontal swipe switches top activity; MediaSession fixture music appears with artwork and controls; pause callback reached player; old notification channels deleted. Logs and screenshots in `docs/v1.2.0-verification.md`.
- Unverified: Samsung SM-S9480 / One UI 9.5 real device; real third-party app data; frame-by-frame animation comparison. Self-drawn overlay cannot cover status bar/camera cutout and is not the system-native island.

## v1.1.1 — 2026-12-19

### Fix for “permissions on but no One Island notification in the shade”
- **Source selection is now required onboarding step 3/3.** The home badge/source row/notification card show “未选择 / 尚未选择来源 / 去选择” and warn that no notification can arrive until sources are selected. `必选 x / 3`. Clicking “去选择” reaches the Sources page.
- **Ordinary notification mirroring.** Active `GENERAL` events are now posted as regular, non-ongoing, dismissible One Island system notifications on a separate “普通通知” channel (`id=4102`, per-event tag `one_island_general:<eventId>`), with real title/body, source subtext, “关闭”/“打开” actions, and a deleteIntent that dismisses the event. Never promoted as Live Updates; default on; can be turned off under 显示偏好 → 普通通知系统镜像. The source app notification is not cancelled, so duplicates remain visible.
- **Live Update fallback.** If building or posting the promoted ongoing notification throws/rejects on an OEM build, retry as a standard ongoing notification without API 36.1+ builder calls and record diagnostics. Standard path no longer calls `setShortCriticalText` when promotion is not requested.
- **UI clarity.** Notification card states added for “需要通知访问 / 尚未选择来源 / 等待实时活动”; empty-live state explains that only ongoing order/delivery/pickup/navigation enter the live notification and ordinary chats use the mirror; diagnostics and copied diagnostics show general-mirror on/off.
- Version 1.1.1 / versionCode 111. Workflow artifact/release names updated.

### Verification (v1.1.1)
- 162 JVM tests pass; Lint 0 errors / 26 warnings; local APK 1,124,227 bytes, SHA-256 `1B6EC76FD907D7BB8578E4AC381399F762EEC24F0BAF795EDD4843BF50E804F3`.
- API 35 emulator: fresh install shows 2/3 and “尚未选择通知来源”; “去选择” → allow all → adb general notification produces One Island general notification; in the earlier upgrade path the One Island group showed the general mirror Alice + live activity F901 concurrently. General mirror evidence: tag `one_island_general:notif:com.android.shell:0|com.android.shell|2020|bob-v111|2000`, id 4102, channel `one_island_general_notifications`.
- API 37.2 ATD: v1.1.1 still obtains `PROMOTED_ONGOING` for KFC pickup V111, `shortCriticalText=V111`; general mirror Bob also posted.
- Not verified on Samsung SM-S9480 / One UI 9.5; user's v1.1.0 hardware report not yet reproduced via ADB (phone enumerated only as MTP/Modem; no ADB interface).
- See `docs/v1.1.1-verification.md` and `docs/release-notes-v1.1.1.md`.

## v1.1.0 — 2026-12-19

### Presentation pivot: system notifications / Live Updates instead of a persistent overlay
- Removed the overlay package (`IslandOverlayService`, `OverlayRuntime`), `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, overlay launch/stop UI, header overlay spacing, collapse/expand logic and auto-collapse preferences.
- Added a single ongoing system live-activity notification for active order, pickup, delivery and navigation events (`BigTextStyle`, priority-sorted, up to 6 lines, real content only).
- Added Android Live Updates support on API 36.1+/37+: `POST_PROMOTED_NOTIFICATIONS`, `canPostPromotedNotifications()`, `setRequestPromotedOngoing(true)`, `setShortCriticalText`, `setOngoing`, structural validation (`hasPromotableCharacteristics`) and promotion observation (`FLAG_PROMOTED_ONGOING`). Falls back to a standard ongoing notification when unavailable/not allowed.
- Added notification actions: complete/end, dismiss and open source app (when it has a launch intent); actions update the event repository and switch/remove the notification without opening the app.
- Added dismissal handling: swiping the notification records the activity ids and avoids automatic re-posting while the same activities remain; new activities or the in-app “重新显示通知” action restore it.
- Notification channel, permission, disabled-notification, disabled-channel, structural promotion and failure states are surfaced in Home and Diagnostics.
- General chats/alerts are not duplicated as Live Updates; they remain native system notifications and stay available in the in-app feed/history. Music remains owned by the player's media notification/Now Bar; One Island no longer posts a music live update.
- Added an in-app “Now Playing” card with real MediaSession artwork, metadata and only advertised controls; removed overlay-only media controls.
- Fixed delivery semantics so “courier picked up, delivering” (`PICKED_UP` for `DELIVERY`) remains an active delivery: eligible for the live notification, not closed when the source notification is removed, with in-progress TTL/priority. Delivered/cancelled remain terminal.
- New permissions model: only `POST_NOTIFICATIONS` and `POST_PROMOTED_NOTIFICATIONS`; no overlay/foreground-service/network permissions.
- Updated onboarding: notification access, system notifications (runtime), Live Updates (Android 16.1+/17+), battery; no overlay permission.
- Diagnostics and One UI 9.5 troubleshooting updated; internal actions moved to `core/AppActions.kt`.
- Removed legacy overlay screenshots; added API 35 notification-first screenshots.

### Toolchain
- Gradle 8.14.3, AGP 8.13.2, Kotlin 2.2.21, compileSdk 36.1 (minor API 1), targetSdk 36, build-tools 36.0.0; CI uses `platforms;android-36.1`.
- 162 JVM unit tests (12 classes), including new `LiveActivityNotificationComposerTest` and `DeliveryTrackingPolicyTest`.

### Verification
- Local tests/Lint/build passed; 162 tests, 0 lint errors (26 warnings).
- Android 15 (API 35) emulator: UI, standard system notification, real action tap, swipe dismissal/resuppression, reshow, history, sources, diagnostics, real MediaSession controls verified.
- Android 17 (API 37.2) AOSP ATD: `dumpsys notification` confirmed `PROMOTED_ONGOING`; completion action updated the notification; no SystemUI so the visual island/status chip was not observable.
- Still not verified on Samsung SM-S9480 / One UI 9.5 hardware or real KFC/McDonald's/Meituan/Spotify data. Host Google APIs API 36.1+/37.2 emulator images crashed in SurfaceFlinger RegionSampling (`hasReadColorBufferDma`) on this machine.

## v1.0.0 — 2026-12-19

### Architecture and data
- Replaced the order-only task pipeline with a unified `IslandEvent` model for `ORDER`, `DELIVERY`, `PICKUP`, `MUSIC`, `NAVIGATION`, and `GENERAL` events.
- Added pure `EventPolicy` / `EventMerger` rules for prioritisation, forward-only order progress, deduplication, expiry, lifecycle, history pruning, and expired-event revival.
- Added `EventRepository` with complete JSON persistence and automatic one-time migration of v0.3.x `one_island_tasks_v1` order tasks.
- Added persisted, privacy-conscious diagnostics and live listener/overlay runtime state.
- Added source allow-all switch while preserving per-app allowlist and excluding `android` / `com.android.systemui` from allow-all unless explicitly selected.

### Notifications, orders and navigation
- Notification listener now handles real updates/removals, syncs current notifications on connect, handles listener disconnect/rebind, and routes non-order notifications to general events instead of dropping them.
- Added conservative pickup-code extraction, order-number extraction, status synonyms, noisy-text rejection, and delivery/pickup classification.
- Added visible Chinese/English order wording for KFC/McDonald's, Meituan-style delivery, vouchers, Luckin pickup codes, and common status changes.
- Added brand/source recognition for real KFC China (`com.yek.android.kfc.activitys`), McDonald's China (`com.mcdonalds.gma.cn`), Meituan, Ele.me, Luckin, global delivery brands, navigation and music apps.
- Added navigation extraction for visible extras including Google Maps' distance title / road text / ETA subText layout; fallback is honest raw text when fields are absent.
- Notification removal now moves general/navigation to history, keeps unfinished order/pickup cards, and completes terminal orders.

### Media
- Added real `MediaSessionManager`/`MediaController` monitoring using the enabled listener component (no `MEDIA_CONTENT_CONTROL`).
- Displays real title, artist, album, artwork, playback status and only controller-advertised controls.
- Added artwork downscaling/cache, content-signature dedupe, source gating, access-failure fallback to general notifications, and session-removal cleanup.
- Play/pause/next/previous dispatch verified against a real `MediaSession` callback.

### Permissions, overlay and UI
- Added complete permission onboarding: notification access, overlay, Android 13+ POST_NOTIFICATIONS, battery optimisation, and app notification settings, with live status and return-from-settings guidance.
- Added foreground `specialUse` overlay service with safe start/stop, idempotent starts, window failure handling, permission-revocation detection, persistent notification with stop action, and useful diagnostics.
- Rebuilt the app UI with a dark modern design, custom adaptive/monochrome launcher icon, in-app logo, four tabs, source search and switches, history detail/restore/delete, diagnostics with copy/clear and One UI troubleshooting.
- Rebuilt the floating island: compact pill, multi-event expanded cards, pickup-code highlight, music artwork/controls, navigation chips, completion/dismissal/open-source actions, outside-tap collapse, auto-collapse, and header spacing when One Island is foreground.
- Added high-quality vector icon set, custom switch, edge-to-edge insets handling, Android 15+ system bar appearance fix, and keyboard-aware layout.

### Build, tests and CI
- Added Gradle Wrapper (Gradle 8.9), versionCode 100 / versionName 1.0.0.
- Added CI steps for unit tests, Android Lint, debug APK, artifact upload and version-tag GitHub Release publishing.
- Unit tests increased from 18 to 147, covering event merge/dedupe/expiry/history, parser routing, order/navigation/branding, media playback mapping, snapshots and time formatting.
- Android Lint is part of the build; 0 errors (warnings remain for unused resources and draw-time allocations).
- Local debug APK produced and verified with v2 debug signature.

### Compatibility
- minSdk 26, compileSdk/targetSdk 35, AGP 8.7.3, Kotlin 2.0.21.
- No AndroidX/Compose dependency, no `INTERNET` permission, no analytics.
- Verified by JVM tests, local build/Lint and Android 15 API 35 emulator. Not verified on Samsung SM-S9480 / Android 17 / One UI 9 hardware.

## v0.3.8 — legacy preview
- Previous order-only preview with manual source whitelist, parser, task history and basic overlay. See git history before `v1.0.0` for details.
