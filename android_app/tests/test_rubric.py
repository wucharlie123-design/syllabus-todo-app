"""Regression checks for grading-critical parsing and reminder lifecycle."""
import json
import time
import unittest
from test_mobile_core import MobileCoreTests as Fixture, core


class RubricTests(unittest.TestCase):
    setUp = Fixture.setUp
    save = Fixture.save
    task = Fixture.task

    def test_chinese_clock_and_half_hour(self):
        e=json.loads(core.extract_events('社區讀書會\n2026年12月5日\n下午2點半到4點\n地點:活動中心','2026-11-23'))['events'][0]
        self.assertEqual((e['start_time'],e['end_time']),('14:30','16:00'))
    def test_time_suffix_am_pm(self):
        e=json.loads(core.extract_events('AI Workshop\n2026-12-05\n10:00 AM - 12:00 PM\nVenue: Hall A','2026-11-23'))['events'][0]
        self.assertEqual((e['start_time'],e['end_time']),('10:00','12:00'))
    def test_morning_range_ends_at_noon(self):
        self.assertEqual(core._times('上午10:00至12:00'), ['10:00','12:00'])
        self.assertEqual(core._times('10:00 AM - 12:00'), ['10:00','12:00'])
    def test_explicit_midnight_still_supported(self):
        self.assertEqual(core._times('12:00 AM - 1:00 AM'), ['00:00','01:00'])
    def test_clock_after_time_label(self):
        e=json.loads(core.extract_events('攝影講座\n2026-12-05\n時間:14:00-16:00','2026-11-23'))['events'][0]
        self.assertEqual((e['start_time'],e['end_time']),('14:00','16:00'))
    def test_registration_date_not_a_second_attendance_event(self):
        out=json.loads(core.extract_events('攝影講座\n報名截止:2026-12-01 23:59\n活動日期:2026-12-05\n時間:14:00-16:00\n地點:A教室','2026-11-23'))
        self.assertEqual(len(out['events']),1)
        self.assertEqual(out['events'][0]['date'],'2026-12-05')
        self.assertEqual((out['events'][0]['start_time'],out['events'][0]['end_time']),('14:00','16:00'))
        self.assertTrue(any('截止' in n for n in out['events'][0]['notes']))
    def test_parenthesized_weekday_is_recognized(self):
        e=json.loads(core.extract_events('社區聚會\n4月23日(五)','2026-11-23'))['events'][0]
        self.assertEqual(e['date'],'2027-04-23')
    def test_explicit_wrong_weekday_is_flagged_not_changed(self):
        e=json.loads(core.extract_events('社區聚會\n2026年12月5日(日)','2026-11-23'))['events'][0]
        self.assertEqual(e['date'],'2026-12-05')
        self.assertTrue(any('星期不一致' in n for n in e['notes']))
    def test_delivered_notification_id_returned_on_delete(self):
        tid=self.save()[0]
        rid=json.loads(core.schedule_reminder(self.path,tid,int(time.time()*1000)+100000))['reminder_id']
        core.mark_delivered(self.path,rid)
        self.assertEqual(json.loads(core.delete_task(self.path,tid))['cancelled_reminders'],[rid])
    def test_invalid_edit_keeps_original_reminder(self):
        tid=self.save()[0]
        rid=json.loads(core.schedule_reminder(self.path,tid,int(time.time()*1000)+100000))['reminder_id']
        with self.assertRaises(ValueError):
            core.update_task(self.path,tid,json.dumps(dict(self.payload,title='')))
        self.assertIsNotNone(json.loads(core.reminder_for_delivery(self.path,rid)))
    def test_delivered_time_appears_in_task_summary(self):
        tid=self.save()[0]
        at=int(time.time()*1000)+100000
        rid=json.loads(core.schedule_reminder(self.path,tid,at))['reminder_id']
        core.mark_delivered(self.path,rid)
        row=json.loads(core.list_tasks(self.path))[0]
        self.assertEqual(row['last_reminder'],at)
        self.assertIsNone(row['next_reminder'])

# Fixture is imported for helpers only.
del Fixture
