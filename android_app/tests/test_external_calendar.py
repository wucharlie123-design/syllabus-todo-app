import json
import sqlite3
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'app/src/main/python'))
import mobile_core as core
import planner_features as planner
import external_calendar as calendar


class CalendarExport(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.db = str(Path(self.tmp.name) / 'events.db')
        core.initialize(self.db)

    def save(self, **changes):
        data = dict(title='讀書會', date='2027-04-23', start_time='10:00', end_time='11:00',
                    location='A教室', source_text='PRIVATE POSTER SOURCE', confirmed=True)
        data.update(changes)
        return json.loads(planner.save_event(self.db, json.dumps(data)))['task_ids']

    def snapshot(self, **kw):
        return json.loads(calendar.payload(self.db, **kw))

    def render(self, snapshot=None):
        snapshot = snapshot or self.snapshot()
        # Mirror only the native clock boundary: these explicit UTC values are
        # trusted projections, not guesses made from a poster by this renderer.
        for event in snapshot['events']:
            if not event['all_day']:
                event['start_utc'] = '2027-04-23T02:00:00Z'
                event['end_utc'] = None if event['point_event'] else '2027-04-23T03:00:00Z'
        return calendar.render_ics(self.db, json.dumps(snapshot), 'installation-test')

    def test_timed_event_has_stable_uid_and_utc(self):
        task = self.save()[0]
        output = self.render()
        self.assertIn(f'UID:installation-test-task-{task}@snaplan.local\r\n', output)
        self.assertIn('DTSTART:20270423T020000Z\r\n', output)
        self.assertIn('DTEND:20270423T030000Z\r\n', output)
        self.assertEqual(output, self.render())

    def test_all_day_has_exclusive_next_day_and_no_timezone_conversion(self):
        self.save(start_time='', end_time='')
        output = self.render()
        self.assertIn('DTSTART;VALUE=DATE:20270423\r\n', output)
        self.assertIn('DTEND;VALUE=DATE:20270424\r\n', output)

    def test_point_event_does_not_invent_an_end(self):
        self.save(end_time='')
        output = self.render()
        self.assertIn('DTSTART:20270423T020000Z', output)
        self.assertNotIn('\r\nDTEND', output)

    def test_end_only_is_reported_without_removing_live_id(self):
        task = self.save()[0]
        with sqlite3.connect(self.db) as conn:
            conn.execute("UPDATE tasks SET start_time='' WHERE id=?", (task,))
        data = self.snapshot()
        self.assertEqual(data['events'], [])
        self.assertEqual(data['issues'][0]['id'], task)
        self.assertIn(task, data['live_task_ids'])

    def test_unicode_folds_by_utf8_octets_without_splitting_characters(self):
        self.save(title='很長的中文活動名稱' * 35)
        output = self.render()
        self.assertTrue(any(line.startswith(' ') for line in output.split('\r\n')))
        self.assertTrue(all(len(line.encode('utf-8')) <= 75 for line in output.split('\r\n')))
        self.assertIn('SUMMARY:' + '很長的中文活動名稱' * 35, output.replace('\r\n ', ''))

    def test_text_cannot_inject_another_event_or_property(self):
        title = '報名,分享;活動\\說明\nBEGIN:VEVENT\nATTENDEE:mailto:bad@example.com'
        self.save(title=title)
        output = self.render().replace('\r\n ', '')
        self.assertEqual(output.count('\r\nBEGIN:VEVENT\r\n'), 1)
        self.assertNotIn('\r\nATTENDEE:', output)
        self.assertIn('報名\\,分享\\;活動\\\\說明\\nBEGIN:VEVENT', output)

    def test_completed_scope_is_explicit_and_transparent(self):
        task = self.save()[0]
        core.set_completed(self.db, task, 1)
        self.assertEqual(self.snapshot()['events'], [])
        data = self.snapshot(include_completed=1)
        self.assertEqual(len(data['events']), 1)
        self.assertIn('TRANSP:TRANSPARENT', self.render(data))
        self.assertEqual(len(self.snapshot(task_id=task)['events']), 1)

    def test_recurring_occurrences_are_real_rows_not_unbounded_rule(self):
        ids = self.save(activity_type='repeat', frequency='weekly', weekdays=[5], ending='count', repeat_count=3)
        data = self.snapshot()
        self.assertEqual([e['id'] for e in data['events']], ids)
        self.assertEqual(data['recurrence_mode'], 'materialized_occurrences')
        self.assertNotIn('RRULE:', self.render(data))
        planner.delete_event(self.db, ids[1], 'one')
        self.assertNotIn(ids[1], [e['id'] for e in self.snapshot()['events']])

    def test_private_source_not_in_export_payload(self):
        self.save()
        self.assertNotIn('PRIVATE POSTER SOURCE', json.dumps(self.snapshot()))
        self.assertNotIn('PRIVATE POSTER SOURCE', self.render())

    def test_naive_or_reverse_utc_is_rejected(self):
        self.save()
        data = self.snapshot()
        data['events'][0].update(start_utc='2027-04-23T10:00:00', end_utc=None)
        with self.assertRaises(ValueError): calendar.render_ics(self.db, json.dumps(data), 'install')
        data['events'][0].update(start_utc='2027-04-23T10:00:00Z', end_utc='2027-04-23T09:00:00Z')
        with self.assertRaises(ValueError): calendar.render_ics(self.db, json.dumps(data), 'install')

    def test_invalid_control_character_is_reported_before_export(self):
        self.save(title='活動\x00名稱')
        data = self.snapshot()
        self.assertEqual(data['events'], [])
        self.assertIn('控制字元', data['issues'][0]['message'])

    def test_historical_all_day_year_keeps_four_digits(self):
        self.save(date='0001-01-01', start_time='', end_time='')
        self.assertIn('DTSTART;VALUE=DATE:00010101', self.render())

    def test_invalid_namespace_and_empty_snapshot_rejected(self):
        with self.assertRaises(ValueError): calendar.render_ics(self.db, '{"events":[]}', 'bad\r\nUID:inject')
        with self.assertRaises(ValueError): calendar.render_ics(self.db, '{"events":[]}', 'install')

    def test_links_survive_task_deletion_until_confirmed_sync(self):
        task = self.save()[0]
        item = dict(task_id=task, calendar_id=3, event_id=900, fingerprint='a' * 64)
        calendar.remember(self.db, json.dumps(item))
        self.assertEqual(len(json.loads(calendar.links(self.db))), 1)
        core.delete_task(self.db, task)
        self.assertEqual(len(json.loads(calendar.links(self.db))), 1)
        calendar.forget(self.db, task)
        self.assertEqual(json.loads(calendar.links(self.db)), [])

    def test_disconnect_does_not_delete_tasks_or_reminders(self):
        task = self.save()[0]
        calendar.remember(self.db, json.dumps(dict(task_id=task, calendar_id=3, event_id=900, fingerprint='a' * 64)))
        with sqlite3.connect(self.db) as conn: before = conn.execute('SELECT * FROM tasks').fetchall()
        calendar.disconnect(self.db)
        with sqlite3.connect(self.db) as conn: after = conn.execute('SELECT * FROM tasks').fetchall()
        self.assertEqual(before, after)
        self.assertEqual(json.loads(calendar.links(self.db)), [])

    def test_render_and_linking_do_not_edit_source_task(self):
        task = self.save()[0]
        with sqlite3.connect(self.db) as conn: before = conn.execute('SELECT * FROM tasks').fetchall()
        self.render()
        calendar.remember(self.db, json.dumps(dict(task_id=task, calendar_id=3, event_id=900, fingerprint='a' * 64)))
        with sqlite3.connect(self.db) as conn: after = conn.execute('SELECT * FROM tasks').fetchall()
        self.assertEqual(before, after)


if __name__ == '__main__':
    unittest.main()
