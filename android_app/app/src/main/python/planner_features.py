"""Offline planner: review, recurrence, pairwise conflicts and confirmed commands."""
import calendar
import json
import re
import secrets
import time
import unicodedata
from datetime import date, datetime, timedelta


def core():
    import mobile_core
    return mobile_core


def initialize(conn):
    columns = {r[1] for r in conn.execute('PRAGMA table_info(tasks)')}
    for name, declaration in [('category', "TEXT NOT NULL DEFAULT '個人活動'"),
                              ('series_id', 'TEXT'), ('priority_rank', 'INTEGER NOT NULL DEFAULT 0')]:
        if name not in columns:
            conn.execute('ALTER TABLE tasks ADD COLUMN '+name+' '+declaration)
    conn.executescript('''
    CREATE TABLE IF NOT EXISTS event_series(id TEXT PRIMARY KEY, rule_json TEXT NOT NULL,
        template_json TEXT NOT NULL, stopped INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE IF NOT EXISTS planner_undo(token TEXT PRIMARY KEY, snapshot TEXT NOT NULL,
        expires INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS assistant_sessions(id TEXT PRIMARY KEY, state_json TEXT NOT NULL);
    ''')


def _tasks(path):
    with core()._db(path) as conn:
        return [dict(r) for r in conn.execute('SELECT * FROM tasks ORDER BY event_date,start_time,id')]


def _overlap(a, b):
    if a['event_date'] != b['event_date'] or a['id'] == b['id']:
        return 0
    if a.get('completed') or b.get('completed'):
        return 0
    if not all(x.get('start_time') and x.get('end_time') for x in (a, b)):
        return 0
    start = max(a['start_time'], b['start_time'])
    end = min(a['end_time'], b['end_time'])
    if start >= end:
        return 0
    def minutes(t):
        h, m = map(int, t.split(':')); return h*60+m
    return minutes(end)-minutes(start)


def enrich(path, rows):
    all_rows = _tasks(path)
    accepted_by_day, hidden = {}, {}
    by_day = {}
    for item in all_rows:
        by_day.setdefault(item['event_date'], []).append(item)
    # A rejected middle event cannot suppress a non-overlapping third event.
    for task in sorted(all_rows, key=lambda t: (-t['priority_rank'], t['id'])):
        accepted = accepted_by_day.setdefault(task['event_date'], [])
        blockers = [x for x in accepted if x['priority_rank'] > 0 and _overlap(x, task)]
        if blockers:
            hidden[task['id']] = blockers[0]['id']
        else:
            accepted.append(task)
    with core()._db(path) as conn:
        series = {r['id']: json.loads(r['rule_json']) for r in conn.execute('SELECT * FROM event_series')}
    for row in rows:
        row['hidden_by'] = hidden.get(row['id'])
        row['conflicts'] = [dict(id=t['id'], title=t['title'], event_date=t['event_date'],
                                 start_time=t['start_time'], end_time=t['end_time'],
                                 overlap_minutes=_overlap(row, t))
                            for t in by_day.get(row['event_date'], []) if _overlap(row, t)]
        row['uncertain_count'] = sum(1 for t in by_day.get(row['event_date'], []) if t['id'] != row['id']
            and t['event_date'] == row['event_date'] and not t['completed'] and not row['completed']
            and not all(x.get('start_time') and x.get('end_time') for x in (row, t)))
        row['is_priority'] = row['priority_rank'] > 0 and not row['hidden_by']
        row['recurrence'] = series.get(row.get('series_id'))
    return rows


def list_tasks(path):
    extend_open_series(path)
    return core()._json(enrich(path, json.loads(core().list_tasks(path))))


def get_task(path, task_id):
    value = json.loads(core().get_task(path, task_id))
    return core()._json(enrich(path, [value])[0] if value else None)


