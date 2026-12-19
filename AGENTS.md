# One Island 9.5 — Repository Agent Instructions

## Mission
Build and maintain a genuinely useful Android dynamic-island / notification assistant for Samsung SM-S9480 (Android 17, One UI 9.5 target). Work autonomously through implementation, tests, CI, and a distributable APK. Do not stop at mockups, plans, or status reports when code changes can be made.

**Presentation direction (v1.2.0, user chose option C):** One Island is a **self-drawn, transient dynamic island**, not a system notification/Live Update publisher. After the v1.1.x notification-first attempts were not confirmed on the user's Samsung, the user explicitly asked to use an open-source dynamic-island project's logic/animation and adapt it toward One UI 9.5. The app now draws a temporary black capsule over other apps via `SYSTEM_ALERT_WINDOW` **only while** an island-worthy activity exists and hides it completely (service + foreground notification stopped) when none exists. Do not reintroduce One Island system notifications / Live Updates / general-notification mirroring; ordinary chats stay as source-app notifications and never enter the island. Reference/motion attribution: Mohnish Island (MIT), see THIRD_PARTY_NOTICES.md.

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
2. **Transient self-drawn island (user-requested option C):** present active order, pickup, delivery, navigation and real MediaSession music through a temporary top-centre overlay (native views in `overlay/IslandOverlayService`) that appears automatically only when at least one island-worthy event exists. Leave no empty pill, foreground service, or run notification when idle. The overlay requires `SYSTEM_ALERT_WINDOW`, and the foreground service requires a low-importance `one_island_overlay_runtime` notification only while the island is shown; `POST_NOTIFICATIONS` is optional. Do NOT post One Island Live Updates or system notifications, do NOT mirror ordinary chats, and never cancel source notifications. GENERAL events never enter the island. Order/delivery truthfulness: delivered/cancelled/picked-up pickup ends; a delivery picked up by the courier is still ongoing. Motion and gesture logic should follow the MIT-attributed Mohnish Island springs/22% swipe threshold/scale entries, restyled toward One UI 9.5. The overlay cannot cover the system status bar/camera cutout and is not the system-native island; state this honestly.
3. **Unified event model:** maintain a clean extensible event representation for at least ORDER / DELIVERY / PICKUP, MUSIC, NAVIGATION, and GENERAL_NOTIFICATION. Keep parser logic modular and covered by tests.
4. **Order and pickup information:** preserve useful restaurant/food-delivery notification parsing, including pickup codes and order status when the source notification actually contains them. Never infer or invent missing codes.
5. **Music:** use a permission-respecting MediaSession approach to display actual track, artist, playback state and artwork in the app **and in the island's music card**, with controls only where the active session advertises them. The player's own media notification / system Now Bar remain untouched; the self-drawn island may coexist with them (document the duplication). Music is island-eligible only while the media session exists and the media preference is enabled. Never invent metadata or controls.
6. **Navigation:** display actual navigation details supplied by supported app notifications or other legitimate APIs. Do not promise universal turn-by-turn extraction from every navigation app.
7. **Multiple events:** support simultaneous/recent events with sensible prioritization, lifecycle expiry, and a history view; prevent duplicate or stale cards.
8. **Polished UI:** deliver a cohesive modern Android UI, accessible contrast, responsive layouts, clear permission onboarding, attractive app icon and in-app visuals. Avoid emoji-only or placeholder branding as the final design.
9. **Settings and diagnostics:** include source-app enable/disable controls, notification-listener / overlay-permission / island-runtime status, and actionable troubleshooting (including the difference between this self-drawn island and Samsung's system-native island). Explain that source filtering, an empty source allowlist, or a revoked overlay permission can cause an event not to appear.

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
1. Ensure the project builds and the transient self-drawn island flow (real notification → eligible event → overlay → expand/swipe/hide) works.
2. Fix permission onboarding, service lifecycle, and diagnostics.
3. Implement the unified event model and real order/pickup parsing.
4. Add real music-session display and supported controls.
5. Add navigation notification support with honest scope.
6. Improve UI, icon, settings, event history, accessibility.
7. Expand automated tests, CI artifact publishing, and installation documentation.
