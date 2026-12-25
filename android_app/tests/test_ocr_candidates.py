"""Regression rules for observed OCR votes; these do not measure model accuracy."""
import copy
import json
import sys
import unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'app/src/main/python'))
import ocr_candidates as o


def candidate(text='甲乙丙丁', confidence=.55, scale=1., height=48., method='chinese', rect=None):
    return dict(text=text,confidence=confidence,scale=scale,height_px=height,
                method=method,rect=rect or [0.,0.,240.,50.])


class Ranking(unittest.TestCase):
    def test_normalization_groups_fullwidth_and_whitespace(self):
        self.assertEqual(o.key('ＡＢＣ １２３\n甲乙'), 'ABC123甲乙')
        rows=[candidate('Ａ 1',.60),candidate('A1',.60),candidate('A2',.62)]
        self.assertEqual(o.choose_index(rows),0)

    def test_no_candidates_is_explicit_error(self):
        with self.assertRaises(ValueError):
            o.choose_index([])

    def test_ties_keep_first_observation(self):
        rows=[candidate('原始'),candidate('另一筆')]
        self.assertEqual(o.choose_index(rows),0)

    def test_tiny_high_confidence_line_does_not_override_good_scale(self):
        rows=[candidate('甲乙丙丁',.78,height=12),candidate('甲乙丙戊',.70,height=32)]
        self.assertEqual(o.choose_index(rows),1)

    def test_pixel_size_boundaries(self):
        for height,expected in [(15.9,1),(16,1),(19.9,1),(20,0),(48,0),(48.1,1),(64,1),(64.1,1)]:
            with self.subTest(height=height):
                self.assertEqual(o.choose_index([candidate('A',.70,height=height),candidate('B',.69,height=40)]),expected)

    def test_time_range_structure_rewards_complete_pair(self):
        rows=[candidate('14:00-17',.78),candidate('14:00-17:00',.70)]
        self.assertEqual(o.choose_index(rows),1)
        self.assertEqual(o.structural_score('14:00–17:00'),0.)
        self.assertAlmostEqual(o.structural_score('14:00至17:00'),.10)

    def test_invalid_clock_does_not_gain_valid_time_bonus(self):
        self.assertEqual(o.structural_score('25:99-27:99'),0.)
        self.assertEqual(o.structural_score('140:00-170:00'),0.)

    def test_confidence_is_clamped_not_used_as_accuracy(self):
        self.assertEqual(o.choose_index([candidate('A',2),candidate('B',1.1)]),0)
        self.assertEqual(o.choose_index([candidate('A',-1),candidate('B',.01)]),1)
        self.assertEqual(o.choose_index([candidate('A',float('nan')),candidate('B',.01)]),1)

    def test_vote_bonus_is_capped(self):
        low=[candidate('A',.50,scale=i+1) for i in range(20)]
        self.assertEqual(o.choose_index(low+[candidate('B',.60)]),20)

    def test_digit_sequences_preserve_order_and_leading_zero(self):
        group=[candidate('甲乙01 23')]
        for text in ['甲乙1 23','甲乙23 01','甲乙01 24']:
            self.assertFalse(o.accept_traditional(group,candidate(text,.99,method='traditional_line_consensus')))
        self.assertTrue(o.accept_traditional(group,candidate('甲乙01 23',.99,method='traditional_line_consensus')))