def weekly_schedule(path, reference_date=None):
    """Project active fixed recurrences into weekdays, without a selected calendar week.

    Each series/weekday appears once, linked to its next unfinished real occurrence.
    Dates and reminder records are retained; this projection never creates fake dates.
    Monthly and single activities belong to the calendar rather than a fixed week.
    """
    today = date.fromisoformat(reference_date) if reference_date else date.today()
    extend_open_series(path)
    with core()._db(path) as conn:
        active = {row['id']: json.loads(row['rule_json'])
                  for row in conn.execute('SELECT id,rule_json FROM event_series WHERE stopped=0')}
    slots = {}
    for task in _tasks(path):
        rule = active.get(task.get('series_id'))
        if not rule or rule['frequency'] not in ('weekly', 'daily'):
            continue
        if task['event_date'] < today.isoformat() or task['completed']:
            continue
        weekday = date.fromisoformat(task['event_date']).isoweekday()
        if rule['frequency'] == 'weekly' and weekday not in rule['weekdays']:
            continue
        key = (task['series_id'], weekday)
        if key not in slots:
            slots[key] = dict(task, display_weekday=weekday, recurrence=rule)
    return core()._json(sorted(slots.values(), key=lambda t: (
        t['display_weekday'], t.get('start_time') or '', t['title'], t['id'])))


def _rule(payload):
    mode = payload.get('activity_type', 'single')
    if mode not in ('single', 'repeat'):
        raise ValueError('請選擇單次或重複活動')
    if mode == 'single':
        return None
    start = core()._day(payload.get('date'))
    frequency = payload.get('frequency', 'weekly')
    if frequency not in ('daily', 'weekly', 'monthly'):
        raise ValueError('重複頻率請選每天、每週或每月')
    raw = payload.get('weekdays') or []
    if isinstance(raw, str):
        raw = [int(x) for x in raw.split(',') if x.strip()]
    days = sorted(set(raw))
    if any(type(x) is not int or x not in range(1, 8) for x in days):
        raise ValueError('重複星期格式不正確')
    if frequency == 'weekly' and not days:
        raise ValueError('請至少選擇一個星期')
    ending = payload.get('ending', 'until')
    until, count = None, None
    if ending == 'until':
        until = core()._day(payload.get('repeat_until') or payload.get('end_date'))
        if until < start or (until-start).days > 365:
            raise ValueError('結束日期需晚於開始，且單次設定最多366天')
    elif ending == 'count':
        try: count = int(payload.get('repeat_count', 0))
        except (TypeError, ValueError): raise ValueError('請填有效的重複次數') from None
        if count < 1 or count > 366:
            raise ValueError('重複次數需在1至366次之間')
    elif ending != 'never':
        raise ValueError('請選擇結束條件')
    return dict(start=start.isoformat(), frequency=frequency, weekdays=days,
                ending=ending, until=until.isoformat() if until else None, count=count)


def _dates(rule, horizon=None):
    start = date.fromisoformat(rule['start'])
    limit = date.fromisoformat(rule['until']) if rule.get('until') else start+timedelta(days=366*31)
    if rule['ending'] == 'never':
        limit = max(start, date.today())+timedelta(days=365) if horizon is None else horizon
    current = max(start, date.today()) if rule["ending"] == "never" else start
    result = []
    while current <= limit:
        match = rule['frequency'] == 'daily' or (rule['frequency'] == 'weekly' and current.isoweekday() in rule['weekdays']) or (
            rule['frequency'] == 'monthly' and current.day == min(start.day, calendar.monthrange(current.year, current.month)[1]))
        if match:
            result.append(current.isoformat())
            if rule.get('count') and len(result) >= rule['count']:
                break
        current += timedelta(days=1)
    if not result:
        raise ValueError('日期範圍沒有符合規則的活動')
    return result


def _payload_rows(payload):
    rule = _rule(payload)
    if not rule:
        clean = dict(payload, weekdays='', expand_range=bool(payload.get('end_date')))
        rows = core()._validated(clean)
        return rows, None
    clean = dict(payload, end_date='', weekdays='', expand_range=False)
    row = core()._validated(clean)[0]
    return [(row[0], day, *row[2:]) for day in _dates(rule)], rule


def preview_event(path, payload_json, task_id=0):
    payload = json.loads(payload_json)
    rows, rule = _payload_rows(dict(payload, confirmed=True))
    existing = _tasks(path)
    task_id = int(task_id or 0)
    old = next((t for t in existing if t['id'] == task_id), None)
    exclude = {task_id}
    if old and payload.get('scope') == 'future' and old['series_id']:
        exclude.update(t['id'] for t in existing if t['series_id'] == old['series_id'] and t['event_date'] >= old['event_date'])
    found, uncertain = [], set()
    for row in rows:
        candidate = dict(id=-1, event_date=row[1], start_time=row[2], end_time=row[3], completed=0)
        for task in existing:
            if task['id'] in exclude or task['completed'] or task['event_date'] != row[1]: continue
            overlap = _overlap(candidate, task)
            if overlap:
                found.append(dict(id=task['id'], title=task['title'], date=task['event_date'],
                                  start_time=task['start_time'], end_time=task['end_time'], overlap_minutes=overlap))
            elif not all(x.get('start_time') and x.get('end_time') for x in (candidate, task)):
                uncertain.add(task['id'])
    return core()._json(dict(conflicts=found, uncertain_count=len(uncertain), occurrence_count=len(rows), recurrence=rule))


