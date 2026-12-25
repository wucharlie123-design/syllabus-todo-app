"""Update delivery checks protect package identity, signatures and artifacts."""
import copy
import hashlib
import importlib.util
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

ROOT=Path(__file__).resolve().parents[1]
spec=importlib.util.spec_from_file_location('prepare_release',ROOT/'tools/prepare_release.py')
r=importlib.util.module_from_spec(spec)
spec.loader.exec_module(r)


def info(**changes):
    value=dict(package='com.group7.eventtodo.qa',label='SnaPlan',version_name='0.11.0',
               version_code=29,signer_sha256=['fixture-public-certificate'],sha256='a'*64,size_bytes=10)
    value.update(changes)
    return value


class UpdateIdentity(unittest.TestCase):
    def test_real_badging_shape_extracts_required_fields(self):
        sample="package: name='com.group7.eventtodo.qa' versionCode='29' versionName='0.11.0' platformBuildVersionName='16'\napplication-label:'SnaPlan'\nnative-code: 'arm64-v8a' 'x86_64'\n"
        self.assertEqual(r.parse_badging(sample),dict(package='com.group7.eventtodo.qa',version_code=29,version_name='0.11.0',label='SnaPlan'))

    def test_incomplete_apk_metadata_is_rejected(self):
        for text in ['',"package: name='x'", "application-label:'SnaPlan'"]:
            with self.subTest(text=text),self.assertRaises(ValueError):
                r.parse_badging(text)

    def test_same_package_key_and_greater_code_is_an_update(self):
        old=info(version_name='0.9.0',version_code=20)
        self.assertEqual(r.validate(info(),old)['version_code'],29)
        self.assertEqual(old['version_code'],20)

    def test_qa_and_production_cannot_silently_replace_each_other(self):
        old=info(package='com.group7.eventtodo')
        with self.assertRaisesRegex(ValueError,'套件名稱不同'):
            r.validate(info(),old)

    def test_changed_signer_is_not_distributed_as_compatible(self):
        old=info(signer_sha256=['another-certificate'],version_code=20)
        with self.assertRaisesRegex(ValueError,'簽章不同'):
            r.validate(info(),old)

    def test_same_or_lower_version_code_is_rejected(self):
        for number in [29,30]:
            with self.subTest(number=number),self.assertRaisesRegex(ValueError,'versionCode'):
                r.validate(info(),info(version_code=number))

    def test_launcher_name_is_enforced(self):
        for name in ['Campus AI','SnaPlan 驗收測試','snaplan','']:
            with self.subTest(name=name),self.assertRaisesRegex(ValueError,'顯示名稱'):
                r.validate(info(label=name))

    def test_unknown_package_is_rejected_even_without_previous_build(self):
        with self.assertRaisesRegex(ValueError,'既有套件'):
            r.validate(info(package='com.example.newapp'))

    def test_version_names_are_unambiguous_for_downloads(self):
        for version in ['latest','0.11','0.11.0-debug','../0.11.0']:
            with self.subTest(version=version),self.assertRaisesRegex(ValueError,'三段版本號'):
                r.validate(info(version_name=version))

    def test_installed_build_tools_are_selected_by_numeric_version(self):
        with tempfile.TemporaryDirectory() as folder:
            sdk=Path(folder)
            for version in ['9.0.0','35.0.0','36.0.0','37.0.0']:
                choice=sdk/'build-tools'/version;choice.mkdir(parents=True)
                (choice/'aapt').touch()
                if version!='37.0.0':(choice/'apksigner').touch()
            self.assertEqual(r.build_tools(sdk).name,'36.0.0')


class ArtifactStaging(unittest.TestCase):
    def test_staging_copies_only_explicit_apk_and_verifies_checksum(self):
        with tempfile.TemporaryDirectory() as folder:
            root=Path(folder);source=root/'source.apk';source.write_bytes(b'APK fixture content')
            (root/'private.db').write_bytes(b'do not publish')
            destination=root/'delivery'
            value=info(sha256=hashlib.sha256(source.read_bytes()).hexdigest())
            result=r.stage(source,destination,value,'b'*40)
            self.assertEqual(result.name,'SnaPlan-0.11.0.apk')
            self.assertEqual(result.read_bytes(),source.read_bytes())
            self.assertEqual(sorted(p.name for p in destination.iterdir()),['SHA256SUMS.txt','SnaPlan-0.11.0.apk','release.json'])
            record=json.loads((destination/'release.json').read_text())
            self.assertEqual(record['source_commit'],'b'*40)
            self.assertTrue(record['independent_qa_package'])
            self.assertEqual(record['package'],value['package'])
            self.assertEqual((destination/'SHA256SUMS.txt').read_text(),value['sha256']+'  SnaPlan-0.11.0.apk\n')

    def test_mismatched_content_is_rejected(self):
        with tempfile.TemporaryDirectory() as folder:
            source=Path(folder)/'source.apk';source.write_bytes(b'changed')
            with self.assertRaisesRegex(ValueError,'校驗失敗'):
                r.stage(source,Path(folder)/'out',info(),'c'*40)

    def test_stage_does_not_add_credentials_to_release_manifest(self):
        with tempfile.TemporaryDirectory() as folder:
            source=Path(folder)/'source.apk';source.write_bytes(b'fixture')
            value=info(sha256=hashlib.sha256(source.read_bytes()).hexdigest())
            r.stage(source,Path(folder)/'out',value,'c'*40)
            record=json.loads((Path(folder)/'out/release.json').read_text())
            self.assertNotIn('token',record)
            self.assertNotIn('keystore',record)
            self.assertNotIn('password',record)

    def test_publish_rejects_ambiguous_tags_and_local_only_revisions(self):
        for tag in ['latest','v0.11.0','../v0.11.0-qa']:
            with self.subTest(tag=tag),self.assertRaises(ValueError):
                r.publish(Path('/unused'),tag,'c'*40,Path('/unused'),Path('/unused'))
        with self.assertRaisesRegex(ValueError,'完整 commit'):
            r.publish(Path('/unused'),'v0.11.0-qa','short',Path('/unused'),Path('/unused'))

    def test_publish_stops_before_network_for_dirty_source(self):
        with patch.object(r,'run',return_value=' M source.py\n') as command:
            with self.assertRaisesRegex(ValueError,'未提交修改'):
                r.publish(Path('/unused'),'v0.11.0-qa','c'*40,Path('/unused'),Path('/unused'))
            self.assertEqual(command.call_count,1)

    def test_publish_stops_before_release_if_remote_is_old(self):
        with patch.object(r,'run',side_effect=['','feature/new\n','b'*40+'\trefs/heads/feature/new\n']) as command:
            with self.assertRaisesRegex(ValueError,'遠端分支'):
                r.publish(Path('/unused'),'v0.11.0-qa','c'*40,Path('/unused'),Path('/unused'))
            self.assertEqual(command.call_count,3)


if __name__=='__main__':
    unittest.main()
