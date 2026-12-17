"""Validate model fields before handing them to the existing review-only parser."""
import json
from datetime import date
from mobile_core import extract_events, _clock

FIELDS = ('title', 'date_text', 'start_time', 'end_time', 'location', 'recurrence_text')


def cloud_schema():
    return json.dumps({'type': 'object', 'properties': {'events': {
        'type': 'array', 'items': {'type': 'object',
            'properties': {name: {'type': ['string', 'null']} for name in FIELDS},
            'required': list(FIELDS), 'additionalProperties': False}}},
        'required': ['events'], 'additionalProperties': False})


def normalize_cloud_events(payload, reference):
    date.fromisoformat(reference)
    raw = json.loads(payload)
    if not isinstance(raw, dict) or set(raw) != {'events'} or not isinstance(raw['events'], list):
        raise ValueError('雲端回傳格式不完整，請改用離線辨識或重試')
    if len(raw['events']) > 30:
        raise ValueError('雲端回傳活動過多，請裁切圖片後重試')
    result, texts = [], []
    for item in raw['events']:
        if not isinstance(item, dict) or set(item) != set(FIELDS):
            raise ValueError('雲端回傳缺少必要欄位')
        values = {}
        for field in FIELDS:
            value = item[field]
            if value is not None and not isinstance(value, str):
                raise ValueError('雲端欄位型別錯誤')
            if value is not None and len(value) > 2000:
                raise ValueError('雲端欄位過長')
            values[field] = ' '.join((value or '').split())
        # Date parsing must use date evidence only. Do not let title/location
        # content inject additional dates into the date parser.
        evidence = values['date_text']
        parsed = json.loads(extract_events(evidence, reference))['events']
        if len(parsed) != 1:
            raise ValueError('同一活動有多個不明確日期，請裁切或手動確認')
        event = parsed[0]
        event['notes'] = [note for note in event.get('notes', []) if '地點' not in note]
        event['title'] = values['title']
        event['location'] = values['location']
        event['location_inferred'] = False
        for field in ('start_time', 'end_time'):
            try:
                event[field] = _clock(values[field]) or ''
            except ValueError:
                event[field] = ''
                event['notes'].append('雲端時間格式不完整，請對照原圖確認')
        if values['recurrence_text'] and event.get('end_date'):
            recurrence = json.loads(extract_events(evidence+'\n'+values['recurrence_text'], reference))['events'][0]
            event['weekdays'] = recurrence.get('weekdays', '')
        elif values['recurrence_text']:
            event['notes'].append('圖片可能有重複規則，請手動確認日期範圍')
        source = '\n'.join([values['title'], evidence, values['recurrence_text'],
                            '時間: '+values['start_time']+' '+values['end_time'],
                            '地點: '+values['location']])
        event['source_text'] = source
        event['extraction_mode'] = 'cloud_multimodal'
        event['needs_review'] = True
        event['notes'].append('雲端AI依圖片擷取，仍需核對原圖；年份可能由系統推定')
        result.append(event)
        texts.append(source)
    return json.dumps({'events': result, 'text': '\n\n'.join(texts),
                       'extraction_mode': 'cloud_multimodal'}, ensure_ascii=False)