def save_event(path, payload_json, task_id=0):
    payload = json.loads(payload_json)
    rows, rule = _payload_rows(payload)
    category = str(payload.get('category') or '個人活動').strip()[:80]
    if not category: raise ValueError('請選擇行事曆分類')
    task_id = int(task_id or 0)
    now = int(time.time()*1000)
    ids, cancelled = [], []
    with core()._db(path) as conn:
        conn.execute('BEGIN IMMEDIATE')
        old = conn.execute('SELECT * FROM tasks WHERE id=?', (task_id,)).fetchone() if task_id else None
        if task_id and old is None: raise ValueError('這項活動已不存在，請重新確認')
        future = bool(old and payload.get('scope') == 'future' and old['series_id'])
        if future:
            affected = [r[0] for r in conn.execute('SELECT id FROM tasks WHERE series_id=? AND event_date>=?', (old['series_id'], old['event_date']))]
            for tid in affected:
                cancelled += [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (tid,))]
                conn.execute('DELETE FROM tasks WHERE id=?', (tid,))
            # Stop old rolling rule; earlier occurrences stay untouched.
            conn.execute('UPDATE event_series SET stopped=1 WHERE id=?', (old['series_id'],))
        if old and not future and not rule:
            if len(rows) != 1: raise ValueError('只修改這次時請保留單日，或選擇這次及後續')
            row = rows[0]
            if (old['event_date'], old['start_time'], old['end_time']) != row[1:4]:
                cancelled = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (task_id,))]
                conn.execute('UPDATE reminders SET cancelled=1 WHERE task_id=? AND delivered=0', (task_id,))
            rank = 0 if (old['event_date'],old['start_time'],old['end_time']) != row[1:4] else old['priority_rank']
            conn.execute('UPDATE tasks SET title=?,event_date=?,start_time=?,end_time=?,location=?,source_text=?,category=?,updated_at=?,priority_rank=? WHERE id=?', (*row, category, now, rank, task_id))
            ids = [task_id]
        else:
            if old and not future:
                cancelled = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (task_id,))]
                conn.execute('DELETE FROM tasks WHERE id=?', (task_id,))
            if rule and rule['ending'] == 'never':
                rule['generated_until'] = (max(date.fromisoformat(rule['start']), date.today())+timedelta(days=365)).isoformat()
            sid = secrets.token_hex(12) if rule else None
            if sid:
                conn.execute('INSERT INTO event_series(id,rule_json,template_json) VALUES(?,?,?)', (sid, json.dumps(rule), json.dumps(dict(payload, category=category))))
            for row in rows:
                cur = conn.execute('INSERT INTO tasks(title,event_date,start_time,end_time,location,source_text,created_at,updated_at,category,series_id) VALUES(?,?,?,?,?,?,?,?,?,?)', (*row, now, now, category, sid))
                ids.append(cur.lastrowid)
    return core()._json(dict(task_ids=ids, cancelled_reminders=cancelled))


def extend_open_series(path):
    # Continuous rules generate a moving year of occurrences; retain exceptions/deletions
    # with a watermark so they are not recreated on the next refresh.
    with core()._db(path) as conn:
        for series in conn.execute('SELECT * FROM event_series WHERE stopped=0').fetchall():
            rule = json.loads(series['rule_json'])
            if rule['ending'] != 'never': continue
            template = json.loads(series['template_json'])
            last = rule.get('generated_until', '')
            horizon = max(date.fromisoformat(rule['start']), date.today())+timedelta(days=365)
            if last >= horizon.isoformat(): continue
            existing = {r[0] for r in conn.execute('SELECT event_date FROM tasks WHERE series_id=?', (series['id'],))}
            row = core()._validated(dict(template, end_date='', weekdays='', confirmed=True, expand_range=False))[0]
            now = int(time.time()*1000)
            for day in _dates(rule, horizon):
                if day <= last or day in existing: continue
                conn.execute('INSERT INTO tasks(title,event_date,start_time,end_time,location,source_text,created_at,updated_at,category,series_id) VALUES(?,?,?,?,?,?,?,?,?,?)', (row[0], day, *row[2:], now, now, template.get('category', '個人活動'), series['id']))
            rule['generated_until'] = horizon.isoformat()
            conn.execute('UPDATE event_series SET rule_json=? WHERE id=?', (json.dumps(rule), series['id']))


