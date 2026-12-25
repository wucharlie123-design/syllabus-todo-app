"""Calendar projections, RFC 5545 output and links; never changes source tasks."""
import json
import re
from datetime import datetime, timedelta, timezone


def core():
    import mobile_core
    return mobile_core


def initialize(conn):
    # Deliberately retain a link after task deletion, so a confirmed sync can
    # remove only the external copy previously created by this installation.
    conn.execute('''CREATE TABLE IF NOT EXISTS external_calendar_links (
        task_id INTEGER PRIMARY KEY, calendar_id INTEGER NOT NULL,
        event_id INTEGER NOT NULL, fingerprint TEXT NOT NULL)''')


def payload(path, task_id=0, include_completed=0):
    import planner_features
    planner_features.extend_open_series(path)
    with core()._db(path) as conn:
        rows = [dict(r) for r in conn.execute('SELECT * FROM tasks ORDER BY event_date,start_time,id')]
    live_ids = [r['id'] for r in rows]
    task_id = int(task_id)
    if task_id:
        rows = [r for r in rows if r['id'] == task_id]
        if not rows:
            raise ValueError('活動已不存在，請重新整理')
    elif not int(include_completed):
        rows = [r for r in rows if not r['completed']]
    if len(rows) > 5000:
        raise ValueError('場次超過5000筆，請先選擇單一活動匯出')
    events, issues = [], []
    for row in rows:
        try:
            for field in ('title', 'location', 'category'):
                if re.search(r'[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]', str(row.get(field) or '')):
                    raise ValueError('活動文字含不支援的控制字元，請先修正')
            day = core()._day(row['event_date'])
            start, end = core()._clock(row['start_time']), core()._clock(row['end_time'])
            if end and not start:
                raise ValueError('只有結束時間，請先補上開始時間')
            if start and end and end <= start:
                raise ValueError('結束時間必須晚於開始時間')
            item = {key: value for key, value in row.items() if key != 'source_text'}
            item.update(all_day=not bool(start), point_event=bool(start and not end))
            if start:
                item['start_local'] = f'{day.isoformat()}T{start}:00'
                item['end_local'] = f'{day.isoformat()}T{end}:00' if end else None
            else:
                item['start_date'] = day.isoformat()
                item['end_date'] = (day + timedelta(days=1)).isoformat()
            item['description'] = '\n'.join(filter(None, [
                '來自 SnaPlan', '分類：' + (row.get('category') or '個人活動'),
                '狀態：' + ('已完成' if row['completed'] else '待辦'),
                '此為已產生的一次重複場次' if row.get('series_id') else '',
                '原活動沒有提供結束時間；匯出為單點事件' if item['point_event'] else '',
                '原活動沒有提供時間；外部日曆以全天顯示' if item['all_day'] else ''
            ]))
            events.append(item)
        except (ValueError, TypeError) as error:
            issues.append(dict(id=row['id'], title=row['title'], message=str(error)))
    return core()._json(dict(events=events, issues=issues, live_task_ids=live_ids,
                             recurrence_mode='materialized_occurrences'))


def _text(value):
    return str(value or '').replace('\\', '\\\\').replace('\r\n', '\n').replace('\r', '\n').replace('\n', '\\n').replace(';', '\\;').replace(',', '\\,')


def _fold(line):
    parts, current = [], ''
    for char in line:
        if len((current + char).encode('utf-8')) > 75:
            parts.append(current)
            current = ' '
        current += char
    parts.append(current)
    return '\r\n'.join(parts)


def _utc(value):
    stamp = datetime.fromisoformat(value.replace('Z', '+00:00'))
    if stamp.tzinfo is None:
        raise ValueError('匯出時間缺少時區')
    return stamp.astimezone(timezone.utc).strftime('%Y%m%dT%H%M%SZ')


def render_ics(path, snapshot_json, namespace):
    if not re.fullmatch(r'[A-Za-z0-9-]{1,80}', namespace):
        raise ValueError('匯出識別格式錯誤')
    snapshot = json.loads(snapshot_json)
    events = snapshot['events']
    if not events or len(events) > 5000:
        raise ValueError('沒有可匯出的活動，或場次數量過多')
    lines = ['BEGIN:VCALENDAR', 'VERSION:2.0', 'PRODID:-//SnaPlan//Activities//ZH-TW',
             'CALSCALE:GREGORIAN', 'X-WR-CALNAME:SnaPlan']
    for event in events:
        task_id = int(event['id'])
        if task_id < 1:
            raise ValueError('活動識別錯誤')
        modified = datetime.fromtimestamp(int(event['updated_at']) / 1000, timezone.utc).strftime('%Y%m%dT%H%M%SZ')
        lines += ['BEGIN:VEVENT', f'UID:{namespace}-task-{task_id}@snaplan.local',
                  'DTSTAMP:' + modified, 'LAST-MODIFIED:' + modified]
        if event['all_day']:
            start = core()._day(event['start_date'])
            end = core()._day(event['end_date'])
            if end <= start:
                raise ValueError('全天活動結束日期錯誤')
            lines += ['DTSTART;VALUE=DATE:' + start.isoformat().replace('-', ''),
                      'DTEND;VALUE=DATE:' + end.isoformat().replace('-', '')]
        else:
            begin = _utc(event['start_utc'])
            lines.append('DTSTART:' + begin)
            if event.get('end_utc'):
                finish = _utc(event['end_utc'])
                if finish <= begin:
                    raise ValueError('結束時間必須晚於開始時間')
                lines.append('DTEND:' + finish)
        lines += ['SUMMARY:' + _text(event['title']), 'LOCATION:' + _text(event.get('location')),
                  'DESCRIPTION:' + _text(event['description']),
                  'CATEGORIES:' + _text(event.get('category') or '個人活動'),
                  'STATUS:CONFIRMED',
                  'TRANSP:' + ('TRANSPARENT' if event['completed'] else 'OPAQUE'),
                  'END:VEVENT']
    lines.append('END:VCALENDAR')
    return '\r\n'.join(_fold(line) for line in lines) + '\r\n'


def links(path):
    with core()._db(path) as conn:
        return core()._json([dict(r) for r in conn.execute('SELECT * FROM external_calendar_links ORDER BY task_id')])


def remember(path, item_json):
    item = json.loads(item_json)
    for key in ('task_id', 'calendar_id', 'event_id'):
        if type(item[key]) is not int or item[key] < 1:
            raise ValueError('日曆連結識別錯誤')
    if not re.fullmatch(r'[a-f0-9]{64}', item['fingerprint']):
        raise ValueError('日曆連結版本錯誤')
    with core()._db(path) as conn:
        if not conn.execute('SELECT 1 FROM tasks WHERE id=?', (item['task_id'],)).fetchone():
            raise ValueError('活動已被刪除，請重新同步')
        conn.execute('INSERT OR REPLACE INTO external_calendar_links VALUES(?,?,?,?)',
                     tuple(item[k] for k in ('task_id', 'calendar_id', 'event_id', 'fingerprint')))
    return core()._json(dict(ok=True))


def forget(path, task_id):
    with core()._db(path) as conn:
        conn.execute('DELETE FROM external_calendar_links WHERE task_id=?', (int(task_id),))
    return core()._json(dict(ok=True))


def disconnect(path):
    with core()._db(path) as conn:
        conn.execute('DELETE FROM external_calendar_links')
    return core()._json(dict(ok=True))
