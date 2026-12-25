# Activity review cards

The activity confirmation screen now uses a full-screen, ivory page with a custom back toolbar, source thumbnail when available, and a rounded white activity card. The card shows the activity type, target calendar, date with weekday, time, location, and reminder guidance. Each editable information row has a pencil shortcut to the corresponding field in the existing editor. Repeated activities retain a separate rule summary and editing entry.

Skip and confirmation actions stay at the bottom while the body scrolls. Inferred-year warnings and recognition notes remain visible in the body. Manual and assistant drafts use a compact source status without an image placeholder. The existing validation, confirmation-before-save, category selection, recurrence, and conflict priority behavior is retained. Editors and conflict dialogs continue to use their existing presentation.

Validation on Galaxy A51 / Android 13:

- The existing 23 planner navigation and data-flow checks passed.
- 12 focused checks passed for full-width review, source preview, original-image action, field editing, preserved date/time, draft-only editing, cancel behavior, and fixed actions with long notes.
- The preview test uses a provided fixture poster and explicit test data. It does not run OCR or save the preview to the task list; these checks do not measure recognition accuracy.
- Production app installation is unchanged. Only `com.group7.eventtodo.qa` is updated.

The focused test runner is enabled with `-PreviewUiTest`; run the resulting companion APK with `adb shell am instrument -w com.group7.eventtodo.qa.test/com.group7.eventtodo.ReviewDeviceProbe`.
