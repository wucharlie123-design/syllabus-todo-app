"""Portable view models for SnaPlan.

No Android imports or database writes: the same rules drive native cards,
month cells, draft review and the fixed weekly timetable. Native code only
renders these values and handles clicks, accessibility and screen geometry.
"""
import calendar
import copy
import json
from datetime import date, time, timedelta

WEEKDAYS = '一二三四五六日'


def _value(item, key, default=''):
    value = item.get(key)
    return default if value is None else str(value)


def friendly_date(raw, today=None):
    today = date.fromisoformat(today) if today else date.today()
    try:
        day = date.fromisoformat(raw)
    except (ValueError, TypeError):
        return raw
    if day == today:
        return f'今天（週{WEEKDAYS[day.weekday()]}）'
    if day == today + timedelta(days=1):
        return f'明天（週{WEEKDAYS[day.weekday()]}）'
    prefix = f'{day.year}/' if day.year != today.year else ''
    return f'{prefix}{day.month}/{day.day}（週{WEEKDAYS[day.weekday()]}）'


def preview_date(raw):
    try:
        day = date.fromisoformat(raw)
        return f'{day.year}年{day.month}月{day.day}日 星期{WEEKDAYS[day.weekday()]}'
    except (ValueError, TypeError):
        return raw or '日期待確認'


def weekdays(draft):
    raw = draft.get('weekdays')
    if isinstance(raw, list):
        values = raw
    elif isinstance(raw, str):
        values = raw.split(',')
    else:
        values = []
    found = set()
    for value in values:
        try:
            number = int(str(value).strip())
        except (ValueError, TypeError):
            continue
        if 1 <= number <= 7:
            found.add(number)
    return sorted(found)


def normalize_draft(seed, category='個人活動'):
    draft = copy.deepcopy(seed)
    if not _value(draft, 'date').strip():
        draft['date'] = _value(draft, 'event_date')
    rule = draft.get('recurrence')
    if 'activity_type' not in draft:
        draft['activity_type'] = 'repeat' if rule is not None or _value(draft, 'weekdays').strip() else 'single'
    if isinstance(rule, dict):
        draft.update(frequency=rule.get('frequency', 'weekly'), weekdays=copy.deepcopy(rule.get('weekdays', [])),
                     ending=rule.get('ending', 'until'), repeat_until=_value(rule, 'until'),
                     repeat_count=rule.get('count', 4))
    if not _value(draft, 'category').strip():
        draft['category'] = category or '個人活動'
    draft.setdefault('frequency', 'weekly')
    draft.setdefault('ending', 'until')
    if not _value(draft, 'repeat_until').strip():
        draft['repeat_until'] = _value(draft, 'end_date')
    return draft


def recurrence_summary(draft):
    if draft.get('activity_type') == 'single':
        return '單次活動'
    frequency = draft.get('frequency', 'weekly')
    if frequency == 'daily':
        text = '每天'
    elif frequency == 'monthly':
        text = '每月（月底自動調整）'
    else:
        text = '每週' + '、'.join(WEEKDAYS[x-1] for x in weekdays(draft))
    ending = draft.get('ending')
    if ending == 'count':
        tail = f"共{draft.get('repeat_count', 4)}次"
    elif ending == 'never':
        tail = '持續重複'
    else:
        tail = '至' + (_value(draft, 'repeat_until') or '待設定')
    return text + ' · ' + tail


def section(task, today):
    if int(task.get('completed') or 0) == 1:
        return 3
    if task['event_date'] == today:
        return 0
    return 1 if task['event_date'] > today else 2


def agenda(rows, selected_filter=0, today=None):
    today = today or date.today().isoformat()
    date.fromisoformat(today)
    selected_filter = int(selected_filter)
    if selected_filter not in (0, 1, 2):
        raise ValueError('未知活動篩選條件')
    completed = sum(int(t.get('completed') or 0) == 1 for t in rows)
    visible = [copy.deepcopy(t) for t in rows
               if (selected_filter != 1 or not t.get('completed'))
               and (selected_filter != 2 or t.get('completed'))]
    def order(task):
        group = section(task, today)
        ordinal = date.fromisoformat(task['event_date']).toordinal()
        return group, -ordinal if group == 2 else ordinal, _value(task, 'start_time')
    visible.sort(key=order)
    for task in visible:
        task['_section'] = section(task, today)
    return dict(rows=visible, total=len(rows), completed=completed, pending=len(rows)-completed)


