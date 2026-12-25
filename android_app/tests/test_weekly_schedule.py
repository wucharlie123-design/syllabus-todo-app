import json
import sqlite3
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'app/src/main/python'))
import mobile_core as core
import planner_features as planner


class FixedWeeklySchedule(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.addCleanup(self.folder.cleanup)
        self.db = str(Path(self.folder.name) / 'events.db')
        core.initialize(self.db)

    def save(self, **changes):
        payload = dict(title='固定活動', date='2027-04-23', start_time='10:00',
                       end_time='11:00', confirmed=True, activity_type='repeat',
                       frequency='weekly', weekdays=[1, 5], ending='count', repeat_count=6)
        payload.update(changes)
        return json.loads(planner.save_event(self.db, json.dumps(payload)))['task_ids']

    def slots(self, today='2027-04-22'):
        return json.loads(core.planner_call(self.db, 'weekly_schedule', today))

    def test_one_slot_per_series_weekday_without_current_week_filter(self):
        ids = self.save(date='2028-04-23')
        slots = self.slots()
        self.assertEqual([s['display_weekday'] for s in slots], [1, 5])
        self.assertEqual(len(slots), 2)
        self.assertTrue(all(s['id'] in ids for s in slots))
        self.assertTrue(all(s['event_date'].startswith('2028') for s in slots))

    def test_single_and_monthly_events_do_not_become_fixed_weekly_slots(self):
        self.save(activity_type='single')
        self.save(frequency='monthly')
        self.assertEqual(self.slots(), [])

    def test_daily_series_has_seven_weekdays_and_no_duplicate_occurrences(self):
        self.save(frequency='daily', repeat_count=20)
        self.assertEqual([s['display_weekday'] for s in self.slots()], list(range(1, 8)))

    def test_expired_and_stopped_series_are_not_displayed(self):
        self.save()
        self.assertEqual(self.slots('2029-01-01'), [])
        with sqlite3.connect(self.db) as conn:
            conn.execute('UPDATE event_series SET stopped=1')
        self.assertEqual(self.slots(), [])

    def test_completed_occurrence_links_to_next_real_unfinished_occurrence(self):
        ids = self.save()
        core.set_completed(self.db, ids[0], 1)
        friday = next(s for s in self.slots() if s['display_weekday'] == 5)
        self.assertNotEqual(friday['id'], ids[0])
        self.assertEqual(friday['event_date'], '2027-04-30')

    def test_different_series_with_same_title_remain_separate(self):
        self.save(weekdays=[5])
        self.save(weekdays=[5], start_time='15:00', end_time='16:00')
        self.assertEqual(len(self.slots()), 2)

    def test_projection_preserves_stored_task_dates_and_values(self):
        self.save()
        with sqlite3.connect(self.db) as conn:
            before = conn.execute('SELECT * FROM tasks ORDER BY id').fetchall()
        self.slots()
        with sqlite3.connect(self.db) as conn:
            after = conn.execute('SELECT * FROM tasks ORDER BY id').fetchall()
        self.assertEqual(before, after)


if __name__ == '__main__':
    unittest.main()
