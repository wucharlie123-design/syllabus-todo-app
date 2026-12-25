# Media exits, reminder timing and first-install notifications

QA preview: versionCode 24, versionName 0.9.3-media-reminders. No database schema changes.

Image import uses AndroidX PickVisualMedia, falling back to the system document picker when necessary. Cancelling returns to the original app page. Crop and original-image previews use a full-screen page with a fixed explicit Exit and sticky footer; the image shrinks instead of pushing controls off screen. Media results arriving during startup are deferred until home is ready.

Camera capture now uses an internal, non-exported CameraX activity with an always-available Exit, a permission button, preview, camera switching and capture. Camera access is requested only when the user taps Allow Camera. Captures remain in the app cache, return through the existing FileProvider and then enter the crop/review flow. Camera cancellation creates no task. The activity releases its camera on destruction and discards late captures after exit.

Reminder selection no longer requires granting notifications before viewing options. Presets cover event start, 10/15/30 minutes, 1/2 hours, 1/2 days and 1 week ahead; past options are omitted. Custom lead time accepts minutes, hours or calendar days (up to 365 days), previews the actual notification time and validates before confirmation. A missing event time requires explicitly selecting a reminder anchor; no event start time is silently inserted. Absolute date/time reminders are editable on one card page. Both custom forms use fixed safe-area actions and keyboard-aware insets. Scheduling still requires confirmation and notification permission, with existing exact/inexact alarm handling.

First-install notification onboarding appears once when notifications are disabled. Enable opens the Android permission request; Later dismisses without requesting permission. Existing upgrades and already-enabled notifications are not interrupted. The stored marker prevents repeat prompts. After a non-retryable runtime denial, the settings action opens Android notification settings instead of repeatedly issuing a blocked request.

Validation is QA-only. The media/reminder instrumentation uses a generated blank crop image, cancelled native photo selection, cancelled camera entry, reminder calculations and confirmations without scheduling, and isolated onboarding UI callbacks. No user photos are selected or captured, no OS permission is granted automatically, and no real reminder is created by this suite. Physical JPEG capture after the user's camera grant and a completely fresh installation remain separate manual acceptance scenarios. Existing startup and visual suites can be rerun for regression checks.

```sh
adb shell am instrument -w -e mode media com.group7.eventtodo.qa.test/com.group7.eventtodo.PlannerDeviceProbe
```

Platform references: [Photo picker](https://developer.android.com/training/data-storage/shared/photo-picker), [CameraX preview](https://developer.android.com/media/camera/camerax/preview), [notification permission](https://developer.android.com/develop/ui/compose/notifications/notification-permission).

The public v0.9.0-qa download is unchanged; this is a local QA preview.
