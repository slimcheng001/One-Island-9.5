# Changelog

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
