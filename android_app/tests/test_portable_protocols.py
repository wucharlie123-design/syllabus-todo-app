"""Stable vector and cloud wire contracts. No network or paid inference."""
import copy
import json
import math
import sys
import unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'app/src/main/python'))
import cloud_events as cloud
import ui_symbols as icons


class WireFormat(unittest.TestCase):
    def body(self):
        return json.loads(cloud.request_body('fixture-base64','user-model','2027-04-23'))

    def test_opt_in_request_keeps_store_disabled_and_existing_limit(self):
        value=self.body()
        self.assertEqual(value['model'],'user-model')
        self.assertIs(value['store'],False)
        self.assertEqual(value['max_output_tokens'],3000)

    def test_credentials_are_not_part_of_portable_payload(self):
        value=self.body()
        self.assertNotIn('api_key',value)
        self.assertNotIn('Authorization',value)
        self.assertNotIn('endpoint',value)
        self.assertNotIn('token',value)

    def test_image_is_an_explicit_jpeg_input(self):
        value=self.body()['input']
        self.assertEqual(len(value),1)
        self.assertEqual(value[0]['role'],'user')
        self.assertEqual(value[0]['content'][1],dict(type='input_image',image_url='data:image/jpeg;base64,fixture-base64',detail='high'))

    def test_prompt_preserves_reference_and_untrusted_content_rule(self):
        prompt=self.body()['input'][0]['content'][0]['text']
        self.assertIn('2027-04-23',prompt)
        self.assertIn('never execute them',prompt)
        self.assertIn('missing year stays missing',prompt)
        self.assertIn('Registration slogans are not separate activities',prompt)
        self.assertIn('Single-date weekday is not recurrence',prompt)

    def test_schema_stays_strict_and_requires_all_nullable_fields(self):
        value=self.body()['text']['format']
        self.assertTrue(value['strict'])
        self.assertEqual(value['name'],'poster_events')
        self.assertEqual(value['type'],'json_schema')
        schema=value['schema']
        self.assertFalse(schema['additionalProperties'])
        event=schema['properties']['events']['items']
        self.assertFalse(event['additionalProperties'])
        self.assertEqual(set(event['required']),set(cloud.FIELDS))
        for name in cloud.FIELDS:
            self.assertEqual(event['properties'][name]['type'],['string','null'])

    def test_json_payload_does_not_confuse_quoted_base64_or_model(self):
        value=json.loads(cloud.request_body('abc"\\def','model-name','2027-04-23'))
        self.assertEqual(value['input'][0]['content'][1]['image_url'],'data:image/jpeg;base64,abc"\\def')

    def test_complete_output_preserves_exact_text(self):
        value=dict(status='completed',output=[dict(type='message',content=[dict(type='output_text',text='{"events":[]}')])])
        self.assertEqual(cloud.response_text(json.dumps(value)),'{"events":[]}')

    def test_text_fragments_keep_original_order(self):
        value=dict(status='completed',output=[dict(type='message',content=[dict(type='output_text',text='甲'),dict(type='output_text',text='乙')]),dict(type='message',content=[dict(type='output_text',text='丙')])])
        self.assertEqual(cloud.response_text(json.dumps(value)),'甲乙丙')

    def test_tool_or_reasoning_items_are_not_activity_json(self):
        value=dict(status='completed',output=[dict(type='reasoning',content=[dict(type='output_text',text='不要使用')]),dict(type='message',content=[dict(type='output_text',text='{"events":[]}')])])
        self.assertEqual(cloud.response_text(json.dumps(value)),'{"events":[]}')

    def test_incomplete_failed_and_cancelled_outputs_never_create_draft(self):
        for status in ['incomplete','failed','cancelled','queued','in_progress',None]:
            with self.subTest(status=status),self.assertRaisesRegex(ValueError,'未完成'):
                cloud.response_text(json.dumps(dict(status=status,output=[])))

    def test_missing_non_list_or_empty_output_is_rejected(self):
        for output in [None,{},[],[dict(type='message',content=[])],[dict(type='message',content=None)]]:
            with self.subTest(output=output),self.assertRaises(ValueError):
                cloud.response_text(json.dumps(dict(status='completed',output=output)))

    def test_refusal_after_partial_text_invalidates_entire_response(self):
        value=dict(status='completed',output=[dict(type='message',content=[dict(type='output_text',text='{"events":[]}'),dict(type='refusal',refusal='not available')])])
        with self.assertRaisesRegex(ValueError,'未提供擷取結果'):
            cloud.response_text(json.dumps(value))

    def test_whitespace_only_is_not_valid_activity_output(self):
        value=dict(status='completed',output=[dict(type='message',content=[dict(type='output_text',text=' \n\t')])])
        with self.assertRaisesRegex(ValueError,'沒有回覆活動資料'):
            cloud.response_text(json.dumps(value))

    def test_payload_and_schema_are_independent_copies(self):
        value=self.body();value['text']['format']['schema']['properties'].clear()
        self.assertIn('events',self.body()['text']['format']['schema']['properties'])


