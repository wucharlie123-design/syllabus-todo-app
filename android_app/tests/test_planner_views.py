"""Portable view-model acceptance, including calendar and overlap invariants."""
import copy
import json
import random
import sys
import unittest
from datetime import date, timedelta
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]/'app/src/main/python'))
import planner_views as p


def task(identifier=1, day='2027-04-23', start='10:00', end='11:00', **extra):
    value = dict(id=identifier, title='讀書會', event_date=day, start_time=start,
                 end_time=end, completed=0, location='圖書館', hidden_by=None,
                 category='課業', series_id=None, display_weekday=5)
    value.update(extra)
    return value


class DraftReview(unittest.TestCase):
    def test_normalization_does_not_mutate_raw_recognition(self):
        seed = {'event_date':'2027-04-23', 'notes':['需核對'],
                'recurrence':{'frequency':'weekly', 'weekdays':[1,5], 'ending':'count', 'count':8}}
        before = copy.deepcopy(seed)
        value = p.normalize_draft(seed, '工作')
        value['weekdays'].append(7)
        value['notes'].append('由使用者修改')
        self.assertEqual(seed, before)
        self.assertEqual(value['date'], '2027-04-23')
        self.assertEqual(value['category'], '工作')
        self.assertEqual(value['activity_type'], 'repeat')
        self.assertEqual(value['repeat_count'], 8)

    def test_single_defaults_do_not_invent_date_or_clock(self):
        value = p.normalize_draft({'title':'尚無日期'})
        self.assertEqual(value['date'], '')
        self.assertEqual(value['activity_type'], 'single')
        self.assertNotIn('start_time', value)
        self.assertNotIn('end_time', value)
        self.assertEqual(value['repeat_until'], '')

    def test_explicit_single_type_survives_stale_rule(self):
        value = p.normalize_draft({'activity_type':'single', 'recurrence':{'frequency':'daily'}})
        self.assertEqual(value['activity_type'], 'single')
        self.assertEqual(p.recurrence_summary(value), '單次活動')

    def test_existing_date_category_and_unknown_metadata_are_preserved(self):
        seed = {'date':'2027-05-01', 'event_date':'2027-04-23', 'category':'自訂',
                '_progress':'2 / 3', 'year_inferred':True, 'needs_review':True}
        value = p.normalize_draft(seed, '課業')
        self.assertEqual(value['date'], seed['date'])
        self.assertEqual(value['category'], '自訂')
        self.assertEqual(value['_progress'], '2 / 3')
        self.assertTrue(value['year_inferred'])
        self.assertTrue(value['needs_review'])

    def test_blank_category_falls_back_to_user_choice(self):
        self.assertEqual(p.normalize_draft({'category':' '}, '工作')['category'], '工作')
        self.assertEqual(p.normalize_draft({'category':None}, '')['category'], '個人活動')

    def test_until_uses_explicit_end_without_changing_single_range(self):
        seed = {'date':'2027-04-23', 'end_date':'2027-05-01', 'activity_type':'single'}
        value = p.normalize_draft(seed)
        self.assertEqual(value['repeat_until'], '2027-05-01')
        self.assertEqual(value['end_date'], seed['end_date'])
        self.assertEqual(value['activity_type'], 'single')

    def test_weekday_lists_and_legacy_csv_have_same_summary(self):
        base = dict(activity_type='repeat', frequency='weekly', ending='never')
        expected = '每週一、五、日 · 持續重複'
        self.assertEqual(p.recurrence_summary(dict(base, weekdays=[7,1,5,1])), expected)
        self.assertEqual(p.recurrence_summary(dict(base, weekdays='7,1, 5,1')), expected)

    def test_malformed_weekdays_do_not_crash_review(self):
        self.assertEqual(p.weekdays({'weekdays':'0,8,-1,x,,2, 7'}), [2,7])
        self.assertEqual(p.weekdays({'weekdays':None}), [])
        self.assertEqual(p.weekdays({'weekdays':[None,{},'bad',3]}), [3])

    def test_daily_monthly_and_until_summaries(self):
        self.assertEqual(p.recurrence_summary(dict(activity_type='repeat', frequency='daily', ending='count', repeat_count=3)), '每天 · 共3次')
        self.assertEqual(p.recurrence_summary(dict(activity_type='repeat', frequency='monthly', ending='until', repeat_until='2027-12-31')), '每月（月底自動調整） · 至2027-12-31')
        self.assertEqual(p.recurrence_summary(dict(activity_type='repeat', weekdays=[2], ending='until')), '每週二 · 至待設定')

    def test_json_boundary_returns_real_strings_and_rejects_unknown_method(self):
        text = p.call('recurrence_summary', json.dumps({'activity_type':'single'}))
        self.assertEqual(json.loads(text), '單次活動')
        with self.assertRaises(ValueError):
            p.call('delete_everything', '{}')


