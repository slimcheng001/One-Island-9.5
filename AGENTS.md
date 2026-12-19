# One Island 9.5 — Repository Agent Instructions

## Mission
Build and maintain a genuinely useful Android dynamic-island / notification assistant for Samsung SM-S9480 (Android 17, One UI 9.5 target). Work autonomously through implementation, tests, CI, and a distributable APK. Do not stop at mockups, plans, or status reports when code changes can be made.

**Presentation direction (v1.1.0, user-requested):** One Island must be notification-first, not a persistent overlay. One UI 9.5's notification-driven island/Now Bar is based on Android's system notifications and Live Updates; the app therefore posts system notifications (requesting Android 16 QPR2+/17+ Live Updates for active delivery/pickup/navigation) and does not draw over other apps or keep a foreground overlay window. Do not reintroduce `SYSTEM_ALERT_WINDOW` or an always-on overlay unless the user explicitly asks for it.

## Working rules
- Read the existing project, README, Gradle configuration, app manifest, source, tests, and recent git history before changing architecture.
- Preserve working functionality; prefer small, reviewable changes over unnecessary rewrites.
- Do not ask the user to approve each routine engineering decision. Choose sensible defaults and proceed.
- Never claim a feature is implemented, tested, built, uploaded, or device-verified unless the relevant evidence exists.
- Distinguish clearly between source changes, local tests, CI result, APK artifact availability, emulator verification, and physical Samsung-device verification.
- Do not fabricate notification content, pickup codes, navigation directions, playback state, or test results.
- Protect user privacy: process notification content locally unless a feature explicitly requires network access; do not add analytics or transmit notification text without clear consent.
- Keep secrets, API keys, signing keys, and private credentials out of source control and logs.

## Core product requirements
1. **Real third-party notifications:** use Android's NotificationListenerService properly, handle listener permission state and lifecycle, and provide a clear setup/status screen.
2. **System notifications / Live Updates (no overlay):** present active order, pickup, delivery and navigation activities through a system notification; request promotion to Android Live Updates on Android 16 QPR2+/17+ using the public `POST_PROMOTED_NOTIFICATIONS`, `setRequestPromotedOngoing`, `setShortCriticalText` APIs when the user allows them. Handle denied/revoked notification permission, disabled notifications/channel, promotion permission, dismissed live updates and notification actions. Never require `SYSTEM_ALERT_WINDOW`; do not draw over other apps. Follow Android's Live Update usage criteria (ongoing user-tracked activities only; not chats, ads or quick-access shortcuts) and leave media to the system media notification/Now Bar. General chats/alerts must **never** be promoted as Live Updates; however, v1.1.1 mirrors GENERAL events as ordinary One Island system notifications by default (per-event, separate "普通通知" channel, dismissible, independent toggle) so ordinary notifications are visible without an overlay. This duplicates the source notification; the source app's own notification must never be cancelled or rewritten. If an OEM rejects Live Update promotion, fall back to a standard ongoing notification instead of staying silent. Music stays with the player's own media notification.
3. **Unified event model:** maintain a clean extensible event representation for at least ORDER / DELIVERY / PICKUP, MUSIC, NAVIGATION, and GENERAL_NOTIFICATION. Keep parser logic modular and covered by tests.
4. **Order and pickup information:** preserve useful restaurant/food-delivery notification parsing, including pickup codes and order status when the source notification actually contains them. Never infer or invent missing codes.
5. **Music:** use a permission-respecting MediaSession approach to display actual track, artist, playback state and artwork in the app, with controls only where the active session advertises them. The media notifications and system Now Bar remain owned by the player; do not post a duplicate music Live Update.
6. **Navigation:** display actual navigation details supplied by supported app notifications or other legitimate APIs. Do not promise universal turn-by-turn extraction from every navigation app.
7. **Multiple events:** support simultaneous/recent events with sensible prioritization, lifecycle expiry, and a history view; prevent duplicate or stale cards.
8. **Polished UI:** deliver a cohesive modern Android UI, accessible contrast, responsive layouts, clear permission onboarding, attractive app icon and in-app visuals. Avoid emoji-only or placeholder branding as the final design.
9. **Settings and diagnostics:** include source-app enable/disable controls, listener/notification/Live Updates status, and actionable troubleshooting (including One UI 9.5 notification-driven island behavior). Explain that source filtering can cause an event not to appear.

## Engineering workflow
- Inspect the current branch and existing architecture first; summarize concrete gaps briefly, then implement.
- Use Kotlin and the project's existing Android/Gradle conventions unless there is a documented reason to change.
- Add unit tests for parsers, event merging/deduplication, ordering, expiry, and state restoration. Add instrumentation tests where practical.
- Keep Android permissions and manifest declarations minimal and justified. Follow platform restrictions for Android 13+ notifications and background execution.
- Run the available Gradle test and build tasks. Fix failures caused by your changes; do not hide or skip tests to make CI green.
- Check GitHub Actions and resolve relevant failures. Keep workflows deterministic and avoid committing generated build outputs unless the repository explicitly expects them.
- Build a debug APK for easy installation unless the user has provided a secure release-signing setup: ./gradlew assembleDebug
- Expected output: app/build/outputs/apk/debug/app-debug.apk
- Upload the APK as a GitHub Actions artifact with a useful retention period. Never commit signing credentials.
- Commit meaningful changes with descriptive messages. If repository write access is unavailable, provide patch/files and exact commands rather than claiming a commit.

## Definition of done for each feature
- Implemented in real app code (not just a demo screen).
- Relevant tests added or updated and passing.
- Build succeeds, or a precise blocker is reported.
- User-facing permission/setup path exists when required.
- Limitations and verification level are documented.
- APK artifact is available when the build pipeline supports it.

## Final report format
Report:
- Changes made and affected files
- Commit SHA / branch (only if actually committed)
- Tests and exact build commands/results
- CI run link/status (if checked)
- APK download/artifact link (only if actually produced)
- Remaining gaps
- Verification level: CI/build, emulator, or physical Samsung SM-S9480 (never conflate these)

## Priority order
1. Ensure current project builds and core notification / Live Updates flow works.
2. Fix permission onboarding, service lifecycle, and diagnostics.
3. Implement the unified event model and real order/pickup parsing.
4. Add real music-session display and supported controls.
5. Add navigation notification support with honest scope.
6. Improve UI, icon, settings, event history, accessibility.
7. Expand automated tests, CI artifact publishing, and installation documentation.
