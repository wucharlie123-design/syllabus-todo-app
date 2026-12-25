"""On-device business logic. Standard-library Python only; no server or network."""
import json
import re
import sqlite3
import time
import unicodedata
from contextlib import contextmanager
from datetime import date, datetime, timedelta


def _json(value):
    return json.dumps(value, ensure_ascii=False)


@contextmanager
def _db(path):
    conn = sqlite3.connect(path, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute('PRAGMA foreign_keys=ON')
    try:
        yield conn
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def initialize(path):
    with _db(path) as conn:
        conn.executescript('''
        CREATE TABLE IF NOT EXISTS tasks (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            title TEXT NOT NULL, event_date TEXT NOT NULL,
            start_time TEXT, end_time TEXT, location TEXT,
            completed INTEGER NOT NULL DEFAULT 0,
            source_text TEXT NOT NULL DEFAULT '',
            created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL
        );
        CREATE TABLE IF NOT EXISTS reminders (
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            task_id INTEGER NOT NULL REFERENCES tasks(id) ON DELETE CASCADE,
            fire_at INTEGER NOT NULL, kind TEXT NOT NULL DEFAULT 'normal',
            delivered INTEGER NOT NULL DEFAULT 0, cancelled INTEGER NOT NULL DEFAULT 0
        );
        ''')
        import planner_features
        planner_features.initialize(conn)
        import external_calendar
        external_calendar.initialize(conn)
    return _json({'ok': True})


def _clock(value):
    value = str(value or '').strip()
    if not value:
        return None
    if not re.fullmatch(r'\d{2}:\d{2}', value):
        raise ValueError('時間請填 HH:MM，例如 14:00')
    datetime.strptime(value, '%H:%M')
    return value


def _day(value):
    value = str(value or '').strip()
    parsed = date.fromisoformat(value)
    if parsed.isoformat() != value:
        raise ValueError('日期請填 YYYY-MM-DD')
    return parsed


def _validated(payload, editing=False):
    if payload.get('confirmed') is not True:
        raise ValueError('請先確認日期、時間與地點')
    title = str(payload.get('title') or '').strip()
    if not title or len(title) > 500:
        raise ValueError('請填事件名稱（最多500字）')
    try:
        start = _day(payload.get('date'))
        end = _day(payload['end_date']) if payload.get('end_date') else start
    except (ValueError, TypeError):
        raise ValueError('請填有效的完整日期 YYYY-MM-DD') from None
    if end < start or (end-start).days > 365:
        raise ValueError('日期範圍需在366天內，結束不可早於開始')
    raw_days = payload.get('weekdays')
    if isinstance(raw_days, str):
        try:
            raw_days = [int(x.strip()) for x in raw_days.split(',') if x.strip()]
        except ValueError:
            raise ValueError('每週活動日請填1到7，以逗號分隔') from None
    days = set(raw_days or [])
    if any(type(x) is not int or x not in range(1, 8) for x in days):
        raise ValueError('每週活動日請填1到7，以逗號分隔')
    if days and not payload.get('end_date'):
        raise ValueError('每週活動需填結束日期，限定匯入範圍')
    if editing and (end != start or days):
        raise ValueError('目前編輯單筆任務；重複活動請逐筆修改')
    if (end != start or days) and payload.get('expand_range') is not True:
        raise ValueError('請確認將日期範圍展開為單日任務')
    begin, finish = _clock(payload.get('start_time')), _clock(payload.get('end_time'))
    if finish and (not begin or finish <= begin):
        raise ValueError('請確認同日活動的開始與結束時間')
    current, rows = start, []
    while current <= end:
        if not days or current.isoweekday() in days:
            rows.append((title, current.isoformat(), begin, finish,
                         str(payload.get('location') or '').strip()[:2000] or None,
                         str(payload.get('source_text') or '')[:50000]))
        current += timedelta(days=1)
    if not rows:
        raise ValueError('日期範圍沒有符合每週規則的日期')
    return rows


def list_tasks(path):
    with _db(path) as conn:
        rows = conn.execute('''SELECT t.*,
            (SELECT MIN(fire_at) FROM reminders r WHERE r.task_id=t.id
             AND r.delivered=0 AND r.cancelled=0 AND t.completed=0) AS next_reminder,
            (SELECT MAX(fire_at) FROM reminders r WHERE r.task_id=t.id AND r.delivered=1) AS last_reminder
            FROM tasks t ORDER BY completed,event_date,COALESCE(start_time,'23:59'),id''').fetchall()
        return _json([dict(row) for row in rows])


def get_task(path, task_id):
    with _db(path) as conn:
        row = conn.execute('''SELECT t.*,
            (SELECT MIN(fire_at) FROM reminders r WHERE r.task_id=t.id
             AND r.delivered=0 AND r.cancelled=0 AND t.completed=0) AS next_reminder,
            (SELECT MAX(fire_at) FROM reminders r WHERE r.task_id=t.id AND r.delivered=1) AS last_reminder
            FROM tasks t WHERE t.id=?''', (int(task_id),)).fetchone()
        return _json(dict(row) if row else None)


def save_task(path, payload_json):
    payload = json.loads(payload_json)
    rows = _validated(payload)
    now = int(time.time()*1000)
    ids = []
    with _db(path) as conn:
        for row in rows:
            cursor = conn.execute('''INSERT INTO tasks
                (title,event_date,start_time,end_time,location,source_text,created_at,updated_at)
                VALUES (?,?,?,?,?,?,?,?)''', (*row, now, now))
            ids.append(cursor.lastrowid)
    return _json({'task_ids': ids})


def update_task(path, task_id, payload_json):
    row = _validated(json.loads(payload_json), editing=True)[0]
    task_id = int(task_id)
    cancelled = []
    with _db(path) as conn:
        conn.execute('BEGIN IMMEDIATE')
        old = conn.execute('SELECT * FROM tasks WHERE id=?', (task_id,)).fetchone()
        if old is None:
            raise ValueError('任務不存在')
        if (old['event_date'], old['start_time'], old['end_time']) != row[1:4]:
            cancelled = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (task_id,))]
            conn.execute('UPDATE reminders SET cancelled=1 WHERE task_id=? AND delivered=0', (task_id,))
        conn.execute('UPDATE tasks SET title=?,event_date=?,start_time=?,end_time=?,location=?,source_text=?,updated_at=? WHERE id=?', (*row, int(time.time()*1000), task_id))
    return _json({'cancelled_reminders': cancelled})


