# One Island 9.5 — Next Implementation Sprint

> **Status update — v1.2.0 (2026-12-19):** User chose option C after the notification/Live Update route could not be confirmed on their Samsung, and asked to adapt an open-source dynamic-island project's logic and animation toward One UI 9.5. The app is now a **transient self-drawn overlay island** (Mohnish Island MIT motion/gesture adaptation): only live activities, no ordinary notification mirroring or system Live Updates, and no idle pill when nothing is active. See [v1.2.0 verification](docs/v1.2.0-verification.md). Earlier banners below are historical.

> **Status update — v1.1.1 (2026-12-19):** User reported “权限已开，但通知栏没有 One Island 通知”. v1.1.1 makes notification-source selection a required step (x/3), adds **ordinary notification mirroring** (default on, never promoted), and adds Live Update failure fallback to a standard ongoing notification. See [v1.1.1 verification](docs/v1.1.1-verification.md) and [release notes](docs/release-notes-v1.1.1.md). The Samsung real-device root cause is still unconfirmed (ADB interface never appeared; phone only visible via MTP).
>
> **Status update — v1.1.0 (2026-12-19):** Following user feedback, the app is now **notification-first**: the overlay approach from v1.0.0 has been removed. One Island posts a system live-activity notification and requests Android Live Updates (API 36.1+/37+). See [README](README.md), [the v1.1.0 verification report](docs/v1.1.0-verification.md) and [CHANGELOG](CHANGELOG.md). The v1.0.0 sprint below was completed; overlay-specific items are superseded by the Live Updates direction. Remaining work is Samsung SM-S9480 / One UI 9.5 real-device validation, release signing and real third-party app verification.
>
> **Previous status — v1.0.0 (2026-12-19):** All four sprint sections below were implemented and locally tested in v1.0.0. The v1.0.0 overlay verification report is kept at [docs/v1.0.0-verification.md](docs/v1.0.0-verification.md) for history. The original sprint text is kept below for traceability.

Use this as the immediate execution plan after reading `/AGENTS.md`. Work directly in the repository, not merely by producing a plan. Inspect current code first and adapt file names to the existing architecture.

## Sprint 1 — Make the existing core reliable (highest priority)

### A. Permission and startup flow
- On the home screen, show separate live states for notification access and overlay permission, with buttons opening the correct Android settings screens.
- When returning from settings, refresh permission state and guide the user to the next required step. Do not silently assume permission was granted.
- Make overlay start/stop actions idempotent; prevent duplicate windows or service instances.
- Handle permission revocation and `WindowManager.addView` / update / remove failures with visible diagnostics and safe cleanup.
- Explain that notification access is user-granted and that selected source apps must be enabled in app settings.

### B. Notification intake
- Audit `IslandNotificationListener` and its manifest declaration against Android's `NotificationListenerService` requirements.
- Do not drop every non-order notification. Create a safe general notification event path, while preserving order-specific parsing.
- Use notification key/package/time to deduplicate updates and removals; avoid showing old or repeated cards.
- Filter only when the user explicitly disabled a source, or when a documented rule rejects an event. Add tests for each filter.

### C. Event architecture and UI
- Introduce or extend a sealed/event model with `ORDER`, `DELIVERY`, `PICKUP`, `MUSIC`, `NAVIGATION`, `GENERAL`.
- Ensure event title, body, source app, timestamp, status, optional code, and stable identity are represented without fake defaults.
- Display several active events in a well-designed compact island and expanded card list. Add expiry, dismissal, and history behavior.
- Improve visual hierarchy, spacing, typography, app branding and launcher icon; test both compact and expanded states.

## Sprint 2 — Real media information
- From the enabled notification listener, use `MediaSessionManager.getActiveSessions(ComponentName)` to access active media controllers; do not request privileged `MEDIA_CONTENT_CONTROL` unnecessarily.
- Read real `MediaMetadata` and `PlaybackState`; handle missing artwork/title/artist and stopped sessions.
- Observe session changes and update the UI/repository without polling aggressively.
- Add play/pause/next/previous only when the controller advertises the action and safely supports it.
- Add parser/model tests and document which media apps were actually verified.

## Sprint 3 — Navigation and delivery signals
- Identify notification patterns from popular navigation and delivery apps without hardcoding fabricated examples as live events.
- Parse only text actually present in notification fields; keep source-specific parsers separate and tolerant of localization/format changes.
- For navigation, show destination/next instruction/distance only when the source provides them. If the app only emits a generic ongoing notification, show that honestly.
- Keep pickup code parsing conservative; test false positives and ensure no unrelated numeric string is presented as a pickup code.

## Sprint 4 — Quality gate and APK
- Add tests for parser classification, empty/hidden notification fields, dedupe, event ordering, expiry, persistence, and permission-state UI.
- Run the repository's actual Gradle test and assemble tasks; fix failures rather than bypassing them.
- Verify GitHub Actions and add/update a workflow that builds a debug APK and uploads `app/build/outputs/apk/debug/app-debug.apk` as an artifact.
- Provide installation instructions and a concise changelog. Report CI/build verification separately from physical Samsung testing.

## Required completion report
For each sprint, include changed files, commit SHA, tests/build command and result, CI link, APK artifact link if available, and remaining limitations. Never claim Samsung SM-S9480 testing unless it was actually performed on that device.

## Official Android references
- Notification listener service: https://developer.android.com/reference/android/service/notification/NotificationListenerService
- Media session manager: https://developer.android.com/reference/android/media/session/MediaSessionManager