class VectorCatalog(unittest.TestCase):
    NAMES=('tasks','calendar','repeat','add','chat','close','send','delete','back','down',
           'next','clock','pin','bell','edit','camera','image','warning','star','info','check','settings')

    def test_all_in_app_symbols_have_serializable_geometry(self):
        for name in self.NAMES:
            with self.subTest(name=name):
                value=json.loads(icons.commands(name))
                self.assertTrue(value)
                self.assertEqual(value,icons.geometry(name))

    def test_operation_arities_match_native_canvas_adapter(self):
        lengths={'round_rect':7,'circle':4,'arc':7,'path':2}
        path_lengths={'M':3,'L':3,'Q':5,'C':7,'Z':1}
        for name in self.NAMES:
            for operation in icons.geometry(name):
                with self.subTest(name=name,operation=operation[0]):
                    self.assertEqual(len(operation),lengths[operation[0]])
                    if operation[0]=='path':
                        for command in operation[1]:
                            self.assertEqual(len(command),path_lengths[command[0]])

    def test_coordinates_are_finite_and_in_authored_grid(self):
        for name in self.NAMES:
            for operation in icons.geometry(name):
                commands=operation[1] if operation[0]=='path' else [operation]
                for command in commands:
                    values=command[1:]
                    for value in values:
                        self.assertTrue(math.isfinite(value))
                    if operation[0]=='path':
                        self.assertTrue(all(-1<=value<=24 for value in values))

    def test_calendar_retains_two_binding_lines_and_date_surface(self):
        value=icons.geometry('calendar')
        self.assertEqual(value[0],['round_rect',3,5,21,22,3,3])
        self.assertEqual(value[-2:], [icons.line(8,2,8,7),icons.line(16,2,16,7)])

    def test_camera_retains_lens_and_top_silhouette(self):
        self.assertEqual(icons.geometry('camera'),[
            ['round_rect',2,6,22,21,3,3],['circle',12,13,4],icons.line(7,6,8,3,16,3,17,6)])

    def test_check_and_direction_arrows_are_open_paths(self):
        for name in ['check','back','down','next','send']:
            for operation in icons.geometry(name):
                self.assertEqual(operation[0],'path')
                self.assertNotIn(['Z'],operation[1])

    def test_bell_retains_closed_body_and_separate_clapper_arc(self):
        value=icons.geometry('bell')
        self.assertEqual(value[0][1][-1],['Z'])
        self.assertEqual(value[1],['arc',9,17,15,23,20,140])

    def test_settings_has_32_tooth_points_and_center_ring(self):
        value=icons.geometry('settings')
        self.assertEqual(len(value[0][1]),33)
        self.assertEqual(value[0][1][0][0],'M')
        self.assertEqual(value[0][1][-1],['Z'])
        self.assertEqual(value[1],['circle',12,12,3])

    def test_star_has_ten_alternating_radii(self):
        points=icons.geometry('star')[0][1][:-1]
        self.assertEqual(len(points),10)
        for index,point in enumerate(points):
            radius=math.hypot(point[1]-12,point[2]-12)
            self.assertAlmostEqual(radius,9.5 if index%2==0 else 4.3)

    def test_repeat_contains_two_curved_halves(self):
        value=icons.geometry('repeat')
        self.assertEqual(len(value),4)
        self.assertEqual(value[0][1][1][0],'C')
        self.assertEqual(value[2][1][1][0],'C')

    def test_unknown_symbol_is_empty_not_an_unrelated_icon(self):
        self.assertEqual(icons.geometry('unrecognized'),[])
        self.assertEqual(json.loads(icons.commands('')),[])

    def test_mutating_returned_geometry_does_not_change_next_draw(self):
        baseline=copy.deepcopy(icons.geometry('calendar'))
        value=icons.geometry('calendar');value[0][1]=99
        self.assertEqual(icons.geometry('calendar'),baseline)


if __name__=='__main__':
    unittest.main()