def set_completed(path, task_id, completed):
    completed = int(bool(completed))
    task_id = int(task_id)
    with _db(path) as conn:
        conn.execute('BEGIN IMMEDIATE')
        ids = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (task_id,))] if completed else []
        cursor = conn.execute('UPDATE tasks SET completed=?,updated_at=? WHERE id=?', (completed, int(time.time()*1000), task_id))
        if not cursor.rowcount:
            raise ValueError('任務不存在')
        if completed:
            conn.execute('UPDATE reminders SET cancelled=1 WHERE task_id=? AND delivered=0', (task_id,))
    return _json({'cancelled_reminders': ids})


def delete_task(path, task_id):
    with _db(path) as conn:
        ids = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=?', (int(task_id),))]
        conn.execute('DELETE FROM tasks WHERE id=?', (int(task_id),))
    return _json({'cancelled_reminders': ids})


def schedule_reminder(path, task_id, fire_at, kind='normal'):
    fire_at, task_id = int(fire_at), int(task_id)
    if fire_at <= int(time.time()*1000):
        raise ValueError('提醒時間必須晚於現在')
    if kind not in ('normal', 'test'):
        raise ValueError('不支援的提醒種類')
    with _db(path) as conn:
        conn.execute('BEGIN IMMEDIATE')
        task = conn.execute('SELECT * FROM tasks WHERE id=?', (task_id,)).fetchone()
        if task is None or task['completed']:
            raise ValueError('請選擇尚未完成的任務')
        cancelled = []
        if kind == 'normal':
            cancelled = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0 AND kind=?', (task_id, 'normal'))]
            conn.execute('UPDATE reminders SET cancelled=1 WHERE task_id=? AND delivered=0 AND kind=?', (task_id, 'normal'))
        cursor = conn.execute('INSERT INTO reminders(task_id,fire_at,kind) VALUES (?,?,?)', (task_id, fire_at, kind))
        rid = cursor.lastrowid
    return _json({'reminder_id': rid, 'fire_at': fire_at, 'cancelled_reminders': cancelled})


