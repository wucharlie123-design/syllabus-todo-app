# Fixed recurring weekly timetable

Version 0.9.2-weekly-polish (QA code 23) replaces the date-selected weekly view with a fixed weekday timetable. The page shows Monday through Sunday, without day-of-month labels, date range, selected week, previous/next week, or This Week controls. Single events remain available in the calendar and task list.

`planner_features.weekly_schedule` projects active daily/weekly series into one slot per series/weekday, linked to the next real unfinished occurrence. Future-start series are visible without navigating to their starting week. Monthly rules, stopped/expired series, and single events do not become fixed weekly slots. Stored dates and reminder records are not removed or rewritten. Finite ending conditions continue to apply. A slot opens the real occurrence details, where actual dates and recurrence editing remain available.

The UI uses a rounded white timetable, cream time axis, faint grid, restrained weekend/today tint, pastel activity cards with a matching side stripe, aligned weekday labels and a compact slot count. Timed activities keep their true vertical duration and overlapping fixed slots remain side by side. Narrow overlap lanes prioritize the title; normal-width columns show the start/end on separate lines to avoid broken time fragments. Activities without complete times remain in an accessible separate list. Weekday headers stay fixed during vertical scrolling.

Verification uses unit tests for projection, recurrence filtering, completion, deduplication and preservation of real dates, plus the QA visual suite for the seven columns, absence of dates/week controls, original timetable interactions, overlap lanes, and narrow-card captions. Controlled fixtures are removed by the suite; private database snapshots are not committed.

The preview is installed only in `com.group7.eventtodo.qa`; published GitHub v0.9.0-qa is unchanged.