class AgendaCards(unittest.TestCase):
    def test_order_sections_today_future_past_then_completed(self):
        rows = [task(1,'2027-04-22'), task(2,'2027-04-20'), task(3,'2027-04-25'),
                task(4,'2027-04-23'), task(5,'2027-04-24'), task(6,'2027-01-01',completed=1)]
        value = p.agenda(rows, 0, '2027-04-23')
        self.assertEqual([x['id'] for x in value['rows']], [4,5,3,1,2,6])
        self.assertEqual([x['_section'] for x in value['rows']], [0,1,1,2,2,3])
        self.assertEqual((value['total'],value['completed'],value['pending']), (6,1,5))
        self.assertNotIn('_section', rows[0])

    def test_filters_preserve_totals_and_do_not_mark_anything_completed(self):
        rows = [task(1), task(2,completed=1)]
        for mode, ids in [(0,[1,2]),(1,[1]),(2,[2])]:
            with self.subTest(mode=mode):
                value = p.agenda(rows, mode, '2027-04-23')
                self.assertEqual([x['id'] for x in value['rows']], ids)
                self.assertEqual(value['total'], 2)
                self.assertEqual(value['pending'], 1)
        self.assertEqual(rows[0]['completed'], 0)

    def test_empty_filter_and_invalid_filter(self):
        self.assertEqual(p.agenda([],2,'2027-04-23')['rows'], [])
        with self.assertRaises(ValueError):
            p.agenda([],3,'2027-04-23')

    def test_same_day_clock_order_and_stable_ties(self):
        rows = [task(3,start='13:00'),task(2,start='08:00'),task(1,start='08:00')]
        self.assertEqual([t['id'] for t in p.agenda(rows,0,'2027-04-23')['rows']], [2,1,3])

    def test_relative_labels_keep_weekday(self):
        self.assertEqual(p.friendly_date('2027-04-23','2027-04-23'), '今天（週五）')
        self.assertEqual(p.friendly_date('2027-04-24','2027-04-23'), '明天（週六）')
        self.assertEqual(p.friendly_date('2027-05-01','2027-04-23'), '5/1（週六）')
        self.assertEqual(p.friendly_date('2028-01-01','2027-04-23'), '2028/1/1（週六）')

    def test_preview_is_explicit_instead_of_relative(self):
        self.assertEqual(p.preview_date('2027-04-23'), '2027年4月23日 星期五')
        self.assertEqual(p.preview_date(''), '日期待確認')
        self.assertEqual(p.preview_date('not-a-date'), 'not-a-date')
        self.assertEqual(p.friendly_date('not-a-date','2027-04-23'), 'not-a-date')

    def test_date_rollover_uses_caller_reference(self):
        self.assertEqual(p.friendly_date('2028-01-01','2027-12-31'), '明天（週六）')
        self.assertEqual(p.friendly_date('2028-02-29','2028-02-28'), '明天（週二）')

    def test_card_reports_unknown_time_without_inserting_one(self):
        value = p.card_text(task(start=None,end=None,location=None), '2027-04-23')
        self.assertEqual(value['date'], '今天（週五） · 時間未指定')
        self.assertEqual(value['location'], '地點未填')
        self.assertEqual(value['category'], '課業 · 單次活動')

    def test_card_preserves_repeat_hidden_and_partial_clock(self):
        value = p.card_text(task(start='10:00',end=None,series_id='series',hidden_by=9), '2027-04-23')
        self.assertEqual(value['time'], '10:00')
        self.assertEqual(value['date'], '今天（週五）  10:00')
        self.assertEqual(value['category'], '課業 · 重複活動 · 月曆已收起')


