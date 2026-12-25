"""Observed OCR candidate selection, shared by Android and host evaluation.

Confidence values are only ranking signals, never reported as recognition
accuracy. Thresholds intentionally match the existing native admission policy.
No spelling repair, model inference or character synthesis happens here.
"""
import json
import math
import re
import struct
import unicodedata


def _native_float(value):
    # Android recognizers provide IEEE-754 Float values. Preserve the original
    # admission boundary after JSON promotes them to Python's double precision.
    return struct.unpack('!f', struct.pack('!f', value))[0]


def key(text):
    return re.sub(r'\s+', '', unicodedata.normalize('NFKC', text))


def chinese_count(text):
    return sum('\u3400' <= char <= '\u9fff' for char in text)


def structural_score(text):
    times = len(re.findall(r'(?<!\d)(?:[01]?\d|2[0-3]):[0-5]\d(?!\d)', text))
    has_range = bool(re.search(r'\d\s*[-~～至到]\s*\d', text))
    if has_range and times >= 2:
        return .10
    if has_range and times == 1:
        return -.10
    return 0.


def choose_index(candidates):
    if not candidates:
        raise ValueError('沒有 OCR 候選文字')
    def score(item):
        confidence = float(item.get('confidence') or 0)
        if not math.isfinite(confidence):
            confidence = 0.
        height = float(item['height_px'])
        size = -.12 if height < 16 else -.05 if height < 20 else .025 if height <= 48 else -.025 if height > 64 else 0.
        agreement = sum(key(other['text']) == key(item['text']) for other in candidates)
        return max(0., min(1., confidence)) + size + .025*min(agreement-1, 2) + structural_score(item['text'])
    return max(range(len(candidates)), key=lambda i: score(candidates[i]))


def accept_traditional(group, line):
    current = group[choose_index(group)]
    if re.findall(r'\d+', line['text']) != re.findall(r'\d+', current['text']):
        return False
    if (_native_float(line['confidence']) < _native_float(.85) or _native_float(current['confidence']) >= _native_float(.8)
            or chinese_count(line['text']) < 2
            or len(key(line['text'])) < len(key(current['text']))*.75):
        return False
    def vote_key(text):
        return re.sub(r'[|｜:：]', '', key(text))
    options = {}
    for candidate in group:
        if candidate['method'] == 'chinese':
            options.setdefault(vote_key(candidate['text']), []).append(candidate)
    agreed = [votes for votes in options.values()
              if len({v['scale'] for v in votes}) >= 2
              and sum(v['confidence'] for v in votes)/len(votes) >= .58]
    if agreed:
        votes = max(agreed, key=lambda values: len({v['scale'] for v in values}))
        if vote_key(votes[0]['text']) != vote_key(line['text']):
            if chinese_count(line['text']) < chinese_count(votes[0]['text']) or _native_float(line['confidence']) < _native_float(.90):
                return False
    return True


def consensus_index(group, options):
    current = group[choose_index(group)]
    grouped = {}
    for index, candidate in enumerate(options):
        grouped.setdefault(key(candidate['text']), []).append(index)
    admitted = []
    for indices in grouped.values():
        votes = [options[i] for i in indices]
        if (len({v['scale'] for v in votes}) < 2
                or not all(_native_float(v['confidence']) >= _native_float(.90) for v in votes)
                or chinese_count(votes[0]['text']) < chinese_count(current['text'])):
            continue
        best = indices[choose_index(votes)]
        if accept_traditional(group, options[best]):
            admitted.append(best)
    return max(admitted, key=lambda i: options[i]['confidence']) if admitted else -1


def overlap(a, b):
    """Normalized-coordinate overlap; mirrors RectF without Android dependency."""
    vertical = max(0., min(a[3], b[3])-max(a[1], b[1]))
    horizontal = max(0., min(a[2], b[2])-max(a[0], b[0]))
    return vertical >= min(a[3]-a[1], b[3]-b[1])*.55 and horizontal >= min(a[2]-a[0], b[2]-b[0])*.5


def merge_groups(groups, lines):
    # Return new containers, while preserving each exact observed candidate.
    result = [list(group) for group in groups]
    for line in lines:
        rect = line['rect']
        matching = [g for g in result if overlap(g[0]['rect'], rect)]
        if matching:
            center = (rect[1]+rect[3])/2
            group = min(matching, key=lambda g: abs((g[0]['rect'][1]+g[0]['rect'][3])/2-center))
            group.append(line)
        else:
            index = next((i for i, group in enumerate(result)
                          if group[0]['rect'][1] > rect[1]
                          and min(group[0]['rect'][2], rect[2]) > max(group[0]['rect'][0], rect[0])), len(result))
            result.insert(index, [line])
    return result


def uncertain_indices(groups, limit=3):
    result = []
    for index, group in enumerate(groups):
        best = group[choose_index(group)]
        if (best['confidence'] < .8 and chinese_count(best['text']) >= 3
                and not any(char.isdigit() for char in best['text'])
                and (len({key(item['text']) for item in group}) > 1 or best['confidence'] < .58)):
            result.append(index)
    result.sort(key=lambda i: groups[i][0]['rect'][3]-groups[i][0]['rect'][1], reverse=True)
    return result[:int(limit)]


def evidence(groups, raw_original, passes):
    selected = [group[choose_index(group)] for group in groups]
    lines = []
    for group, best in zip(groups, selected):
        different = len({key(item['text']) for item in group}) > 1
        alternatives = [{field: item[field] for field in ('text', 'confidence', 'scale', 'method', 'height_px')}
                        for item in group]
        lines.append(dict(selected=best['text'], alternatives=alternatives, different_results=different))
    return dict(text='\n'.join(item['text'] for item in selected), evidence=dict(
        engine='bundled_mlkit_multiscale_traditional_line_consensus', raw_original=raw_original,
        passes=passes, lines=lines, disagreement_lines=sum(item['different_results'] for item in lines),
        confidence_is_accuracy=False))


def call(operation, raw):
    value = json.loads(raw)
    methods = {'choose':lambda: choose_index(value['candidates']),
               'accept':lambda: accept_traditional(value['group'], value['line']),
               'consensus':lambda: consensus_index(value['group'], value['options']),
               'merge':lambda: merge_groups(value['groups'], value['lines']),
               'uncertain':lambda: uncertain_indices(value['groups']),
               'evidence':lambda: evidence(value['groups'], value['raw_original'], value['passes'])}
    if operation not in methods:
        raise ValueError('未知 OCR 候選操作')
    return json.dumps(methods[operation](), ensure_ascii=False, separators=(',', ':'), allow_nan=False)