def cancel_reminders(path, task_id):
    with _db(path) as conn:
        ids = [r[0] for r in conn.execute('SELECT id FROM reminders WHERE task_id=? AND delivered=0 AND cancelled=0', (int(task_id),))]
        conn.execute('UPDATE reminders SET cancelled=1 WHERE task_id=? AND delivered=0', (int(task_id),))
    return _json({'cancelled_reminders': ids})


def pending_reminders(path):
    with _db(path) as conn:
        rows = conn.execute('''SELECT r.*,t.title,t.location FROM reminders r JOIN tasks t ON t.id=r.task_id
            WHERE r.cancelled=0 AND r.delivered=0 AND t.completed=0 ORDER BY r.fire_at''').fetchall()
    return _json([dict(r) for r in rows])


def reminder_for_delivery(path, reminder_id):
    with _db(path) as conn:
        row = conn.execute('''SELECT r.*,t.title,t.location,t.event_date,t.start_time
            FROM reminders r JOIN tasks t ON t.id=r.task_id
            WHERE r.id=? AND r.cancelled=0 AND r.delivered=0 AND t.completed=0''', (int(reminder_id),)).fetchone()
        return _json(dict(row) if row else None)


def mark_delivered(path, reminder_id):
    with _db(path) as conn:
        conn.execute('UPDATE reminders SET delivered=1 WHERE id=? AND cancelled=0', (int(reminder_id),))
    return _json({'ok': True})


DATE_PATTERN = re.compile(r'(?<!\d)(?:(?P<era>民國|中華民國|西元)\s*)?(?:(?P<year>\d{3,4})\s*(?:年|[./-])\s*)?(?P<month>\d{1,2})\s*(?:月|[./-])\s*(?P<day>\d{1,2})\s*日?(?!\d)')
WEEKDAY = {'一':1,'二':2,'三':3,'四':4,'五':5,'六':6,'日':7,'天':7}


def _resolve_date(match, text, reference, inherited=None):
    year = match.group('year')
    month, day = int(match.group('month')), int(match.group('day'))
    after = text[match.end():match.end()+18]
    wm = re.match(r'\s*(?:[（(]\s*(?:(?:星期|週|周)\s*)?([一二三四五六日天])\s*[）)]|(?:星期|週|周)\s*([一二三四五六日天]))', after)
    weekday = WEEKDAY[wm.group(1) or wm.group(2)] if wm else None
    notes = []
    inferred = False
    if year:
        year = int(year)
        era = match.group('era')
        if era in ('民國','中華民國'):
            year += 1911
        elif year < 1911:
            if len(match.group('year')) == 3 and re.search(r'臺|台灣|屏東|縣|國中|國小|民國', text):
                year += 1911
                notes.append('依地區文字推定為民國年份，請確認')
            else:
                return None, False, ['曆法不明確，請補完整西元日期']
        resolved = date(year, month, day)
    elif inherited:
        year = inherited.year
        resolved = date(year, month, day)
        if resolved < inherited:
            resolved = date(year+1, month, day)
            notes.append('結束日期推定為下一年，請確認')
    else:
        resolved = None
        for candidate_year in range(reference.year, reference.year+12):
            try:
                candidate = date(candidate_year, month, day)
            except ValueError:
                continue
            if candidate >= reference and (weekday is None or candidate.isoweekday() == weekday):
                resolved = candidate
                break
        if resolved is None:
            raise ValueError('無法推定日期')
        inferred = True
        notes.append('圖片未寫年份，建議最近的未來日期，請確認')
    if weekday and resolved.isoweekday() != weekday:
        notes.append('日期與圖片星期不一致，請確認')
    return resolved, inferred, notes