class MonthCells(unittest.TestCase):
    def test_monday_first_with_cross_month_dates(self):
        value = p.month_grid([],2027,4)
        self.assertEqual(len(value['weeks']), 5)
        self.assertEqual(value['weeks'][0][0]['date'], '2027-03-29')
        self.assertEqual(value['weeks'][-1][-1]['date'], '2027-05-02')
        self.assertFalse(value['weeks'][0][0]['in_month'])
        self.assertTrue(value['weeks'][0][3]['in_month'])

    def test_months_need_four_five_or_six_rows(self):
        for year,month,rows in [(2021,2,4),(2027,4,5),(2026,8,6)]:
            with self.subTest(year=year,month=month):
                self.assertEqual(len(p.month_grid([],year,month)['weeks']), rows)

    def test_leap_day_and_all_366_days_are_representable(self):
        for month in range(1,13):
            value = p.month_grid([],2028,month)
            visible = [c['date'] for week in value['weeks'] for c in week if c['in_month']]
            self.assertEqual(len(visible), len(set(visible)))
            self.assertEqual(len(visible), __import__('calendar').monthrange(2028,month)[1])
        cells = [c for w in p.month_grid([],2028,2)['weeks'] for c in w]
        self.assertIn('2028-02-29',[c['date'] for c in cells])

    def test_every_visible_task_is_present_not_truncated(self):
        rows = [task(i,start=f'{i:02d}:00',end=f'{i:02d}:30') for i in range(1,23)]
        value = p.month_grid(rows,2027,4)
        cell = next(c for w in value['weeks'] for c in w if c['date']=='2027-04-23')
        self.assertEqual(len(cell['tasks']),22)
        self.assertEqual([t['id'] for t in cell['tasks']],list(range(1,23)))
        self.assertNotIn('_chip',rows[0])

    def test_priority_hides_only_blocked_copies_in_month(self):
        rows = [task(1,is_priority=True,conflicts=[{'id':2},{'id':3}]),task(2,hidden_by=1),task(3,hidden_by=1)]
        cell = next(c for w in p.month_grid(rows,2027,4)['weeks'] for c in w if c['date']=='2027-04-23')
        self.assertEqual([t['id'] for t in cell['tasks']],[1])
        self.assertEqual(cell['tasks'][0]['_chip'],'10:00\n優先 · 讀書會\n另有2項撞期')
        self.assertEqual(len(p.agenda(rows,0,'2027-04-23')['rows']),3)

    def test_completed_and_untimed_chips_have_clear_accessibility(self):
        cell = next(c for w in p.month_grid([task(completed=1,start=None,end=None)],2027,4)['weeks'] for c in w if c['date']=='2027-04-23')
        self.assertEqual(cell['tasks'][0]['_chip'],'✓ 讀書會')
        self.assertTrue(cell['tasks'][0]['_accessibility'].endswith('，已完成'))

    def test_cross_year_grid_and_invalid_month(self):
        self.assertEqual(p.month_grid([],2027,1)['weeks'][0][0]['date'],'2026-12-28')
        with self.assertRaises(ValueError):
            p.month_grid([],2027,13)


