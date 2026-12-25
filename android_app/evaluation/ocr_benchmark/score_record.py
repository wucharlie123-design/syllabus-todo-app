from pathlib import Path
import json,subprocess,importlib.util,unicodedata,re,sys
root=Path(__file__).resolve().parents[2]
parser=root/'app/src/main/python/mobile_core.py'
spec=importlib.util.spec_from_file_location('score_core',parser);core=importlib.util.module_from_spec(spec);spec.loader.exec_module(core)
manifest=json.loads((root/'evaluation/ocr_benchmark/cases.json').read_text());expected={Path(c['image']).name:c for c in manifest}
def norm(v):return re.sub(r'\s+','',unicodedata.normalize('NFKC',str(v or '')))
record=Path(sys.argv[1])
rows=json.loads(record.read_text())
out=[]
for r in rows:
 e=expected[r['image']];item={'id':e['id'],'split':e['split'],'expected':e['expected'],'phone_ms':r['ms']}
 for mode,text in [('before',r['baseline']),('after',r['text'])]:
  events=json.loads(core.extract_events(text,'2026-11-23'))['events']
  actual=events[0] if events else {}
  fields={k:norm(actual.get(k))==norm(v) for k,v in e['expected'].items()}
  item[mode]={'text':text,'event':actual,'fields':fields,'field_correct':sum(fields.values()),'event_count':len(events),'fully_correct':all(fields.values()) and len(events)==1}
 out.append(item)
 print(item['id'],'before',item['before']['field_correct'],'after',item['after']['field_correct'],'title:',item['after']['event'].get('title'),'; location:',item['after']['event'].get('location'))
summary={}
for split in sorted({r['split'] for r in out}):
 cases=[r for r in out if r['split']==split]
 summary[split]={'images':len(cases)}
 for mode in ['before','after']:
  summary[split][mode]={'correct_fields':sum(c[mode]['field_correct'] for c in cases),'total_fields':len(cases)*5,'fully_correct_events':sum(c[mode]['fully_correct'] for c in cases),'total_events':len(cases)}
print(json.dumps(summary,ensure_ascii=False))
record.with_suffix('.scored.json').write_text(json.dumps({'summary':summary,'cases':out},ensure_ascii=False,indent=2))
