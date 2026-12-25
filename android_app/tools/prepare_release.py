"""Verify and stage an installable SnaPlan update, optionally publish via gh.

Requires Android SDK build-tools and an already authenticated GitHub CLI.
Signing stays in Gradle and the local keystore; this command never exports
private keys, tokens, SQLite databases or a user's recognition images.
"""
import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

REPOSITORY = 'wucharlie123-design/syllabus-todo-app'
PACKAGES = {'com.group7.eventtodo', 'com.group7.eventtodo.qa'}


def run(command, cwd=None, timeout=60):
    result = subprocess.run(command, cwd=cwd, capture_output=True, text=True, timeout=timeout)
    if result.returncode:
        # gh/keychain credentials are deliberately never part of this command line.
        raise RuntimeError(result.stderr.strip()[-1200:] or '命令未完成：'+command[0])
    return result.stdout


def build_tools(sdk):
    folder = Path(sdk)/'build-tools'
    def version(path):
        values = re.findall(r'\d+', path.name)
        return tuple(map(int, values))
    choices = sorted((p for p in folder.iterdir() if p.is_dir()),key=version,reverse=True)
    for choice in choices:
        if (choice/'aapt').exists() and (choice/'apksigner').exists():
            return choice
    raise ValueError('找不到 Android aapt / apksigner，請先安裝 SDK build-tools')


def parse_badging(text):
    package = re.search(r"^package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",text,re.M)
    label = re.search(r"^application-label:'([^']*)'",text,re.M)
    if not package or not label:
        raise ValueError('APK 缺少版本或名稱資訊')
    return dict(package=package[1],version_code=int(package[2]),version_name=package[3],label=label[1])


def metadata(apk, tools):
    apk = Path(apk).resolve(strict=True)
    if not apk.is_file() or apk.suffix.lower() != '.apk':
        raise ValueError('請提供已建置完成的 APK')
    info = parse_badging(run([str(tools/'aapt'),'dump','badging',str(apk)]))
    verified = run([str(tools/'apksigner'),'verify','--print-certs',str(apk)])
    fingerprints = re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]+)$',verified,re.M)
    if not fingerprints:
        raise ValueError('APK 簽章無法驗證')
    info['signer_sha256'] = sorted(value.lower() for value in fingerprints)
    info['sha256'] = hashlib.sha256(apk.read_bytes()).hexdigest()
    info['size_bytes'] = apk.stat().st_size
    return info


def validate(info, previous=None):
    if info['package'] not in PACKAGES:
        raise ValueError('不是 SnaPlan 的既有套件，不能當成覆蓋更新')
    if info['label'] != 'SnaPlan':
        raise ValueError('App 顯示名稱必須為 SnaPlan')
    if not re.fullmatch(r'\d+\.\d+\.\d+',info['version_name']):
        raise ValueError('發布版本必須使用三段版本號')
    if previous:
        if info['package'] != previous['package']:
            raise ValueError('套件名稱不同，會安裝成另一個 App')
        if info['signer_sha256'] != previous['signer_sha256']:
            raise ValueError('簽章不同，無法保留資料覆蓋更新')
        if info['version_code'] <= previous['version_code']:
            raise ValueError('versionCode 必須高於舊版')
    return info