class WeeklyLanes(unittest.TestCase):
    def test_empty_week_has_original_axis(self):
        result = p.weekly_layout([])
        self.assertEqual(result,dict(placements=[],first_hour=8,last_hour=22))

    def test_fixed_weekday_and_dated_week_have_same_placement(self):
        a = p.weekly_layout([task()])['placements'][0]
        b = p.weekly_layout([task()],'2027-04-19')['placements'][0]
        self.assertEqual(a,b)
        self.assertEqual((a['day'],a['from'],a['until'],a['lane'],a['lanes']),(4,600,660,0,1))

    def test_touching_events_reuse_lane(self):
        values = p.weekly_layout([task(1),task(2,start='11:00',end='12:00')])['placements']
        self.assertEqual([(p['lane'],p['lanes']) for p in values],[(0,1),(0,1)])

    def test_overlapping_three_and_four_remain_individually_selectable(self):
        for count in (3,4):
            with self.subTest(count=count):
                values = p.weekly_layout([task(i) for i in range(1,count+1)])['placements']
                self.assertEqual(len(values),count)
                self.assertEqual({v['lane'] for v in values},set(range(count)))
                self.assertEqual({v['lanes'] for v in values},{count})

    def test_bridge_group_and_released_lane(self):
        rows = [task(1,start='09:00',end='10:00'),task(2,start='09:30',end='12:00'),
                task(3,start='10:00',end='11:00'),task(4,start='12:00',end='13:00')]
        values = {x['task']['id']:x for x in p.weekly_layout(rows)['placements']}
        self.assertEqual(values[1]['lane'],values[3]['lane'])
        self.assertEqual(values[2]['lanes'],2)
        self.assertEqual(values[4]['lanes'],1)

    def test_lanes_reset_on_different_weekdays(self):
        values = p.weekly_layout([task(1,display_weekday=1),task(2,display_weekday=7)])['placements']
        self.assertEqual([(v['day'],v['lane'],v['lanes']) for v in values],[(0,0,1),(6,0,1)])

    def test_axis_expands_for_early_and_late_events(self):
        value = p.weekly_layout([task(1,start='06:15',end='07:00'),task(2,start='23:10',end='23:59')])
        self.assertEqual((value['first_hour'],value['last_hour']),(6,24))

    def test_missing_reversed_and_invalid_weekday_do_not_create_blocks(self):
        rows = [task(1,start=None),task(2,end=None),task(3,start='11:00',end='10:00'),
                task(4,start='10:00',end='10:00'),task(5,display_weekday=0),task(6,display_weekday=8),task(7,start='25:00')]
        self.assertEqual(p.weekly_layout(rows)['placements'],[])
        self.assertEqual(len(p.weekly_partition(rows)['waiting']),5)

    def test_date_window_excludes_previous_and_next_week(self):
        rows = [task(1,'2027-04-18'),task(2,'2027-04-19'),task(3,'2027-04-25'),task(4,'2027-04-26')]
        values = p.weekly_layout(rows,'2027-04-19')['placements']
        self.assertEqual([v['task']['id'] for v in values],[2,3])

    def test_untimed_partition_keeps_original_order_and_data(self):
        rows = [task(1),task(2,start=None,end=None),task(3,start='10:00',end=None)]
        before = copy.deepcopy(rows)
        value = p.weekly_partition(rows)
        self.assertEqual([x['id'] for x in value['timed']],[1])
        self.assertEqual([x['id'] for x in value['waiting']],[2,3])
        self.assertEqual(rows,before)
        self.assertIsNone(value['waiting'][0]['start_time'])

    def test_deterministic_layout_is_independent_of_input_order(self):
        rows = [task(i,start=f'{9+i//2:02d}:00',end=f'{11+i//2:02d}:00') for i in range(1,8)]
        expected = {x['task']['id']:(x['lane'],x['lanes']) for x in p.weekly_layout(rows)['placements']}
        random.Random(42).shuffle(rows)
        actual = {x['task']['id']:(x['lane'],x['lanes']) for x in p.weekly_layout(rows)['placements']}
        self.assertEqual(expected,actual)

    def test_random_intervals_never_collide_in_same_lane(self):
        randomizer = random.Random(917)
        for sample in range(50):
            rows = []
            for identifier in range(1,31):
                begin = randomizer.randrange(0,23*60)
                end = min(1439,begin+randomizer.randrange(1,180))
                rows.append(task(identifier,start=f'{begin//60:02d}:{begin%60:02d}',end=f'{end//60:02d}:{end%60:02d}',display_weekday=randomizer.randrange(1,8)))
            values = p.weekly_layout(rows)['placements']
            self.assertEqual(len(values),30)
            for i,a in enumerate(values):
                self.assertLess(a['lane'],a['lanes'])
                for b in values[i+1:]:
                    if a['day']==b['day'] and a['lane']==b['lane']:
                        self.assertTrue(a['until']<=b['from'] or b['until']<=a['from'],(sample,a,b))


if __name__ == '__main__':
    unittest.main()
