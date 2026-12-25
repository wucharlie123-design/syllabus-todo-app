"""Provider-independent planning for confirmed one-way calendar sync.

The native adapter alone reads/writes Calendar Provider. This module receives
only source tasks, existing SnaPlan mappings, and ownership-filtered event IDs.
It cannot inspect arbitrary calendar data or perform an external write.
"""
import copy
import json


def plan(snapshot, links, observed, calendar):
    calendar = int(calendar)
    linked = {int(item['task_id']): item for item in links if int(item['calendar_id']) == calendar}
    changes = []
    for event in snapshot['events']:
        task = int(event['id'])
        link = linked.get(task)
        external = observed.get(str(task))
        fingerprint = event['_sync_fingerprint']
        if (external is None or link is None or link['fingerprint'] != fingerprint
                or external != link['event_id']):
            clean = copy.deepcopy(event)
            clean.pop('_sync_fingerprint', None)
            changes.append(dict(kind='新增' if external is None else '更新', task=task,
                                external=external, event=clean, fingerprint=fingerprint))
    live = {int(item) for item in snapshot['live_task_ids']}
    for task, link in linked.items():
        if task not in live:
            changes.append(dict(kind='刪除', task=task, external=link['event_id'], event=None, fingerprint=''))
    return changes


def validate(change, fresh):
    """Recheck a preview against a fresh source snapshot immediately before apply."""
    task = int(change['task'])
    if change['kind'] == '刪除':
        if task in {int(item) for item in fresh['live_task_ids']}:
            raise ValueError('活動已復原，請重新預覽同步')
        return True
    current = next((item for item in fresh['events'] if int(item['id']) == task), None)
    if current is None:
        raise ValueError('活動已變動，請重新預覽同步')
    if current['_sync_fingerprint'] != change['fingerprint']:
        raise ValueError('活動已修改，請重新預覽同步')
    return True


def call(operation, raw):
    value = json.loads(raw)
    if operation == 'plan':
        result = plan(value['snapshot'], value['links'], value['observed'], value['calendar'])
    elif operation == 'validate':
        result = validate(value['change'], value['fresh'])
    else:
        raise ValueError('未知日曆同步規則')
    return json.dumps(result, ensure_ascii=False, separators=(',', ':'))
