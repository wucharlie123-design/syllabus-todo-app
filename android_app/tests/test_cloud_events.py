import json
from pathlib import Path
import sys
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'app/src/main/python'))
import cloud_events


class CloudEventsTests(unittest.TestCase):
    def event(self, **values):
        return dict(title='讀書會', date_text='2026年12月20日', start_time='14:00',
                    end_time='16:00', location='A教室', recurrence_text=None, **values)

    def parse(self, items):
        return json.loads(cloud_events.normalize_cloud_events(json.dumps({'events': items}), '2026-12-17'))

    def test_model_fields_are_review_only_and_not_saved(self):
        row=self.parse([self.event()])['events'][0]
        self.assertEqual((row['title'],row['date'],row['location']),('讀書會','2026-12-20','A教室'))
        self.assertTrue(row['needs_review'])
        self.assertNotIn('confirmed',row)
        self.assertFalse(any('未找到可確認的地點' in n for n in row['notes']))

    def test_two_events_keep_own_time_and_location(self):
        second=dict(self.event(),title='音樂會',date_text='2026年12月21日',start_time='09:00',end_time='11:00',location='B教室')
        rows=self.parse([self.event(),second])['events']
        self.assertEqual([(r['start_time'],r['location']) for r in rows],[('14:00','A教室'),('09:00','B教室')])

    def test_absent_year_is_inferred_by_python_and_flagged(self):
        row=self.parse([dict(self.event(),date_text='4月23日（星期五）')])['events'][0]
        self.assertEqual(row['date'],'2027-04-23')
        self.assertTrue(row['year_inferred'])

    def test_missing_date_stays_blank(self):
        row=self.parse([dict(self.event(),date_text=None)])['events'][0]
        self.assertEqual(row['date'],'')
        self.assertFalse(row['year_inferred'])

    def test_roc_range_and_explicit_recurrence(self):
        row=self.parse([dict(self.event(),date_text='民國101年7月12日-7月31日',recurrence_text='每週一到週五')])['events'][0]
        self.assertEqual((row['date'],row['end_date'],row['weekdays']),('2012-07-12','2012-07-31','1,2,3,4,5'))

    def test_title_and_location_cannot_supply_missing_date(self):
        row=self.parse([dict(self.event(),title='2026年12月20日的照片',location='地址2026-12-21',date_text=None)])['events'][0]
        self.assertEqual(row['date'],'')

    def test_invalid_time_is_blank_with_review_note(self):
        row=self.parse([dict(self.event(),start_time='25:99')])['events'][0]
        self.assertEqual(row['start_time'],'')
        self.assertTrue(any('時間格式' in n for n in row['notes']))

    def test_empty_image_may_return_no_events(self):
        self.assertEqual(self.parse([])['events'],[])

    def test_missing_fields_or_extra_fields_are_rejected(self):
        for item in ({'title':'活動'},dict(self.event(),confirmed=True),dict(self.event(),title=123)):
            with self.subTest(item=item),self.assertRaises(ValueError):self.parse([item])

    def test_ambiguous_multi_dates_in_one_event_rejected(self):
        with self.assertRaises(ValueError):self.parse([dict(self.event(),date_text='2026-12-20 與 2026-12-21')])

    def test_truncated_json_rejected(self):
        with self.assertRaises(ValueError):cloud_events.normalize_cloud_events('{"events":[','2026-12-17')


if __name__=='__main__':unittest.main()