class Admission(unittest.TestCase):
    def setUp(self):
        self.group=[candidate()]
        self.options=[candidate('甲乙丙戊',.94,1,method='traditional_line_consensus'),
                      candidate('甲乙丙戊',.93,2,method='traditional_line_consensus')]

    def test_two_strong_independent_scales_admit_existing_text(self):
        index=o.consensus_index(self.group,self.options)
        self.assertEqual(index,0)
        self.assertEqual(self.options[index]['text'],'甲乙丙戊')

    def test_single_observation_is_never_consensus(self):
        self.assertEqual(o.consensus_index(self.group,self.options[:1]),-1)

    def test_repeated_same_scale_is_not_independent(self):
        options=[dict(self.options[0]),dict(self.options[0])]
        self.assertEqual(o.consensus_index(self.group,options),-1)

    def test_different_text_cannot_vote_together(self):
        options=[self.options[0],dict(self.options[1],text='甲乙丙己')]
        self.assertEqual(o.consensus_index(self.group,options),-1)

    def test_any_weak_vote_blocks_admission(self):
        options=[self.options[0],dict(self.options[1],confidence=.89)]
        self.assertEqual(o.consensus_index(self.group,options),-1)

    def test_exact_confidence_threshold_is_accepted(self):
        options=[dict(x,confidence=.90) for x in self.options]
        self.assertGreaterEqual(o.consensus_index(self.group,options),0)

    def test_android_float_boundary_survives_json_double_promotion(self):
        promoted=o._native_float(.90)
        self.assertLess(promoted,.90)
        options=[dict(x,confidence=promoted) for x in self.options]
        self.assertGreaterEqual(o.consensus_index(self.group,options),0)

    def test_strong_original_line_is_protected(self):
        self.assertEqual(o.consensus_index([candidate(confidence=.80)],self.options),-1)
        self.assertEqual(o.consensus_index([candidate(confidence=.95)],self.options),-1)

    def test_shorter_chinese_replacement_is_rejected(self):
        options=[dict(x,text='甲乙丙') for x in self.options]
        self.assertEqual(o.consensus_index(self.group,options),-1)

    def test_changing_number_is_rejected_even_with_high_confidence(self):
        group=[candidate('甲乙丙1')]
        options=[dict(x,text='甲乙丙2',confidence=.99) for x in self.options]
        self.assertEqual(o.consensus_index(group,options),-1)

    def test_repeated_primary_scales_cannot_lose_chinese_characters(self):
        group=[candidate('甲乙丙丁',.62,1),candidate('甲乙丙丁',.64,.5)]
        self.assertFalse(o.accept_traditional(group,candidate('甲乙丙',.99,method='traditional_line_consensus')))

    def test_repeated_primary_scales_require_stronger_disagreement(self):
        group=[candidate('甲乙丙丁',.62,1),candidate('甲乙丙丁',.64,.5)]
        self.assertFalse(o.accept_traditional(group,candidate('甲乙丙戊',.89,method='traditional_line_consensus')))
        self.assertTrue(o.accept_traditional(group,candidate('甲乙丙戊',.90,method='traditional_line_consensus')))

    def test_vote_normalization_accepts_separator_variants(self):
        group=[candidate('甲乙：丙丁',.62,1),candidate('甲乙|丙丁',.64,.5)]
        self.assertTrue(o.accept_traditional(group,candidate('甲乙丙丁',.87,method='traditional_line_consensus')))

    def test_no_chinese_or_one_character_never_replaces_primary(self):
        for text in ['ABCD','甲abc','1234']:
            self.assertFalse(o.accept_traditional(self.group,candidate(text,.99,method='traditional_line_consensus')))

    def test_empty_secondary_options_are_safe(self):
        self.assertEqual(o.consensus_index(self.group,[]),-1)

    def test_group_and_options_are_not_mutated(self):
        before=copy.deepcopy((self.group,self.options))
        o.consensus_index(self.group,self.options)
        self.assertEqual((self.group,self.options),before)


