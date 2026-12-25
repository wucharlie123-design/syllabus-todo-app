# Startup screen and full-width navigation

QA preview: versionCode 22 / 0.9.1-startup. The approved startup design uses a cream background, a vector camera with one 420 ms silent shutter gesture, navy SnaPlan text, and a coral indeterminate loading bar. No slogan or fake percentage is shown. Android 12+ has a padded camera asset for the system splash mask; Android 9–11 use a matching launch-window drawable. The launcher icon is unchanged.

The first Python/SQLite call runs on the existing background executor while the loading view is visible. Home opens after initialization and the short shutter gesture complete. Initialization failure stops the loading indicator and offers Retry. Disposing the loading view cancels animation callbacks. Notification launch intents are handled after home is ready, and the original reminder permission/restore flow resumes there.

Bottom navigation is outside the inset content column so it spans the full width and reaches the bottom. Its cream background matches the page, with a faint divider, five equal-width icon buttons and no elevation. Insets protect system navigation while content retains its horizontal margin. Existing persistent ripple feedback and icon alignment are preserved.

Physical QA validation uses Galaxy A51 / Android 13, package com.group7.eventtodo.qa. The startup suite checks branding, indeterminate loading, one shutter completion, initialization failure/retry presentation and cancellation. The visual suite adds full-width, equal-width, bottom alignment and matching-background checks. The original planner flow suite covers guided creation, review, recurrence, conflicts and deletion. No OCR accuracy claim is made by these UI checks.

```sh
adb shell am instrument -w -e mode startup com.group7.eventtodo.qa.test/com.group7.eventtodo.PlannerDeviceProbe
adb shell am instrument -w -e mode visual com.group7.eventtodo.qa.test/com.group7.eventtodo.PlannerDeviceProbe
adb shell am instrument -w com.group7.eventtodo.qa.test/com.group7.eventtodo.PlannerDeviceProbe
adb shell am instrument -w -e mode cleanup com.group7.eventtodo.qa.test/com.group7.eventtodo.PlannerDeviceProbe
```

The planner suite leaves its own marked sample tasks until cleanup mode runs; cleanup targets only that controlled prefix. Database snapshots used for local verification are private artifacts and must not be committed or packaged.

Distribution: this preview APK has not replaced the published v0.9.0-qa GitHub asset.