def stage(apk, destination, info, commit):
    destination = Path(destination)
    destination.mkdir(parents=True,exist_ok=True)
    name = f"SnaPlan-{info['version_name']}.apk"
    target = destination/name
    if Path(apk).resolve() != target.resolve():
        shutil.copy2(apk,target)
    checksum = hashlib.sha256(target.read_bytes()).hexdigest()
    if checksum != info['sha256']:
        raise ValueError('複製後的 APK 校驗失敗')
    (destination/'SHA256SUMS.txt').write_text(f'{checksum}  {name}\n',encoding='utf-8')
    manifest = dict(info,artifact=name,source_commit=commit,repository=REPOSITORY,
                    update_method='下載新版 APK，覆蓋安裝；請勿先解除安裝',
                    independent_qa_package=info['package'].endswith('.qa'))
    (destination/'release.json').write_text(json.dumps(manifest,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    return target


def publish(folder, tag, commit, notes, repo):
    """Draft first; public visibility changes only after all assets upload."""
    if not re.fullmatch(r'v\d+\.\d+\.\d+-qa',tag):
        raise ValueError('目前只發布明確標示的 QA 預覽版本')
    if not re.fullmatch(r'[a-f0-9]{40}',commit):
        raise ValueError('發布前必須先提交並推送來源，使用完整 commit SHA')
    if run(['git','status','--porcelain'],cwd=repo).strip():
        raise ValueError('來源仍有未提交修改，請先提交再發布')
    # Verify remote contains the actual source commit; never create a release
    # pointing at a local-only revision or silently fall back to main.
    branch = run(['git','branch','--show-current'],cwd=repo).strip()
    remote = run(['git','ls-remote','origin','refs/heads/'+branch],cwd=repo).split()
    if not remote or remote[0] != commit:
        raise ValueError('遠端分支尚未包含這次來源提交')
    run(['gh','release','create',tag,'--repo',REPOSITORY,'--target',commit,'--draft','--prerelease',
         '--title','SnaPlan '+tag.removeprefix('v')+' 預覽版','--notes-file',str(notes)],cwd=repo)
    files = sorted(Path(folder).glob('*'))
    assets = [str(p) for p in files if p.suffix=='.apk' or p.name in ('SHA256SUMS.txt','release.json')]
    if len([p for p in assets if p.endswith('.apk')]) != 1:
        raise ValueError('發布資料夾必須只有一個已驗證 APK')
    run(['gh','release','upload',tag,'--repo',REPOSITORY,*assets],cwd=repo,timeout=300)
    result = json.loads(run(['gh','release','view',tag,'--repo',REPOSITORY,'--json','assets,isDraft,url'],cwd=repo))
    expected = {Path(p).name for p in assets}
    if {p['name'] for p in result['assets']} != expected:
        raise ValueError('遠端附件不完整，已保留草稿，不公開')
    run(['gh','release','edit',tag,'--repo',REPOSITORY,'--draft=false'],cwd=repo)
    return result['url']


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--apk',required=True,type=Path)
    parser.add_argument('--previous',type=Path,help='已發布的相同套件 APK，用來核對更新相容性')
    parser.add_argument('--sdk',type=Path,default=Path(os.environ.get('ANDROID_HOME',str(Path.home()/'Library/Android/sdk'))))
    parser.add_argument('--output',required=True,type=Path)
    parser.add_argument('--repo',type=Path,default=Path(__file__).resolve().parents[2])
    parser.add_argument('--publish',action='store_true')
    parser.add_argument('--notes',type=Path)
    args = parser.parse_args(argv)
    tools = build_tools(args.sdk)
    info = metadata(args.apk,tools)
    previous = metadata(args.previous,tools) if args.previous else None
    validate(info,previous)
    commit = run(['git','rev-parse','HEAD'],cwd=args.repo).strip()
    target = stage(args.apk,args.output,info,commit)
    print(json.dumps(dict(artifact=str(target),version=info['version_name'],package=info['package'],update_compatible=previous is not None),ensure_ascii=False))
    if args.publish:
        if not args.previous or not args.notes or not args.notes.is_file():
            parser.error('公開前需要 --previous 及 --notes，核對更新與限制說明')
        print(publish(args.output,'v'+info['version_name']+'-qa',commit,args.notes,args.repo))
    return 0


if __name__=='__main__':
    try:
        raise SystemExit(main())
    except (OSError,ValueError,RuntimeError,subprocess.TimeoutExpired) as error:
        print('發布未完成：'+str(error),file=sys.stderr)
        raise SystemExit(1)