def set_priority(path, task_id, scope="one"):
    task_id = int(task_id)
    with core()._db(path) as conn:
        row = conn.execute('SELECT * FROM tasks WHERE id=?', (task_id,)).fetchone()
        if row is None or row['completed']: raise ValueError('請選尚未完成的活動')
        rank = conn.execute('SELECT COALESCE(MAX(priority_rank),0)+1 FROM tasks').fetchone()[0]
        if scope == 'future' and row['series_id']:
            conn.execute('UPDATE tasks SET priority_rank=?,updated_at=? WHERE series_id=? AND event_date>=? AND completed=0', (rank, int(time.time()*1000), row['series_id'], row['event_date']))
        else:
            conn.execute('UPDATE tasks SET priority_rank=?,updated_at=? WHERE id=?', (rank, int(time.time()*1000), task_id))
    return core()._json({'ok': True})


def clear_priority(path, task_id):
    tasks = _tasks(path)
    selected = next((t for t in tasks if t['id'] == int(task_id)), None)
    if not selected: raise ValueError('活動不存在')
    ids = [selected['id']]+[t['id'] for t in tasks if _overlap(selected,t)]
    with core()._db(path) as conn:
        for tid in ids: conn.execute('UPDATE tasks SET priority_rank=0 WHERE id=?', (tid,))
    return core()._json({'ok':True})


def delete_event(path, task_id, scope='one', expected_json=''):
    cancelled, snapshot = [], []
    with core()._db(path) as conn:
        conn.execute('BEGIN IMMEDIATE')
        old = conn.execute('SELECT * FROM tasks WHERE id=?', (int(task_id),)).fetchone()
        if not old: raise ValueError('活動已不存在')
        if expected_json:
            expected = json.loads(expected_json)
            if any(old[k] != v for k,v in expected.items() if k in old.keys()):
                raise ValueError('活動內容已變更，請重新確認')
        if scope not in ('one', 'future'): raise ValueError('刪除範圍不正確')
        rows = conn.execute('SELECT * FROM tasks WHERE series_id=? AND event_date>=?', (old['series_id'], old['event_date'])).fetchall() if scope == 'future' and old['series_id'] else [old]
        series_snapshot = None
        if old['series_id']:
            series = conn.execute('SELECT * FROM event_series WHERE id=?', (old['series_id'],)).fetchone()
            if series:
                series_snapshot = dict(series)
                rule = json.loads(series['rule_json'])
                # Establish the current watermark before deleting one occurrence.
                rule['generated_until'] = max(rule.get('generated_until',''), max(_dates(rule)))
                conn.execute('UPDATE event_series SET rule_json=?,stopped=? WHERE id=?', (json.dumps(rule), 1 if scope=='future' else series['stopped'], old['series_id']))
        for row in rows:
            snapshot.append(dict(row))
            cancelled += [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (row['id'],))]
            conn.execute('DELETE FROM tasks WHERE id=?', (row['id'],))
        token = secrets.token_urlsafe(24)
        conn.execute('INSERT INTO planner_undo VALUES(?,?,?)', (token, json.dumps(dict(tasks=snapshot, series=series_snapshot)), int(time.time())+600))
    return core()._json(dict(cancelled_reminders=cancelled, undo_token=token, deleted_count=len(snapshot)))


def undo_delete(path, token):
    with core()._db(path) as conn:
        conn.execute('BEGIN IMMEDIATE')
        item = conn.execute('SELECT * FROM planner_undo WHERE token=?', (str(token),)).fetchone()
        if not item or item['expires'] < time.time(): raise ValueError('復原期限已過，請重新新增活動')
        data = json.loads(item['snapshot'])
        for row in data['tasks']:
            keys = list(row)
            conn.execute('INSERT INTO tasks('+','.join(keys)+') VALUES('+','.join('?' for _ in keys)+')', tuple(row[k] for k in keys))
        if data['series']:
            old = data['series']
            conn.execute('UPDATE event_series SET stopped=?,rule_json=? WHERE id=?', (old['stopped'], old['rule_json'], old['id']))
        conn.execute('DELETE FROM planner_undo WHERE token=?', (str(token),))
    return core()._json({'ok':True, 'message':'活動已復原；提醒需重新設定。'})