def card_text(task, today=None):
    times = '–'.join(_value(task, key) for key in ('start_time', 'end_time') if _value(task, key))
    category = _value(task, 'category', '個人活動')
    category += ' · 重複活動' if task.get('series_id') is not None else ' · 單次活動'
    if task.get('hidden_by') is not None:
        category += ' · 月曆已收起'
    return dict(category=category, time=times,
                date=friendly_date(task['event_date'], today) + (f'  {times}' if times else ' · 時間未指定'),
                location=_value(task, 'location') or '地點未填')


def month_grid(rows, year, month):
    """Monday first, with all existing visible activities in each calendar cell."""
    first = date(int(year), int(month), 1)
    count = calendar.monthrange(first.year, first.month)[1]
    start = first - timedelta(days=first.weekday())
    week_count = (first.weekday() + count + 6) // 7
    by_day = {}
    for task in rows:
        if task.get('hidden_by') is None:
            by_day.setdefault(task['event_date'], []).append(copy.deepcopy(task))
    result = []
    for week in range(week_count):
        cells = []
        for weekday in range(7):
            day = start + timedelta(days=week*7+weekday)
            tasks = sorted(by_day.get(day.isoformat(), []), key=lambda t: (_value(t, 'start_time'), int(t['id'])))
            for task in tasks:
                completed = int(task.get('completed') or 0) == 1
                conflicts = len(task.get('conflicts') or [])
                title = ('優先 · ' if task.get('is_priority') else '') + task['title']
                if conflicts:
                    title += f'\n另有{conflicts}項撞期'
                clock = _value(task, 'start_time')
                task['_chip'] = ('✓ ' if completed else '') + (clock+'\n' if clock else '') + title
                task['_accessibility'] = f'{day.isoformat()} {clock} {title}' + ('，已完成' if completed else '，待辦')
            cells.append(dict(date=day.isoformat(), day=day.day, in_month=day.month==first.month, tasks=tasks))
        result.append(cells)
    return dict(year=first.year, month=first.month, weeks=result)


def _minutes(raw):
    clock = time.fromisoformat(raw)
    return clock.hour*60 + clock.minute


def weekly_layout(tasks, monday=None):
    """Allocate connected overlap groups into stable lanes, using minute intervals.

    Endpoints are half-open: adjacent events reuse a lane. A bridge event joins
    an entire conflict group, so no block overlaps another in the same lane.
    The caller owns pixels, scrolling and physical screen dimensions.
    """
    start = date.fromisoformat(monday) if monday else None
    placements = []
    for task in tasks:
        try:
            day = (date.fromisoformat(task['event_date'])-start).days if start else int(task['display_weekday'])-1
            begin, finish = _minutes(task['start_time']), _minutes(task['end_time'])
            if day not in range(7) or finish <= begin:
                continue
            placements.append(dict(task=copy.deepcopy(task), day=day, **{'from':begin}, until=finish, lane=0, lanes=1))
        except (ValueError, TypeError, KeyError):
            continue
    first_hour = min([8] + [p['from']//60 for p in placements])
    last_hour = min(24, max([22] + [(p['until']+59)//60 for p in placements]))
    def allocate(group):
        ends = []
        for item in group:
            lane = next((i for i, end in enumerate(ends) if end <= item['from']), len(ends))
            if lane == len(ends):
                ends.append(item['until'])
            else:
                ends[lane] = item['until']
            item['lane'] = lane
        for item in group:
            item['lanes'] = len(ends)
    for day in range(7):
        candidates = sorted((p for p in placements if p['day']==day),
                            key=lambda p: (p['from'], p['until'], int(p['task']['id'])))
        group, end = [], -1
        for item in candidates:
            if group and item['from'] >= end:
                allocate(group)
                group, end = [], -1
            group.append(item)
            end = max(end, item['until'])
        if group:
            allocate(group)
    return dict(placements=placements, first_hour=first_hour, last_hour=last_hour)


def weekly_partition(tasks):
    timed, waiting = [], []
    for task in tasks:
        try:
            valid = _minutes(task['end_time']) > _minutes(task['start_time'])
        except (ValueError, TypeError, KeyError):
            valid = False
        (timed if valid else waiting).append(copy.deepcopy(task))
    return dict(timed=timed, waiting=waiting)


def call(operation, raw='{}', *args):
    """Typed JSON boundary used by the native adapter, without opening SQLite."""
    value = json.loads(raw)
    functions = {'normalize_draft':normalize_draft, 'weekdays':weekdays,
                 'recurrence_summary':recurrence_summary, 'friendly_date':friendly_date,
                 'preview_date':preview_date, 'agenda':agenda, 'card_text':card_text,
                 'month_grid':month_grid, 'weekly_layout':weekly_layout,
                 'weekly_partition':weekly_partition}
    if operation not in functions:
        raise ValueError('未知行程顯示操作')
    return json.dumps(functions[operation](value, *args), ensure_ascii=False, separators=(',', ':'))
