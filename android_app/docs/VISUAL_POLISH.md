# Visual polish and weekly timetable

The weekly page follows the requested seven-day timetable pattern: fixed weekday/date headers, a left hour axis, and activity blocks placed using their real start/end times. The layout reference is the timetable concept shown on [Unigent's official site](https://www.unigent.tw/); SnaPlan retains its own ivory, navy, and coral style and vector symbols.

Complete timed activities appear in seven columns. Real overlaps receive separate lanes and remain accessible even when a different activity has priority in the month calendar. Hours expand to include early and late activities. Entries without a complete valid time range are listed separately without an invented duration. Tapping a weekday opens a readable list for that date. Recurrences use consistent colors across occurrences and across month/week views.

The repeated press flash came from replacing a navigation button's RippleDrawable while it was still pressed. Selection now only changes the icon state/color; the drawable stays in place. Tapping the already selected tab does not rebuild the page. Calendar/week views are reused and refreshed after data changes. Shared buttons clear native tint/elevation animation and use one feedback layer. Centered actions draw their symbol and caption as a single centered group; left-aligned menu/card actions center both vertically. Field labels, input text, and selected dropdown text share the same inset. Menu height is measured from its content so options are not clipped.

Activity editors and details now use full-screen card layouts. Repetition settings have aligned weekday toggle pills, two time columns, and framed selection fields. Confirmation and save actions remain fixed above the keyboard. Conflict selection and add/settings menus use rounded bottom panels. Native date/time and confirmation dialogs use the shared palette. Query/create/delete semantics and reminder scheduling are unchanged.

Device validation uses the QA package on Galaxy A51 / Android 13. The existing planner suite covers confirmation, guided creation, recurrence, conflicts, deletion/undo and navigation. The additional visual suite checks drawable identity, page reuse, alignment, timetable placement, overlap lanes, unknown times, sticky weekday headers, and keyboard-safe editing. Timetable screenshots use controlled sample activities; the suite removes its own marked tasks and orphaned series after testing. These tests do not measure OCR accuracy.

Run the visual suite with the companion test APK built using `-PqaApp -PplannerUiTest`:

```sh
adb shell am instrument -w -e mode visual com.group7.eventtodo.qa.test/com.group7.eventtodo.PlannerDeviceProbe
```