_NUMBERS = dict(zip('零一二三四五六七八九',range(10)))
def _number(value):
    if value.isdigit(): return int(value)
    if value == '兩': return 2
    if '十' in value:
        a,b = value.split('十',1); return (_NUMBERS.get(a,1)*10)+_NUMBERS.get(b,0)
    return _NUMBERS.get(value, -1)


def _parse_day(text, today):
    spans=[]; first=last=None
    match = re.search(r'(?<!\d)(\d{4})[-/年](\d{1,2})[-/月](\d{1,2})日?',text)
    if match:
        first=date(*map(int,match.groups()));spans.append(match.span());last=first
    else:
        match = re.search(r'(?<!\d)(\d{1,2})[月/](\d{1,2})日?',text)
        if match:
            first=date(today.year,*map(int,match.groups()))
            if first<today: first=date(today.year+1,first.month,first.day)
            spans.append(match.span());last=first
    if first: return first,last,spans
    for phrase,offset in [('大後天',3),('後天',2),('明天',1),('今天',0)]:
        if phrase in text:
            at=text.index(phrase);first=today+timedelta(days=offset);return first,first,[(at,at+len(phrase))]
    match=re.search(r'(下週|下周|下星期|本週|這週|週|周|星期)([一二三四五六日天])?',text)
    if match:
        monday=today-timedelta(days=today.weekday())
        if match.group(1).startswith('下'): monday+=timedelta(days=7)
        if match.group(2):
            wd='一二三四五六日'.index(match.group(2).replace('天','日'))
            first=monday+timedelta(days=wd)
            if not match.group(1).startswith(('下','本','這')) and first<today:first+=timedelta(days=7)
            return first,first,[match.span()]
        return monday,monday+timedelta(days=6),[match.span()]
    return None,None,[]


def _command_time(text):
    spans=[];times=[]
    pattern=r'(上午|早上|中午|下午|晚上)?\s*([0-9一二三四五六七八九十兩]{1,3})(?::([0-9]{2})|點(半|[0-9一二三四五六七八九十]{1,3}分?)?)'
    period=''
    for match in re.finditer(pattern,text):
        if match.group(1):period=match.group(1)
        h=_number(match.group(2)); minute=int(match.group(3)) if match.group(3) else (30 if match.group(4)=='半' else _number((match.group(4) or '零').rstrip('分')))
        if period in ('下午','晚上') and 1<=h<12:h+=12
        if period=='中午' and 1<=h<11:h+=12
        if period in ('上午','早上') and h==12:h=0
        if h not in range(24) or minute not in range(60):raise ValueError('時間無法確認，請用例如 15:00–17:00')
        times.append(f'{h:02}:{minute:02}');spans.append(match.span())
    if len(times)>2:raise ValueError('有多組時間，請分次新增活動')
    return times,spans


_CREATE_COMMAND = re.compile(
    r'^(?:(?:我想要|我想|我要|想要|想|請幫我|請|幫我|(?:可不可以|可以|能不能|能否)(?:幫我)?)\s*)?'
    r'(?:新增|建立|添加)\s*'
)
_OPTIONAL_EMPTY = re.compile(r'^(?:先)?(?:不指定(?:時間|地點)?|不填(?:時間|地點)?|略過|跳過|不用|沒有(?:地點|時間)?|(?:還)?不知道|(?:還)?不確定|未定|地點未定|時間未定)[。.!！]?$')


def _create_body(text):
    """Recognize an explicit create request, including polite/natural lead-ins."""
    match = _CREATE_COMMAND.match(text)
    if not match:
        return None
    body = text[match.end():].strip(' \t，,。:：?？')
    generic = r'(?:一[個項筆](?:新(?:的)?)?|新(?:的)?)?(?:活動|行程|待辦)'
    if re.fullmatch(generic + r'(?:可以嗎|好嗎|嗎)?', body):
        return ''
    body = re.sub('^'+generic + r'(?=$|[，,：:\s]|今天|明天|後天|大後天|(?:下|本|這)?(?:週|周|星期)|[0-9])', '', body, count=1)
    return body.lstrip(' \t，,：:')