class RegionsAndEvidence(unittest.TestCase):
    def test_overlap_is_symmetric_and_does_not_join_separate_columns(self):
        a=[0,0,100,20];b=[10,1,110,21];c=[200,0,300,20]
        self.assertTrue(o.overlap(a,b));self.assertTrue(o.overlap(b,a))
        self.assertFalse(o.overlap(a,c))

    def test_edge_touching_lines_are_not_same_region(self):
        self.assertFalse(o.overlap([0,0,100,20],[100,0,200,20]))
        self.assertFalse(o.overlap([0,0,100,20],[0,20,100,40]))

    def test_new_lines_are_inserted_above_observed_lower_line(self):
        bottom=candidate('乙',rect=[0,50,100,70])
        top=candidate('甲',rect=[0,10,100,30])
        value=o.merge_groups([[bottom]],[top])
        self.assertEqual([x[0]['text'] for x in value],['甲','乙'])

    def test_alternative_is_preserved_not_concatenated(self):
        a=candidate('世界圖書日');b=candidate('世界圖書曰',.60,.5)
        value=o.merge_groups([[a]],[b])
        self.assertEqual(len(value),1)
        self.assertEqual([x['text'] for x in value[0]],['世界圖書日','世界圖書曰'])
        self.assertEqual(len(o.merge_groups([], [a,b])),1)

    def test_ambiguous_match_chooses_nearest_vertical_center(self):
        a=candidate('甲',rect=[0,0,100,40]);b=candidate('乙',rect=[0,20,100,60]);c=candidate('丙',rect=[0,18,100,58])
        value=o.merge_groups([[a],[b]],[c])
        self.assertEqual([len(g) for g in value],[1,2])

    def test_uncertain_regions_are_bounded_and_tallest_first(self):
        groups=[[candidate('甲乙丙',.50,rect=[0,i*100,200,i*100+h])] for i,h in enumerate([20,50,30,40])]
        self.assertEqual(o.uncertain_indices(groups),[1,3,2])
        self.assertEqual(o.uncertain_indices(groups,1),[1])

    def test_digits_high_confidence_and_short_lines_skip_second_engine(self):
        groups=[[candidate('甲乙丙1',.50)], [candidate('甲乙',.50)], [candidate('甲乙丙',.85)], [candidate('甲乙丙',.60)]]
        self.assertEqual(o.uncertain_indices(groups),[])

    def test_disagreement_triggers_review_region_without_modifying_text(self):
        group=[candidate('甲乙丙丁',.60),candidate('甲乙丙戊',.59,.5)]
        self.assertEqual(o.uncertain_indices([group]),[0])
        result=o.evidence([group],'原始全文',[{'method':'chinese','scale':1}])
        self.assertEqual(result['text'],'甲乙丙丁')
        self.assertEqual(result['evidence']['disagreement_lines'],1)
        self.assertFalse(result['evidence']['confidence_is_accuracy'])
        self.assertEqual(len(result['evidence']['lines'][0]['alternatives']),2)

    def test_evidence_keeps_original_and_pass_history(self):
        passes=[{'scale':1,'text':'原文','ms':12},{'scale':.5,'error':'Timeout'}]
        result=o.evidence([[candidate('選中的文字')]],'原文',passes)
        self.assertEqual(result['evidence']['raw_original'],'原文')
        self.assertEqual(result['evidence']['passes'],passes)
        self.assertEqual(result['text'],'選中的文字')
        self.assertNotIn('rect',result['evidence']['lines'][0]['alternatives'][0])

    def test_empty_evidence_is_valid_and_not_a_fake_successful_activity(self):
        result=o.evidence([],'',[])
        self.assertEqual(result['text'],'')
        self.assertEqual(result['evidence']['lines'],[])
        self.assertEqual(result['evidence']['disagreement_lines'],0)

    def test_json_boundary_preserves_unicode_and_returns_boolean(self):
        value=dict(group=[candidate()],line=candidate('甲乙丙戊',.95,method='traditional_line_consensus'))
        self.assertTrue(json.loads(o.call('accept',json.dumps(value))))
        self.assertEqual(json.loads(o.call('choose',json.dumps({'candidates':[candidate()]}))),0)
        with self.assertRaises(ValueError):
            o.call('execute_image_instructions','{}')


if __name__=='__main__':
    unittest.main()
