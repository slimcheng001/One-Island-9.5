# One Island 9.5

Samsung Android notification-driven dynamic island assistant.

## Target device
- Samsung SM-S9480
- Target platform: Android 17 / One UI 9

## Core goal
Display real third-party notification and order/task information in a compact floating island UI, including pickup codes and status updates where the source app publishes them in notifications. This is not a visual-only mockup.

## Implemented in the current development preview
- Notification listener with app-source opt-in whitelist
- Extract notification title, text, and expanded text
- Chinese/English order signal, pickup-code, and status parsing
- Task persistence and update merging
- Basic brand/source labeling for supported apps
- Floating island overlay, expandable active-task list, and per-task complete/dismiss actions
- In-app task history list with restore and permanent delete actions\n- Home-screen notification/overlay permission status and task counts\n- Parser regression tests and GitHub Actions build/test pipeline

## Build status
Latest main commit: `917277678543da1f5ebad1cdba5128ab769df912`

GitHub Actions completed successfully: unit tests passed, debug APK assembled, and APK/test reports uploaded as workflow artifacts.

- [Latest successful v0.3.8 build and APK artifact](https://github.com/slimcheng001/One-Island-9.5/actions/runs/50437805575)
- [All build runs](https://github.com/slimcheng001/One-Island-9.5/actions)

The current APK is a **debug development preview**, not a signed production release. Workflow artifacts expire after a limited retention period; use the latest successful Actions run to download.

## Install and first-run setup
1. Download the `One-Island-9.5-debug-apk` artifact ZIP from the successful Actions run and extract the APK.
2. Install the APK on the target Android phone. If Android blocks installation, allow install-from-this-source for the browser/file manager used to open the APK, then retry.
3. Open One Island and tap **授权通知访问**. In Android notification-access settings, enable One Island.
4. Tap **授权悬浮窗** and grant display-over-other-apps permission.
5. In **通知来源白名单**, enable only the apps whose notifications you want One Island to process.
6. Tap **启动灵动岛悬浮窗**.
7. Place a test order or trigger a test notification from a whitelisted app. Expand the island to inspect its task card, status, and any extracted pickup code.

If no task appears, check that the source app is enabled in the whitelist, that its notification is actually delivered, and that One Island has notification access. Refresh the source-app list if an app is missing.

## Important limitations
- Android notification access only exposes information posted in notifications. It cannot read private in-app order screens or hidden API state.
- Some apps do not include pickup codes/order IDs in notification text; extraction cannot show data that the source notification never provides.
- Status parsing is heuristic and supports common Chinese/English wording. Real-world app notification formats need device testing and additional parser rules.
- Current build has not yet been verified on the target Samsung device; OEM background restrictions, overlay positioning, and notification formats may need adjustments.
- The current APK is a debug build. A release signing configuration and production packaging are future work.

## Next development priorities
1. Verify notification and overlay behavior on the SM-S9480 / Android 17 / One UI 9.
2. Expand source-specific notification parsers and brand icons/visual presentation.
3. Improve notification update identity and status rollback protection.
4. Add a task history screen and clearer permission/diagnostic status in the app.
5. Create a signed release APK after real-device testing.