def _title(lines, before_line=None):
    candidates = []
    for index, line in enumerate(lines):
        if len(line) < 2 or len(line) > 100:
            continue
        if DATE_PATTERN.search(line) or re.search(r'\d{1,2}:\d{2}|https?://|@|電話|地點[:：]|地址[:：]|\d{1,2}\s*[點时時]', line):
            continue
        if re.match(r'^(免費|報名|時間|日期|主辦|承辦|協辦|招生|演講嘉賓|地點|地址)', line):
            continue
        score = 20 if re.search(r'活動|講座|音樂營|書展|展覽|研討會|工作坊|演唱會|音樂會|讀書會|聚會|workshop|seminar|concert|conference|meetup',line,re.I) else 0
        if before_line is not None and index < before_line:
            score += max(0, 20-3*(before_line-index))
        score += max(0, 5-index)
        candidates.append((score, -index, line))
    if candidates:
        return max(candidates)[2]
    short = [x for x in lines[:5] if len(x) == 1]
    return ''.join(short) if short else ''


def _times(text):
    # Accept colon times, Chinese clock notation, and AM/PM suffixes.
    pattern = re.compile(
        r'(?P<period>上午|下午|晚上|中午|凌晨|早上|AM|PM)?[ \t]*'
        r'(?<![\d/])(?P<h>\d{1,2})[ \t]*'
        r'(?:[:：][ \t]*(?P<m>\d{2})(?!\d)|[點点時时](?!間|间)[ \t]*(?:(?P<half>半)|(?P<cm>\d{1,2})[ \t]*分?)?)'
        r'[ \t]*(?P<suffix>AM|PM)?', re.I)
    result, last_period = [], None
    for match in pattern.finditer(text):
        h = int(match.group('h'))
        m = 30 if match.group('half') else int(match.group('m') or match.group('cm') or 0)
        explicit = match.group('period') or match.group('suffix')
        period = explicit or last_period
        if period and period.lower() in ('下午','晚上','中午','pm') and h < 12:
            h += 12
        # An unqualified noon endpoint in "上午10:00~12:00" is 12:00.
        # Only an explicitly marked 12 AM is midnight; do not inherit that conversion.
        if explicit and explicit.lower() in ('上午','凌晨','早上','am') and h == 12:
            h = 0
        if 0 <= h < 24 and 0 <= m < 60:
            result.append(f'{h:02d}:{m:02d}')
            last_period = period
        if len(result) == 2:
            break
    return (result+[None,None])[:2]


# A location can be labelled, wrapped, or an unlabelled address/venue.
# These patterns identify evidence already in the OCR text; they never look up a place.
_LOCATION_LABEL = re.compile(
    r'(?:^|[\s|｜;；])(?P<label>'
    r'(?:(?:活動|活动|會議|会议|舉辦|举办|集合)\s*)?地\s*[點点]|'
    r'活動\s*場地|活动\s*场地|地\s*址|場\s*地|场\s*地|會\s*場|会\s*场|'
    r'Location\b|Venue\b|Where\b)\s*(?P<tail>.*)', re.I)
_NON_LOCATION = re.compile(
    r'^(?:活動|活动)?(?:名稱|名称|日期|時間|时间|報名|报名|截止|聯絡|联络|'
    r'電話|电话|主辦|主办|承辦|承办|協辦|协办|講者|讲者|講師|讲师|費用|费用|'
    r'對象|对象|名額|名额|注意事項|注意事项|交通資訊|交通资讯|備註|备注|歡迎|欢迎|詳見|详见|詳情|详情|請見|请见|'
    r'Date\b|Time\b|Contact\b|Organizer\b|Host\b|Registration\b|Deadline\b|Fee\b|Speaker\b)', re.I)
