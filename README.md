# One Island 9.5

Samsung Android dynamic-island notification assistant.

## Target device
- Samsung SM-S9480
- Android 17 / One UI 9

## Core goal
Show real third-party notifications and ongoing task information in a compact floating island UI. Examples include food-order status updates and pickup codes received through app notifications. This is not intended to be a purely visual mockup.

## Current baseline
The initial source baseline is **v0.3.1**. It includes notification listener parsing, order/pickup-code extraction, task merging and persistence, brand/source recognition, floating overlay controls, filtering, and notification tap-through behavior.

> Limitation: Android's notification access only exposes content published in notifications. It cannot read private in-app order screens or guarantee deep-link behavior for every third-party app.

## Next development target: v0.3.2
- Mark an individual task complete/closed while preserving history
- Dismiss/delete individual tasks
- Separate active and historical tasks
- Sort by most recently updated
- Preserve pickup codes and order details across notification updates
- Prevent duplicate or delayed notifications from rolling status backward
- Add status-transition regression tests

## Build and device verification
Build and install validation must be performed with Android SDK/Gradle on a compatible development environment and then tested on the target Samsung device. Core logic smoke tests alone do not prove a full APK build or real-device behavior.

## Project status
Repository initialized. Source integration and v0.3.2 implementation are the next steps.
