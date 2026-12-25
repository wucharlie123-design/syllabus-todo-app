import importlib.util
import json
from pathlib import Path
import unittest

SOURCE=Path(__file__).resolve().parents[1]/'app/src/main/python/mobile_core.py'
spec=importlib.util.spec_from_file_location('location_core',SOURCE)
core=importlib.util.module_from_spec(spec);spec.loader.exec_module(core)

class LocationTests(unittest.TestCase):
    def extract(self, text):
        return json.loads(core.extract_events(text,'2026-11-23'))['events'][0]
    def test_label_without_colon(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點 台大德田館101教室')['location'],'台大德田館101教室')
    def test_label_and_venue_on_separate_lines(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n活動地點\n市民活動中心201室')['location'],'市民活動中心201室')
    def test_spaced_label(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地 點：文化中心音樂廳')['location'],'文化中心音樂廳')
    def test_no_punctuation_between_label_and_value(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點台大德田館')['location'],'台大德田館')
    def test_standalone_room(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\nRoom 201')['location'],'Room 201')
    def test_standalone_venue(self):
        e=self.extract('攝影講座\n2026-12-05\n台大德田館101教室')
        self.assertEqual(e['location'],'台大德田館101教室')
        self.assertTrue(e.get('location_inferred'))
    def test_room_wrapped_after_venue(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：市民活動中心\n3樓201教室')['location'],'市民活動中心 3樓201教室')
    def test_street_number_wrapped_to_next_line(self):
        e=self.extract('攝影講座\n2026-12-05\n地址：臺北市大安區羅斯福路四段\n1號3樓')
        self.assertEqual(e['location'],'臺北市大安區羅斯福路四段 1號3樓')
    def test_english_label_without_colon(self):
        self.assertEqual(self.extract('AI Workshop\n2026-12-05\nVenue\nInnovation Hall')['location'],'Innovation Hall')
    def test_english_inline_label(self):
        self.assertEqual(self.extract('AI Workshop\n2026-12-05\nLocation Room 201')['location'],'Room 201')
    def test_inline_fields_are_not_part_of_location(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：市民講堂 時間：14:00-16:00')['location'],'市民講堂')
    def test_empty_label_does_not_consume_time(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：\n時間：14:00-16:00')['location'],'')
    def test_empty_label_does_not_consume_contact(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：\n聯絡人：王先生')['location'],'')
    def test_organizer_is_not_event_venue(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n主辦：市立圖書館')['location'],'')
    def test_event_title_is_not_event_venue(self):
        self.assertEqual(self.extract('圖書館攝影講座\n2026-12-05')['location'],'')
    def test_two_unlabelled_venues_require_review(self):
        e=self.extract('攝影講座\n2026-12-05\n市民活動中心\n文化中心音樂廳')
        self.assertEqual(e['location'],'')
        self.assertTrue(any('多個' in n for n in e['notes']))
    def test_multiple_event_locations_stay_in_their_blocks(self):
        events=json.loads(core.extract_events('攝影講座\n2026-12-05\n地點 A教室\n讀書會\n2026-12-06\n地點 B教室','2026-11-23'))['events']
        self.assertEqual([e['location'] for e in events],['A教室','B教室'])
    def test_online_location_can_be_literal(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：線上 Zoom 會議')['location'],'線上 Zoom 會議')
    def test_labelled_meeting_url_is_preserved(self):
        self.assertEqual(self.extract('AI Workshop\n2026-12-05\nLocation: https://meet.google.com/abc-defg-hij')['location'],'https://meet.google.com/abc-defg-hij')
    def test_no_venue_evidence_stays_empty(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n免費報名\n歡迎參加')['location'],'')

    def test_missing_location_does_not_take_welcome_message(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：\n歡迎踴躍報名')['location'],'')
    def test_organizer_with_activity_prefix_is_not_location(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n活動主辦：市立圖書館')['location'],'')
    def test_location_services_workshop_is_a_title(self):
        self.assertEqual(self.extract('Location Services Workshop\n2026-12-05')['location'],'')
    def test_room_number_without_space(self):
        self.assertEqual(self.extract('AI Workshop\n2026-12-05\nRoom201')['location'],'Room201')
    def test_venue_and_separate_labelled_address_are_combined(self):
        self.assertEqual(self.extract('攝影講座\n2026-12-05\n地點：市民活動中心\n地址：臺北市中正區中山路1號')['location'],
                         '市民活動中心 臺北市中正區中山路1號')
    def test_same_line_date_time_and_location(self):
        self.assertEqual(self.extract('攝影講座\n日期:2026-12-05 時間:14:00 地點:市民講堂')['location'],'市民講堂')

    def test_pipe_separator(self):
        self.assertEqual(self.extract('舞會\n2026/12/4\n地點 | 甲乙大飯店')['location'],'甲乙大飯店')
    def test_fullwidth_pipe_separator(self):
        self.assertEqual(self.extract('舞會\n2026/12/4\n地點｜甲乙大飯店')['location'],'甲乙大飯店')

if __name__=='__main__':unittest.main()