_STREET = re.compile(r'(?:路|街|大道|巷|弄)[^\n]{0,35}(?:\d+|[一二三四五六七八九十百]+)\s*(?:之\s*\d+\s*)?號')
_VENUE = re.compile(
    r'(?:活動中心|活动中心|文化中心|會議中心|会议中心|圖書館|图书馆|展覽館|展览馆|'
    r'體育館|体育馆|會議室|会议室|教室|講堂|讲堂|演講廳|演讲厅|音樂廳|音乐厅|'
    r'禮堂|礼堂|大樓|大楼|校區|校区|園區|园区|公園|公园|劇院|剧院|'
    r'體育場|体育场|球場|球场|辦公室|办公室|[館馆廳厅])|'
    r'\b(?:Room|Rm\.?)\s*[A-Z]?\d+\b|\b(?:Hall|Auditorium|Theater|Theatre|Library|Campus|Conference\s+(?:Room|Center|Centre))\b', re.I)
_EVENT_ENDING = re.compile(r'(?:講座|讲座|分享會|分享会|讀書會|读书会|工作坊|研討會|研讨会|展覽|展览|'
                           r'音樂會|音乐会|活動|活动|Workshop|Seminar|Concert|Meetup|Conference)\s*$', re.I)
_TRAILING_FIELD = re.compile(r'(?:\s+|[;；|｜])(?:日期|時間|时间|報名|报名|聯絡|联络|電話|电话|'
                             r'Date\b|Time\b|Contact\b|Registration\b)\s*[:：]', re.I)


def _clean_location(value):
    value = str(value).strip().lstrip('•●▪◆◇*-|｜📍 ').strip()
    value = _TRAILING_FIELD.split(value, maxsplit=1)[0].strip(' ;；|｜')
    return value


def _usable_location(value):
    if not value or _NON_LOCATION.match(value):
        return False
    if DATE_PATTERN.match(value) or re.fullmatch(r'\d{1,2}:\d{2}(?:\s*[-~至到]\s*\d{1,2}:\d{2})?', value):
        return False
    return len(value) >= 2


def _location_label(line):
    match = _LOCATION_LABEL.search(line)
    if not match:
        return None
    tail = match.group('tail').strip()
    has_separator = tail.startswith((':', '：', '='))
    if has_separator:
        tail = tail[1:].strip()
    else:
        tail = re.sub(r'^(?:為|为|是|於|于|在)\s*', '', tail)
    if not has_separator and tail and _EVENT_ENDING.search(tail):
        return None
    return re.sub(r'\s+', '', match.group('label')), _clean_location(tail)


def _location_continuation(previous, line):
    # Continue only recognisable address/floor/room components, not arbitrary next text.
    if re.match(r'^(?:[地下]+\s*)?(?:B?\d+|[一二三四五六七八九十]+)\s*(?:號|楼|樓|F\b|室)', line, re.I):
        return True
    if re.match(r'^(?:Room|Rm\.?|Floor|Building)\s+[A-Z0-9]', line, re.I):
        return True
    if _STREET.search(line):
        return not _STREET.search(previous)
    return False


def _gather_location(lines, index, value):
    parts = [value] if value else []
    for following in lines[index+1:index+5]:
        labelled = _location_label(following)
        # An address immediately below a venue describes the same place.
        if labelled:
            label, candidate = labelled
            if label != '地址' or not parts or not _STREET.search(candidate):
                break
        else:
            candidate = _clean_location(following)
        if not _usable_location(candidate):
            break
        if not parts or _location_continuation(' '.join(parts), candidate):
            parts.append(candidate)
        else:
            break
    return ' '.join(parts)