def _create_parts(body, today):
    day, last, day_spans = _parse_day(body, today)
    clock, clock_spans = _command_time(body)
    cleaned = body
    for left, right in sorted(day_spans + clock_spans, reverse=True):
        cleaned = cleaned[:left] + ' ' + cleaned[right:]
    location = ''
    loc = re.search(r'(?:地點(?:是|為)?[:：]?|在)(.+)$', cleaned)
    if loc:
        location = loc.group(1).strip(); cleaned = cleaned[:loc.start()]
    title = cleaned.strip(' \t，,。到至~-–')
    title = re.sub(r'^(?:活動名稱(?:是|為|叫)?|名稱(?:是|為)?|(?:活動)?叫(?:做)?|名字(?:是|叫)?)[:：\s]*', '', title).strip()
    return dict(title=title, date=day.isoformat() if day and day == last else '',
                start_time=clock[0] if clock else '', end_time=clock[1] if len(clock)>1 else '',
                location=location), bool(day and day != last)


def _guided_question(state):
    draft = state['draft']; answered = state['answered']
    for field, question in (
        ('title', '可以，活動名稱是什麼？也可以一次告訴我日期、時間與地點。'),
        ('date', '想安排在哪一天？例如「明天」或「2027/4/23」。'),
        ('time', '活動在幾點？可以說「下午3點到5點」，或「不指定時間」。'),
        ('location', '活動在哪裡？也可以說「不填地點」。'),
    ):
        if (field in ('title', 'date') and not draft.get(field)) or (field not in ('title', 'date') and field not in answered):
            state['awaiting'] = field
            return question + '\n目前只在整理資料，尚未儲存。', 'clarify'
    state['awaiting'] = ''
    return '資訊整理好了，請核對下方草稿；按「確認加入」才會儲存。', 'draft'


def _guided_reply(state, text, today):
    """Fill explicit details only; optional skips never invent a time or location."""
    draft = state['draft']; waiting = state.get('awaiting', 'title')
    if _OPTIONAL_EMPTY.fullmatch(text):
        if waiting in ('title', 'date'):
            return ('活動名稱和日期需要確認，才能建立行程。\n' + _guided_question(state)[0], 'clarify')
        draft['start_time' if waiting == 'time' else 'location'] = ''
        if waiting == 'time': draft['end_time'] = ''
        state['answered'] = sorted(set(state['answered']) | {waiting})
        return _guided_question(state)
    if text in ('好', '好的', '可以', '嗯', '對', '確認', '儲存', '加入'):
        return _guided_question(state)
    if waiting == 'location':
        location = re.sub(r'^(?:地點(?:是|為)?[:：]?|在)\s*', '', text).strip()
        if not location: return _guided_question(state)
        draft['location'] = location
        state['answered'] = sorted(set(state['answered']) | {'location'})
        return _guided_question(state)
    if re.search(r'每週|每周|每天|每月', text):
        return '重複活動請在草稿確認頁切換「重複活動」，設定星期與結束條件。\n' + _guided_question(state)[0], 'clarify'
    parts, range_only = _create_parts(text, today)
    for key in ('date', 'start_time', 'end_time', 'location'):
        if parts[key]: draft[key] = parts[key]
    answered = set(state['answered'])
    if parts['start_time']: answered.add('time')
    if parts['location']: answered.add('location')
    if waiting == 'title' and parts['title']:
        draft['title'] = parts['title']
    state['answered'] = sorted(answered)
    message, kind = _guided_question(state)
    if range_only: message = '請指定確切哪一天，不能只提供整週。\n' + message
    return message, kind


