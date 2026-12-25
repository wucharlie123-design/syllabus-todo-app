"""One-way synchronization plans are pure and independently testable."""
import copy
import json
import sys
import unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'app/src/main/python'))
import calendar_sync_rules as s


def event(identifier=1,version='version-a',**kw):
    return dict(id=identifier,title='驗收活動',_sync_fingerprint=version,**kw)


def snapshot(*events,live=None,issues=None):
    return dict(events=list(events),live_task_ids=live if live is not None else [e['id'] for e in events],issues=issues or [])


def link(identifier=1,calendar=42,external=101,version='version-a'):
    return dict(task_id=identifier,calendar_id=calendar,event_id=external,fingerprint=version)


class SynchronizationPlans(unittest.TestCase):
    def test_new_source_requires_confirmed_new_operation(self):
        value=s.plan(snapshot(event()),[],{'1':None},42)
        self.assertEqual(len(value),1)
        self.assertEqual(value[0]['kind'],'新增')
        self.assertIsNone(value[0]['external'])
        self.assertEqual(value[0]['event']['title'],'驗收活動')
        self.assertNotIn('_sync_fingerprint',value[0]['event'])

    def test_identical_mapping_and_owned_copy_has_no_work(self):
        self.assertEqual(s.plan(snapshot(event()),[link()],{'1':101},42),[])

    def test_title_time_or_category_version_change_updates_same_copy(self):
        for version in ['title-b','time-b','category-b']:
            with self.subTest(version=version):
                value=s.plan(snapshot(event(version=version)),[link()],{'1':101},42)
                self.assertEqual(value[0]['kind'],'更新')
                self.assertEqual(value[0]['external'],101)
                self.assertEqual(value[0]['fingerprint'],version)

    def test_deleted_external_copy_is_recreated(self):
        value=s.plan(snapshot(event()),[link()],{'1':None},42)
        self.assertEqual(value[0]['kind'],'新增')
        self.assertIsNone(value[0]['external'])

    def test_lost_local_mapping_recovers_owned_copy(self):
        value=s.plan(snapshot(event()),[],{'1':202},42)
        self.assertEqual(value[0]['kind'],'更新')
        self.assertEqual(value[0]['external'],202)

    def test_stale_external_id_recovers_new_owned_copy(self):
        value=s.plan(snapshot(event()),[link()],{'1':202},42)
        self.assertEqual(value[0]['kind'],'更新')
        self.assertEqual(value[0]['external'],202)

    def test_source_deleted_removes_only_mapping_from_selected_calendar(self):
        value=s.plan(snapshot(),[link(),link(2,calendar=99,external=202)],{},42)
        self.assertEqual(value,[dict(kind='刪除',task=1,external=101,event=None,fingerprint='')])

    def test_live_but_invalid_source_is_not_deleted(self):
        value=s.plan(snapshot(live=[1],issues=[{'id':1,'message':'時間待確認'}]),[link()],{},42)
        self.assertEqual(value,[])

    def test_completed_sources_are_not_implicitly_removed(self):
        source=event(completed=1)
        value=s.plan(snapshot(source),[link()],{'1':101},42)
        self.assertEqual(value,[])

    def test_unselected_calendar_links_never_block_new_sync(self):
        value=s.plan(snapshot(event()),[link(calendar=99)],{'1':None},42)
        self.assertEqual(value[0]['kind'],'新增')

    def test_unchanged_source_beside_invalid_and_deleted_sources(self):
        value=s.plan(snapshot(event(),live=[1,2]),[link(),link(2,external=102),link(3,external=103)],{'1':101},42)
        self.assertEqual([(v['kind'],v['task']) for v in value],[('刪除',3)])

    def test_batch_new_update_and_delete_are_independent(self):
        source=snapshot(event(1),event(2,'new-version'),live=[1,2])
        value=s.plan(source,[link(2,external=102),link(3,external=103)],{'1':None,'2':102},42)
        self.assertEqual([(v['kind'],v['task']) for v in value],[('新增',1),('更新',2),('刪除',3)])

    def test_input_snapshots_and_links_are_not_mutated(self):
        source=snapshot(event());links=[link()];before=copy.deepcopy((source,links))
        result=s.plan(source,links,{'1':None},42)
        result[0]['event']['title']='只改預覽副本'
        self.assertEqual((source,links),before)

    def test_empty_calendar_stays_empty(self):
        self.assertEqual(s.plan(snapshot(),[],{},42),[])

    def test_event_provider_identifier_uses_full_integer(self):
        identifier=2**40
        value=s.plan(snapshot(event()),[link(external=identifier)],{'1':identifier},42)
        self.assertEqual(value,[])


class RecheckBeforeWrite(unittest.TestCase):
    def test_matching_source_allows_pending_write(self):
        change=s.plan(snapshot(event()),[],{'1':None},42)[0]
        self.assertTrue(s.validate(change,snapshot(event())))

    def test_source_disappeared_during_confirmation_is_rejected(self):
        change=s.plan(snapshot(event()),[],{'1':None},42)[0]
        with self.assertRaisesRegex(ValueError,'活動已變動'):
            s.validate(change,snapshot())

    def test_source_edited_during_confirmation_is_rejected(self):
        change=s.plan(snapshot(event()),[],{'1':None},42)[0]
        with self.assertRaisesRegex(ValueError,'活動已修改'):
            s.validate(change,snapshot(event(version='version-b')))

    def test_source_became_invalid_during_confirmation_is_rejected(self):
        change=s.plan(snapshot(event()),[],{'1':None},42)[0]
        with self.assertRaisesRegex(ValueError,'活動已變動'):
            s.validate(change,snapshot(live=[1],issues=[{'id':1}]))

    def test_source_restored_during_delete_confirmation_is_rejected(self):
        change=s.plan(snapshot(),[link()],{},42)[0]
        with self.assertRaisesRegex(ValueError,'活動已復原'):
            s.validate(change,snapshot(event()))
        with self.assertRaisesRegex(ValueError,'活動已復原'):
            s.validate(change,snapshot(live=[1]))

    def test_actual_deleted_source_allows_copy_removal(self):
        change=s.plan(snapshot(),[link()],{},42)[0]
        self.assertTrue(s.validate(change,snapshot()))

    def test_freshness_is_per_event_not_blocked_by_other_edits(self):
        change=s.plan(snapshot(event()),[],{'1':None},42)[0]
        self.assertTrue(s.validate(change,snapshot(event(),event(2,'changed'))))

    def test_json_boundary_uses_allowlisted_operations(self):
        data=dict(snapshot=snapshot(event()),links=[],observed={'1':None},calendar=42)
        result=json.loads(s.call('plan',json.dumps(data)))
        self.assertEqual(result[0]['task'],1)
        self.assertTrue(json.loads(s.call('validate',json.dumps(dict(change=result[0],fresh=snapshot(event()))))))
        with self.assertRaises(ValueError):
            s.call('delete_foreign_calendar',json.dumps(data))


if __name__=='__main__':
    unittest.main()