def _location_details(lines):
    explicit = []
    for index, line in enumerate(lines):
        labelled = _location_label(line)
        if not labelled:
            continue
        label, value = labelled
        value = _gather_location(lines, index, value)
        if _usable_location(value):
            priority = 2 if label.startswith(('活動', '活动', '會議', '会议', '舉辦', '举办')) else 1
            explicit.append((priority, value))
    candidates = explicit
    inferred = False
    if not candidates:
        inferred = True
        candidates = []
        for index, line in enumerate(lines):
            value = _clean_location(line)
            # Do not reinterpret an invalid label, an organizer, or an event title as a venue.
            if _location_label(line) or not _usable_location(value) or _EVENT_ENDING.search(value):
                continue
            if _STREET.search(value) or (len(value) >= 3 and _VENUE.search(value)):
                candidates.append((1, _gather_location(lines, index, value)))
    if not candidates:
        return {'value':'', 'inferred':False, 'notes':['未找到可確認的地點，請核對原文並補填']}
    priority = max(item[0] for item in candidates)
    values = list(dict.fromkeys(value for rank, value in candidates if rank == priority))
    # A full address may contain another candidate as a wrapped component.
    values = [value for value in values if not any(value != other and value in other for other in values)]
    if len(values) != 1:
        return {'value':'', 'inferred':False, 'notes':['找到多個可能地點，請核對原文後選填']}
    return {'value':values[0], 'inferred':inferred,
            'notes':['地點由場館或地址格式推定，請核對'] if inferred else []}


def _location(lines):
    return _location_details(lines)['value']