def assistant(path, text, session_id='', reference_date=''):
    text=unicodedata.normalize('NFKC',str(text)).strip()[:2000]
    today=date.fromisoformat(reference_date) if reference_date else date.today()
    sid=session_id or secrets.token_urlsafe(16)
    with core()._db(path) as conn:
        old=conn.execute('SELECT state_json FROM assistant_sessions WHERE id=?',(sid,)).fetchone()
    state=json.loads(old[0]) if old else {}
    response={'session_id':sid, 'kind':'message'}
    def finish(message, **fields):
        response.update(message=message,**fields)
        with core()._db(path) as conn:
            conn.execute('INSERT OR REPLACE INTO assistant_sessions VALUES(?,?)',(sid,json.dumps(state,ensure_ascii=False)))
        return core()._json(response)
    if text in ('取消','重新開始','取消新增','取消這次操作','先不要','不要了','先不用','算了'):
        state={};return finish('已取消，沒有變更任何活動。')
    if text == '確認刪除':
        if state.get('kind')!='delete':return finish('目前沒有待確認的刪除操作。')
        selected=json.loads(core().get_task(path,state['id']))
        if not selected or selected['updated_at']!=state['updated_at']:
            state={};return finish('活動內容已變更，請重新查詢後再刪除。')
        expected = state.get('expected', {})
        if any(selected.get(k) != v for k,v in expected.items()):
            state={};return finish('活動內容已變更，請重新查詢後再刪除。')
        result=json.loads(delete_event(path,state['id'],state.get('scope','one'),json.dumps(expected)))
        state={};return finish('已刪除活動，10分鐘內可復原；原提醒需重新設定。',kind='deleted',**result)
    if state.get('kind') == 'delete':
        state = {}
    create_body = _create_body(text)
    new_command = bool(re.match(r'^(?:我想|我要|請|幫我)?(?:刪除|查詢|查看|查一下)', text) or re.search(r'有什麼行程|有哪些待辦|有哪些行程|有空嗎|查看撞期', text))
    if state.get('kind') == 'create' and state.get('mode') == 'guided':
        if create_body is None and not new_command:
            try:
                message, kind = _guided_reply(state, text, today)
            except ValueError:
                return finish('日期或時間無法確認，請再說明一次，例如「明天下午3點」。尚未儲存。', kind='clarify')
            return finish(message, kind=kind, draft=state['draft'])
        state = {}
    try:
        start,end,spans=_parse_day(text,today)
        times,time_spans=_command_time(text)
    except ValueError as error:
        return finish('日期或時間無法確認：'+str(error))
    tasks=json.loads(list_tasks(path))
    if state.get('kind')=='create' and create_body is None and not re.match(r'^(新增|建立|刪除|查詢|查看|取消)',text) and not re.search(r'行程|安排|有空|撞期',text):
        draft=state['draft']
        if start:draft['date']=start.isoformat()
        if times:draft['start_time']=times[0]
        if len(times)>1:draft['end_time']=times[1]
        if not start and not times and not draft.get('title'):draft['title']=text
        elif not start and not times:
            return finish('請補充日期或時間，或點「編輯草稿」修改其他欄位。',kind='draft',draft=draft)
        state={'kind':'create','draft':draft}
        return finish('請確認活動資訊，尚未儲存。',kind='draft',draft=draft)
    if create_body is not None:
        body = create_body
        if not body:
            draft=dict(title='',date='',start_time='',end_time='',location='',activity_type='single',category='個人活動',source_text=text)
            state={'kind':'create','mode':'guided','draft':draft,'answered':[]}
            message, kind = _guided_question(state)
            return finish(message, kind=kind, draft=draft)
        if not text.startswith(('新增','建立','添加')) and not re.search(r'每週|每周|每天|每月', body):
            parts, range_only = _create_parts(body, today)
            draft=dict(parts,activity_type='single',category='個人活動',source_text=text)
            state={'kind':'create','mode':'guided','draft':draft,'answered':[]}
            if parts['start_time']: state['answered'].append('time')
            if parts['location']: state['answered'].append('location')
            message, kind = _guided_question(state)
            if range_only: message = '請指定確切哪一天，不能只提供整週。\n' + message
            return finish(message,kind=kind,draft=draft)
        try:
            day,_,day_spans=_parse_day(body,today);clock,clock_spans=_command_time(body)
        except ValueError:return finish('日期或時間無法確認，請重試或手動新增。')
        cleaned=body
        for left,right in sorted(day_spans+clock_spans,reverse=True):cleaned=cleaned[:left]+' '+cleaned[right:]
        location=''
        loc=re.search(r'(?:地點[:：]?|在)(.+)$',cleaned)
        if loc:location=loc.group(1).strip();cleaned=cleaned[:loc.start()]
        title=cleaned.strip(' \t，,。到至~-–')
        # Do not claim to parse recurrence without an explicit rule editor.
        if re.search(r'每週|每周|每天|每月',body):return finish('重複活動請用「新增每週活動」按鈕設定星期與結束條件。')
        draft=dict(title=title,date=day.isoformat() if day else '',start_time=clock[0] if clock else '',end_time=clock[1] if len(clock)>1 else '',location=location,activity_type='single',category='個人活動',source_text=text)
        state={'kind':'create','draft':draft}
        missing='請補充活動日期，例如「明天」。' if not day else ('請補充活動名稱。' if not title else '請核對下方草稿，按「確認加入」才會儲存。')
        return finish(missing,kind='draft',draft=draft)
    deleting=re.match(r'^(?:幫我)?刪除',text)
    querying=re.search(r'行程|活動|待辦|安排|有空|撞期|讀書會|分享會|查詢|查看|確認',text)
    if deleting or querying:
        query=re.sub(r'^(?:幫我)?(?:刪除|查詢|查看|確認)\s*','',text)
        query=text
        for left,right in sorted(spans+time_spans,reverse=True):query=query[:left]+' '+query[right:]
        query=re.sub(r'^(?:幫我)?(?:刪除|查詢|查看|確認)\s*','',query)
        query=re.sub(r'這次及後續|只刪這次|接下來|尚未完成|未完成|有哪些|有什麼|什麼|幾點|行程|活動|待辦|安排|有空嗎|有空|撞期|我的|的|嗎|下午|上午|晚上|早上|中午|[?？，,。~–—-]',' ',query).strip()
        matches=[t for t in tasks if (not start or start.isoformat()<=t['event_date']<=end.isoformat()) and (not query or query in t['title'])]
        if '接下來' in text:matches=[t for t in matches if t['event_date']>=today.isoformat()]
        if '未完成' in text or '待辦' in text:matches=[t for t in matches if not t['completed']]
        if '撞期' in text:matches=[t for t in matches if t['conflicts']]
        if '有空' in text:
            if not start:return finish('請指定日期，例如「明天下午有空嗎」。沒有資料不代表一定有空。')
            if times and len(times)==2:
                candidate=dict(id=-1,event_date=start.isoformat(),start_time=times[0],end_time=times[1],completed=0)
                matches=[t for t in matches if _overlap(candidate,t) or not(t['start_time'] and t['end_time'])]
        if deleting:
            if not query and not start:return finish('請指定活動名稱或日期，避免刪錯活動。')
            if len(matches)==1:
                t=matches[0];scope='future' if '這次及後續' in text else 'one'
                state={'kind':'delete','id':t['id'],'updated_at':t['updated_at'],'scope':scope,'expected':{k:t.get(k) for k in ('title','event_date','start_time','end_time','location','completed','category','series_id')}}
                return finish('請核對活動後按「確認刪除」。'+('本次會刪除這次及後續。' if scope=='future' else '只刪除這一筆。'),kind='delete',tasks=matches)
            return finish('找到多筆活動，請點選要刪除的項目。' if matches else '找不到符合的活動，沒有刪除任何資料。',kind='choose_delete',tasks=matches)
        return finish(('這段時間沒有已記錄活動；不代表沒有其他安排。' if '有空' in text else '沒有找到符合的活動。') if not matches else f'找到 {len(matches)} 項活動（包含月曆收起的撞期項目）。',kind='tasks',tasks=matches[:100],total=len(matches))
    return finish('我可離線查詢、新增、刪除行程。試試「明天有什麼行程」「新增明天15:00讀書會」「刪除明天的讀書會」。修改前都會請你確認。')


def assistant_select_delete(path, session_id, task_id, scope='one'):
    task=json.loads(core().get_task(path,int(task_id)))
    if not task:raise ValueError('活動不存在')
    if scope not in ('one','future'):raise ValueError('刪除範圍不正確')
    state={'kind':'delete','id':task['id'],'updated_at':task['updated_at'],'scope':scope,'expected':{k:task.get(k) for k in ('title','event_date','start_time','end_time','location','completed','category','series_id')}}
    with core()._db(path) as conn:
        conn.execute('INSERT OR REPLACE INTO assistant_sessions VALUES(?,?)',(session_id,json.dumps(state)))
    return core()._json(dict(kind='delete',session_id=session_id,message='確認刪除'+('這次及後續' if scope=='future' else '這一次')+'？',tasks=[task]))
