"""Conservative local language-byte estimate and optional live GitHub result.

GitHub's Linguist remains authoritative. This estimator includes handwritten
source/tests and the Gradle launch scripts; it never marks Kotlin as generated
or adds exclusions to make Python appear larger. Only normal Git ignore rules
apply. The report states its scope and does not claim to reproduce Linguist.
"""
import argparse
import collections
import json
import subprocess
from pathlib import Path

EXTENSIONS = {'.py':'Python','.kt':'Kotlin','.kts':'Kotlin','.java':'Java',
              '.sh':'Shell','.command':'Shell','.bat':'Batchfile','.ps1':'PowerShell',
              '.js':'JavaScript','.ts':'TypeScript','.tsx':'TypeScript',
              '.jsx':'JavaScript','.html':'HTML','.css':'CSS','.scss':'SCSS',
              '.c':'C','.h':'C','.cpp':'C++','.hpp':'C++','.go':'Go',
              '.rs':'Rust','.swift':'Swift','.rb':'Ruby','.gradle':'Groovy'}


def breakdown(values):
    total=sum(values.values())
    return {'total_bytes':total,'languages':{
        name:{'bytes':amount,'percent':round(100*amount/total,3) if total else 0.}
        for name,amount in sorted(values.items(),key=lambda item:(-item[1],item[0]))}}


def local_report(repo):
    repo=Path(repo)
    result=subprocess.run(['git','ls-files','--cached','--others','--exclude-standard','-z'],
                          cwd=repo,capture_output=True,check=True)
    names=set(result.stdout.decode('utf-8').split('\0'))
    counts=collections.Counter()
    files=collections.Counter()
    for name in names:
        if not name:
            continue
        path=repo/name
        if not path.is_file() or path.is_symlink():
            continue
        language=EXTENSIONS.get(path.suffix.lower())
        if path.name=='gradlew':
            language='Shell'
        if language:
            counts[language]+=path.stat().st_size
            files[language]+=1
    return dict(source='local_extension_estimate',authoritative=False,
                scope='Git tracked plus untracked nonignored source; includes tests and Gradle wrapper scripts',
                excluded_types='data, images, XML resources, documents, build output and ignored files',
                file_counts=dict(sorted(files.items())),**breakdown(counts))


def remote_report(repository):
    result=subprocess.run(['gh','api','repos/'+repository+'/languages'],capture_output=True,
                          text=True,timeout=20,check=True)
    values=json.loads(result.stdout)
    if not isinstance(values,dict) or any(type(value) is not int or value<0 for value in values.values()):
        raise ValueError('GitHub 語言資料格式錯誤')
    return dict(source='github_languages_api',authoritative=True,
                repository=repository,scope='GitHub default branch / current Linguist cache',**breakdown(values))


def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo',type=Path,default=Path(__file__).resolve().parents[2])
    parser.add_argument('--github',help='選填 owner/repo；失敗時不冒充遠端結果')
    parser.add_argument('--output',type=Path)
    args=parser.parse_args(argv)
    report={'local':local_report(args.repo)}
    if args.github:
        try:
            report['github']=remote_report(args.github)
        except (OSError,ValueError,subprocess.SubprocessError) as error:
            report['github']={'available':False,'error_type':type(error).__name__}
    value=json.dumps(report,ensure_ascii=False,indent=2)+'\n'
    if args.output:
        args.output.parent.mkdir(parents=True,exist_ok=True)
        args.output.write_text(value,encoding='utf-8')
    print(value,end='')
    return 0


if __name__=='__main__':
    raise SystemExit(main())