def extract_events(text, reference_date=''):
    text = unicodedata.normalize('NFKC', str(text))[:50000]
    # Normalize numeric date spacing and Chinese spacing commonly produced by OCR.
    text = re.sub(r'(\d)\s*年\s*(?=\d)', r'\1年', text)
    text = re.sub(r'(\d)\s*月\s*(?=\d)', r'\1月', text)
    lines = [line.strip() for line in text.splitlines() if line.strip()]
    text = '\n'.join(lines)
    reference = date.fromisoformat(reference_date) if reference_date else date.today()
    clock_spans = [m.span() for m in re.finditer(r'\d{1,2}\s*:\s*\d{2}', text)]
    matches = [m for m in DATE_PATTERN.finditer(text)
               if not any(m.start() < stop and m.end() > begin for begin, stop in clock_spans)]
    deadline_matches = []
    if any(re.search(r'活動日期|活動時間|舉辦日期|演出日期|Event Date',
                     text[text.rfind('\n', 0, m.start())+1:m.start()], re.I) for m in matches):
        deadline_matches = [m for m in matches if re.search(r'報名|截止|Registration|Deadline',
                            text[text.rfind('\n', 0, m.start())+1:m.start()], re.I)]
        matches = [m for m in matches if m not in deadline_matches]
    deadline_lines = {text[text.rfind('\n', 0, m.start())+1:
                           text.find('\n', m.end()) if '\n' in text[m.end():] else len(text)]
                      for m in deadline_matches}
    def attendance_lines(block):
        return [line for line in block.splitlines() if line not in deadline_lines]
    field_lines = attendance_lines(text)
    start_time, end_time = _times('\n'.join(field_lines))
    location_info = _location_details(field_lines)
    location = location_info['value']
    repeated = re.search(r'(?:每週|每周|每星期)\s*([一二三四五六日天])(?:\s*(?:到|至|~|～|-)\s*(?:週|周|星期)?\s*([一二三四五六日天]))?',text)
    if not repeated:
        repeated = re.search(r'(?:週|周|星期)([一二三四五六日天])\s*(?:到|至|~|～|-)\s*(?:週|周|星期)([一二三四五六日天])',text)
    weekdays = []
    if repeated:
        first = WEEKDAY[repeated.group(1)]
        last = WEEKDAY[repeated.group(2)] if repeated.group(2) else first
        weekdays = list(range(first,last+1)) if last>=first else list(range(first,8))+list(range(1,last+1))
    events, date_offsets, i = [], [], 0
    while i < len(matches):
        match = matches[i]
        notes = ['另有報名或截止日期，未當作活動日期；請核對原文'] if deadline_matches else []
        try:
            start, inferred, date_notes = _resolve_date(match,text,reference)
            notes.extend(date_notes)
        except ValueError:
            start, inferred = None, False
            notes.append('日期無效或不完整，請手動確認')
        end = None
        if i+1 < len(matches) and re.fullmatch(r'\s*(?:~|～|至|到|[-–—])\s*',text[match.end():matches[i+1].start()]):
            try:
                end, _, end_notes = _resolve_date(matches[i+1],text,reference,start)
                notes.extend(end_notes)
            except ValueError:
                notes.append('結束日期需手動確認')
            i += 1
        before_line = text[:match.start()].count('\n')
        title = _title(lines,before_line)
        if len(matches) > 1 and end is None:
            notes.append('圖片含多個日期，請確認事件與時間的對應')
        events.append({'title':title,'date':start.isoformat() if start else '',
                       'end_date':end.isoformat() if end else '',
                       'weekdays':','.join(map(str,weekdays)) if end else '',
                       'start_time':start_time or '', 'end_time':end_time or '',
                       'location':location,'location_inferred':location_info['inferred'],
                       '_location_notes':location_info['notes'],'year_inferred':inferred,'notes':notes,
                       'needs_review':True,'source_text':text})
        date_offsets.append(match.start())
        i += 1
    if len(events) > 1:
        # Associate fields with each event block, never copy the first event's
        # clock/location to all later dates. Missing local evidence stays blank.
        starts, cursor = [], 0
        for line in lines:
            starts.append(cursor)
            cursor += len(line) + 1
        boundaries = []
        for event, offset in zip(events, date_offsets):
            date_line = text[:offset].count('\n')
            titles = [index for index in range(date_line + 1)
                      if lines[index] == event['title']]
            boundary = starts[titles[-1]] if titles else starts[date_line]
            if boundaries and boundary <= boundaries[-1]:
                boundary = starts[date_line]
            boundaries.append(boundary)
        for index, event in enumerate(events):
            left = 0 if index == 0 else boundaries[index]
            right = boundaries[index+1] if index+1 < len(events) else len(text)
            local = text[left:right]
            local_lines = attendance_lines(local)
            begin, finish = _times('\n'.join(local_lines))
            event['start_time'], event['end_time'] = begin or '', finish or ''
            local_location = _location_details(local_lines)
            event['location'] = local_location['value']
            event['location_inferred'] = local_location['inferred']
            event['_location_notes'] = local_location['notes']
    if not events:
        events=[{'title':_title(lines),'date':'','end_date':'','weekdays':'',
                 'start_time':start_time or '', 'end_time':end_time or '',
                 'location':location,'location_inferred':location_info['inferred'],
                 '_location_notes':location_info['notes'],'year_inferred':False,
                 'notes':['未找到完整日期，請手動補填'],'needs_review':True,'source_text':text}]
    for event in events:
        event['notes'].extend(event.pop('_location_notes', []))
    return _json({'events':events[:30],'text':text,'truncated':len(events)>30})


# Shared planner features are called through the same on-device Python bridge.
def planner_call(path, operation, *args):
    import planner_features
    allowed = {"list_tasks", "get_task", "weekly_schedule", "preview_event", "save_event", "set_priority",
               "clear_priority", "delete_event", "undo_delete", "assistant", "assistant_select_delete"}
    if operation not in allowed:
        raise ValueError("不支援的操作")
    return getattr(planner_features, operation)(path, *args)


def external_calendar_call(path, operation, *args):
    import external_calendar
    if operation not in {'payload', 'render_ics', 'links', 'remember', 'forget', 'disconnect'}:
        raise ValueError('不支援的外部日曆操作')
    return getattr(external_calendar, operation)(path, *args)
