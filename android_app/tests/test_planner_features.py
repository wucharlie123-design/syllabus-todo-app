import sys,json,unittest,tempfile,sqlite3
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'app/src/main/python'))
import mobile_core as c
import planner_features as p

class Features(unittest.TestCase):
 def setUp(self):
  self.tmp=tempfile.TemporaryDirectory();self.addCleanup(self.tmp.cleanup)
  self.db=str(Path(self.tmp.name)/'db');c.initialize(self.db)
 def save(self,title='活動',start='14:00',end='16:00',**kw):
  d=dict(title=title,date='2027-04-23',start_time=start,end_time=end,confirmed=True,activity_type='single');d.update(kw)
  return json.loads(p.save_event(self.db,json.dumps(d)))['task_ids']
 def rows(self):return json.loads(p.list_tasks(self.db))
 def test_migration_preserves_data_and_repeat_initialize(self):
  a=self.save()[0];c.initialize(self.db);self.assertEqual(self.rows()[0]['id'],a)
 def test_touching_is_not_conflict_and_unknown_never_hidden(self):
  a=self.save()[0];b=self.save('接續','16:00','17:00')[0];u=self.save('未知','','')[0]
  p.set_priority(self.db,a)
  rows={t['id']:t for t in self.rows()}
  self.assertEqual(rows[a]['conflicts'],[]);self.assertIsNone(rows[b]['hidden_by']);self.assertIsNone(rows[u]['hidden_by'])
  self.assertEqual(rows[a]['uncertain_count'],1)
 def test_three_conflicts_and_keep_old_priority(self):
  a=self.save('A')[0];b=self.save('B','15:00','17:00')[0];p.set_priority(self.db,a)
  cc=self.save('C','15:30','16:30')[0];rows={t['id']:t for t in self.rows()}
  self.assertEqual(rows[b]['hidden_by'],a);self.assertEqual(rows[cc]['hidden_by'],a)
  p.set_priority(self.db,cc);rows={t['id']:t for t in self.rows()};self.assertEqual(rows[a]['hidden_by'],cc)
 def test_chain_does_not_hide_nonoverlapping_third(self):
  a=self.save('A')[0];b=self.save('B','15:00','17:00')[0];cc=self.save('C','16:00','17:00')[0]
  p.set_priority(self.db,b);p.set_priority(self.db,a);rows={t['id']:t for t in self.rows()}
  self.assertEqual(rows[b]['hidden_by'],a);self.assertIsNone(rows[cc]['hidden_by'])
 def test_unselected_conflicts_all_visible_and_edit_recomputes(self):
  a=self.save()[0];b=self.save()[0];self.assertTrue(all(t['hidden_by'] is None for t in self.rows()))
  p.set_priority(self.db,a)
  p.save_event(self.db,json.dumps(dict(title='B',date='2027-04-24',confirmed=True)),b)
  self.assertTrue(all(t['hidden_by'] is None for t in self.rows()))
 def test_weekly_count_and_category(self):
  ids=self.save(activity_type='repeat',frequency='weekly',weekdays=[2,4],ending='count',repeat_count=4,category='工作')
  rows=self.rows();self.assertEqual(len(ids),4);self.assertEqual([x['event_date'] for x in rows],['2027-04-27','2027-04-29','2027-05-04','2027-05-06'])
  self.assertTrue(all(x['category']=='工作' for x in rows))
 def test_month_end_repeat(self):
  self.save(date='2027-01-31',activity_type='repeat',frequency='monthly',ending='count',repeat_count=3)
  self.assertEqual([t['event_date'] for t in self.rows()],['2027-01-31','2027-02-28','2027-03-31'])
 def test_repeat_future_edit_single_conversion_preserves_earlier(self):
  ids=self.save(activity_type='repeat',frequency='daily',ending='count',repeat_count=3)
  p.save_event(self.db,json.dumps(dict(title='改單次',date='2027-04-24',activity_type='single',confirmed=True,scope='future')),ids[1])
  self.assertEqual([t['title'] for t in self.rows()],['活動','改單次'])
 def test_open_rule_does_not_recreate_deleted_or_moved_occurrence(self):
  ids=self.save(date='2027-04-23',activity_type='repeat',frequency='weekly',weekdays=[5],ending='never')
  old=json.loads(p.get_task(self.db,ids[0]));r=json.loads(p.delete_event(self.db,ids[0]));self.assertFalse(any(t['id']==ids[0] for t in self.rows()))
  self.assertFalse(any(t['event_date']==old['event_date'] for t in self.rows()))
  p.undo_delete(self.db,r['undo_token']);self.assertTrue(any(t['id']==ids[0] for t in self.rows()))
 def test_preview_no_mutation_and_edit_excludes_self(self):
  d=dict(title='A',date='2027-04-23',start_time='14:00',end_time='16:00',confirmed=True)
  self.assertEqual(json.loads(p.preview_event(self.db,json.dumps(d)))['conflicts'],[]);self.assertEqual(self.rows(),[])
  a=self.save()[0];self.assertEqual(json.loads(p.preview_event(self.db,json.dumps(d),a))['conflicts'],[])
 def test_delete_future_undo_preserves_earlier(self):
  ids=self.save(activity_type='repeat',frequency='daily',ending='count',repeat_count=3)
  result=json.loads(p.delete_event(self.db,ids[1],'future'));self.assertEqual(len(self.rows()),1)
  p.undo_delete(self.db,result['undo_token']);self.assertEqual(len(self.rows()),3)
  with self.assertRaises(ValueError):p.undo_delete(self.db,result['undo_token'])
 def ask(self,text,sid='s'):
  return json.loads(p.assistant(self.db,text,sid,'2027-04-22'))
 def test_assistant_draft_and_followup_no_write(self):
  r=self.ask('新增明天下午三點讀書會');self.assertEqual(r['draft']['date'],'2027-04-23');self.assertEqual(r['draft']['start_time'],'15:00');self.assertEqual(r['draft']['title'],'讀書會');self.assertEqual(self.rows(),[])
  r=self.ask('15:00-17:00');self.assertEqual(r['draft']['end_time'],'17:00');self.assertEqual(self.rows(),[])
 def test_assistant_missing_date_and_cancel(self):
  r=self.ask('新增讀書會');self.assertEqual(r['draft']['date'],'');r=self.ask('明天');self.assertEqual(r['draft']['date'],'2027-04-23')
  self.ask('取消');self.assertEqual(self.rows(),[])
 def test_assistant_delete_requires_confirmation_and_can_undo(self):
  a=self.save('讀書會')[0];r=self.ask('刪除明天的讀書會');self.assertEqual(r['kind'],'delete');self.assertEqual(len(self.rows()),1)
  r=self.ask('確認刪除');self.assertEqual(self.rows(),[]);p.undo_delete(self.db,r['undo_token']);self.assertEqual(len(self.rows()),1)
 def test_assistant_ambiguous_delete_and_stale_rejected(self):
  ids=self.save('讀書會');self.save('讀書會');r=self.ask('刪除明天的讀書會');self.assertEqual(r['kind'],'choose_delete');self.ask('確認刪除');self.assertEqual(len(self.rows()),2)
  p.assistant_select_delete(self.db,'s',ids[0]);c.set_completed(self.db,ids[0],True)
  r=self.ask('確認刪除');self.assertIn('已變更',r['message']);self.assertEqual(len(self.rows()),2)
 def test_queries_include_hidden_and_unknown_time_not_free(self):
  a=self.save('分享會')[0];self.save('讀書會');p.set_priority(self.db,a)
  r=self.ask('明天有什麼行程');self.assertEqual(len(r['tasks']),2)
  self.save('未知','','');r=self.ask('明天14:00-16:00有空嗎');self.assertEqual(len(r['tasks']),3)
 def test_new_query_invalidates_pending_delete(self):
  self.save('讀書會');self.ask('刪除明天的讀書會');self.ask('明天有什麼行程');self.ask('確認刪除');self.assertEqual(len(self.rows()),1)
 def test_same_millisecond_change_invalidates_delete(self):
  tid=self.save('讀書會')[0];self.ask('刪除明天的讀書會')
  with c._db(self.db) as conn:conn.execute('UPDATE tasks SET title=? WHERE id=?',('不同名稱',tid))
  self.ask('確認刪除');self.assertEqual(len(self.rows()),1)
 def test_future_priority_only_applies_selected_series(self):
  ids=self.save('A',activity_type='repeat',frequency='daily',ending='count',repeat_count=3)
  other=self.save('B',activity_type='repeat',frequency='daily',ending='count',repeat_count=3)
  p.set_priority(self.db,ids[1],'future');rows={t['id']:t for t in self.rows()}
  self.assertIsNone(rows[other[0]]['hidden_by']);self.assertEqual(rows[other[1]]['hidden_by'],ids[1]);self.assertEqual(rows[other[2]]['hidden_by'],ids[2])
 def test_title_edit_keeps_priority(self):
  a=self.save()[0];self.save('B');p.set_priority(self.db,a)
  p.save_event(self.db,json.dumps(dict(title='改名稱',date='2027-04-23',start_time='14:00',end_time='16:00',confirmed=True)),a)
  self.assertTrue(next(t for t in self.rows() if t['id']==a)['is_priority'])
 def test_past_open_series_is_bounded_to_moving_year(self):
  from datetime import date,timedelta
  self.save(date='2012-01-01',activity_type='repeat',frequency='daily',ending='never')
  rows=self.rows();self.assertLessEqual(len(rows),366)
  self.assertEqual(rows[0]['event_date'],date.today().isoformat())
  self.assertEqual(rows[-1]['event_date'],(date.today()+timedelta(days=365)).isoformat())
 def test_invalid_recurrence_atomic(self):
  with self.assertRaises(ValueError):self.save(activity_type='repeat',frequency='weekly',weekdays=[],ending='count',repeat_count=3)
  self.assertEqual(self.rows(),[])

 def test_guided_generic_create_asks_instead_of_querying(self):
  for phrase in ('我想新增一個活動','我想要新增新的活動','我要建立一個行程','請幫我新增活動','可以幫我新增活動嗎','想新增一個活動','新增'):
   with self.subTest(phrase=phrase):
    r=self.ask(phrase,phrase);self.assertEqual(r['kind'],'clarify');self.assertIn('活動名稱',r['message']);self.assertEqual(r['draft']['title'],'')
  self.assertEqual(self.rows(),[])
 def test_guided_interview_collects_details_before_draft(self):
  self.ask('我想新增一個活動');r=self.ask('讀書會');self.assertEqual(r['kind'],'clarify');self.assertIn('哪一天',r['message'])
  r=self.ask('明天');self.assertIn('幾點',r['message']);self.assertEqual(r['draft']['date'],'2027-04-23')
  r=self.ask('下午三點到五點');self.assertIn('在哪裡',r['message']);self.assertEqual(r['kind'],'clarify')
  r=self.ask('地點是圖書館');self.assertEqual(r['kind'],'draft');self.assertEqual(r['draft']['title'],'讀書會');self.assertEqual(r['draft']['start_time'],'15:00');self.assertEqual(r['draft']['end_time'],'17:00');self.assertEqual(r['draft']['location'],'圖書館');self.assertEqual(self.rows(),[])
 def test_guided_optional_details_can_be_omitted(self):
  self.ask('我想新增一個活動');self.ask('讀書會');self.ask('明天');self.ask('不指定時間');r=self.ask('不填地點')
  self.assertEqual(r['kind'],'draft');self.assertEqual([r['draft'][k] for k in ('start_time','end_time','location')],['','','']);self.assertEqual(self.rows(),[])
 def test_guided_all_details_in_one_reply(self):
  self.ask('我想新增一個活動');r=self.ask('明天下午三點讀書會在圖書館')
  self.assertEqual(r['kind'],'draft');self.assertEqual(r['draft']['title'],'讀書會');self.assertEqual(r['draft']['date'],'2027-04-23');self.assertEqual(r['draft']['location'],'圖書館');self.assertEqual(self.rows(),[])
 def test_guided_acknowledgement_not_used_as_activity_name(self):
  self.ask('我想新增一個活動');r=self.ask('好的');self.assertEqual(r['kind'],'clarify');self.assertEqual(r['draft']['title'],'')
  r=self.ask('不指定時間');self.assertEqual(r['kind'],'clarify');self.assertEqual(r['draft']['title'],'');self.assertIn('名稱和日期',r['message'])
 def test_guided_title_with_activity_words_is_not_a_query(self):
  self.ask('我想新增一個活動');r=self.ask('行程規劃討論');self.assertEqual(r['draft']['title'],'行程規劃討論');self.assertIn('哪一天',r['message'])
 def test_guided_cancel_discards_pending_details(self):
  self.ask('我想新增一個活動');self.ask('讀書會');self.ask('取消');r=self.ask('明天有什麼行程');self.assertEqual(r['kind'],'tasks');self.assertEqual(self.rows(),[])
 def test_guided_query_interrupt_clears_pending_create(self):
  self.ask('我想新增一個活動');self.ask('讀書會');r=self.ask('明天有什麼行程');self.assertEqual(r['kind'],'tasks')
  r=self.ask('下午三點');self.assertNotEqual(r['kind'],'draft');self.assertEqual(self.rows(),[])
 def test_guided_invalid_date_can_be_corrected(self):
  self.ask('我想新增一個活動');self.ask('讀書會');r=self.ask('2027/2/30');self.assertIn('無法確認',r['message'])
  r=self.ask('明天');self.assertEqual(r['draft']['date'],'2027-04-23');self.assertIn('幾點',r['message']);self.assertEqual(self.rows(),[])
 def test_guided_week_range_does_not_invent_a_day(self):
  self.ask('我想新增一個活動');self.ask('讀書會');r=self.ask('下週');self.assertEqual(r['draft']['date'],'');self.assertIn('確切哪一天',r['message'])
 def test_guided_delete_interrupt_still_requires_confirmation(self):
  self.save('讀書會');self.ask('我想新增一個活動');r=self.ask('刪除明天的讀書會');self.assertEqual(r['kind'],'delete');self.assertEqual(len(self.rows()),1)
 def test_natural_complete_create_retains_fast_draft_flow(self):
  r=self.ask('我想新增明天下午三點讀書會在圖書館');self.assertEqual(r['kind'],'draft');self.assertEqual(r['draft']['title'],'讀書會');self.assertEqual(r['draft']['location'],'圖書館');self.assertEqual(self.rows(),[])

 def test_natural_partial_details_continue_interview(self):
  r=self.ask('我想新增讀書會');self.assertEqual(r['kind'],'clarify');self.assertEqual(r['draft']['title'],'讀書會');self.assertIn('哪一天',r['message'])
  r=self.ask('明天下午三點');self.assertEqual(r['kind'],'clarify');self.assertIn('在哪裡',r['message'])
  r=self.ask('圖書館');self.assertEqual(r['kind'],'draft');self.assertEqual(r['draft']['location'],'圖書館');self.assertEqual(self.rows(),[])
 def test_natural_cancel_does_not_become_a_title(self):
  self.ask('我想新增一個活動');self.ask('先不要');r=self.ask('明天有什麼行程');self.assertEqual(r['kind'],'tasks');self.assertEqual(self.rows(),[])

 def test_guided_location_numbers_do_not_change_event_date(self):
  for place in ('7/11便利商店','2/30主題展館'):
   with self.subTest(place=place):
    self.ask('我想新增一個活動');self.ask('讀書會');self.ask('明天');self.ask('下午三點');r=self.ask(place)
    self.assertEqual(r['kind'],'draft');self.assertEqual(r['draft']['location'],place);self.assertEqual(r['draft']['date'],'2027-04-23')

if __name__=='__main__':unittest.main()
