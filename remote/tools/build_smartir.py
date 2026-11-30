#!/usr/bin/env python3
"""Adds SmartIR (MIT licence, https://github.com/smartHomeHub/SmartIR) code sets to the app database.

usage: python3 build_smartir.py <SmartIR checkout> <db dir made by build_db.py>

- Air conditioners (codes/climate) become full-state tables: db/ac/<id>.json, listed in index.json "actab".
- TVs/audio, fans and lights become ordinary button remotes added to index.json "cats".
Codes are stored compactly: per model a table of durations (µs) and, per code, one character per pulse
("a" = first duration, ...). Broadlink codes are decoded (units of 32.84 µs); ESPHome raw lists are used as is.
"""
import base64, json, os, re, sys

TICK = 32.84
ALPHA = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789'
FIX = {'Dalkin': 'Daikin', 'Ggeneral Electric': 'General Electric', 'Grunding': 'Grundig', 'ROYAL': 'Royal',
       'Mitsubishi Heavy Industries': 'Mitsubishi Heavy', 'OPTOMA': 'Optoma', 'ELGIN': 'Elgin', 'FUJIKO': 'Fujiko'}
AUDIO = {'yamaha', 'denon', 'onkyo', 'pioneer', 'cambridge audio', 'edifier', 'jbl', 'kanto', 'rme', 'logitech', 'dialog'}


def load(path):
    try:
        with open(path, encoding='utf-8') as f:
            return json.load(f)
    except Exception:
        try:  # a few files have trailing commas
            with open(path, encoding='utf-8') as f:
                return json.loads(re.sub(r',\s*([}\]])', r'\1', f.read()))
        except Exception:
            return None


def broadlink(b64):
    """-> (durations µs starting with a mark, repeats) or None for non-IR / broken codes"""
    try:
        s = b64.strip()
        data = base64.b64decode(s + '=' * (-len(s) % 4))
    except Exception:
        return None
    if len(data) < 6 or data[0] != 0x26:  # 0x26 = infrared (0xb2/0xd7 are radio)
        return None
    end, i, out = min(256 * data[3] + data[2] + 4, len(data)), 4, []
    while i < end:
        c = data[i]
        i += 1
        if c == 0:
            if i + 1 >= len(data):
                break
            c = 256 * data[i] + data[i + 1]
            i += 2
        out.append(int(round(c * TICK)))
    return clean(out), data[1]


def esphome(raw):
    try:
        vals = json.loads(raw) if isinstance(raw, str) else raw
        vals = [int(v) for v in vals]
    except Exception:
        return None
    out, last = [], None
    for v in vals:
        if v == 0:
            continue
        mark = v > 0
        if not out and not mark:
            continue
        if last is not None and mark == last:
            out[-1] += abs(v)
        else:
            out.append(abs(v))
        last = mark
    return clean(out), 0


def clean(p):
    p = [max(1, v) for v in p]
    while p and len(p) % 2 == 0:  # end on a mark: drop the trailing gap
        p.pop()
    return p if len(p) >= 8 else None


class Model:
    """One table of durations (µs) for all the codes of a model: values are grouped on a sorted scale
    so every pulse stays within a few per cent of its group's mean."""

    def __init__(self):
        self.vals = []
        self.table_ = None

    def add(self, p):
        self.vals.extend(p)

    def build(self):
        vs = sorted(set(self.vals))
        for ratio in (1.12, 1.16, 1.22, 1.3, 1.45, 1.7):
            groups, cur = [], []
            for v in vs:
                if cur and v > cur[0] * ratio and v - cur[0] > 40:
                    groups.append(cur)
                    cur = []
                cur.append(v)
            if cur:
                groups.append(cur)
            if len(groups) <= len(ALPHA):
                break
        else:
            return False
        weights = {}
        for v in self.vals:
            weights[v] = weights.get(v, 0) + 1
        self.table_ = [int(round(sum(v * weights[v] for v in g) / sum(weights[v] for v in g))) for g in groups]
        self.index = {}
        for k, g in enumerate(groups):
            for v in g:
                self.index[v] = k
        return True

    def sym(self, p):
        return ''.join(ALPHA[self.index[v]] for v in p)

    def table(self):
        return self.table_


def codes_of(d):
    if d.get('supportedController') == 'Broadlink' and d.get('commandsEncoding') == 'Base64':
        return broadlink
    if d.get('supportedController') == 'ESPHome':
        return esphome
    return None


def decode_all(node, dec):
    """nested commands -> same nesting with decoded (durations, repeats)"""
    if isinstance(node, list) and node and isinstance(node[0], str):
        node = node[0]
    if isinstance(node, str):
        return dec(node)
    if isinstance(node, dict):
        out = {}
        for k, v in node.items():
            r = decode_all(v, dec)
            if r:
                out[str(k)] = r
        return out or None
    return None


def gather(node, model):
    if isinstance(node, tuple):
        if node[0]:
            model.add(node[0])
    else:
        for v in node.values():
            gather(v, model)


def encode(node, model):
    if isinstance(node, tuple):
        return ('%d|' % node[1] if node[1] else '') + model.sym(node[0]) if node[0] else None
    out = {}
    for k, v in node.items():
        c = encode(v, model)
        if c:
            out[k] = c
    return out or None


def convert(node, dec, model):
    dd = decode_all(node, dec)
    if not dd:
        return None
    gather(dd, model)
    if not model.build():
        return None
    return encode(dd, model)


def flat(node, prefix=''):
    if isinstance(node, dict):
        for k, v in node.items():
            yield from flat(v, (prefix + ' ' + str(k)).strip())
    else:
        yield prefix, node


def main(src, db):
    os.makedirs(os.path.join(db, 'ac'), exist_ok=True)
    with open(os.path.join(db, 'index.json'), encoding='utf-8') as f:
        index = json.load(f)
    # air conditioners
    actab, nac = {}, 0
    cdir = os.path.join(src, 'codes', 'climate')
    for fn in sorted(os.listdir(cdir), key=lambda x: (len(x), x)):
        d = load(os.path.join(cdir, fn))
        if not d or 'commands' not in d:
            continue
        dec = codes_of(d)
        if not dec:
            continue
        m = Model()
        cmds = convert(d['commands'], dec, m)
        if not cmds or not cmds.get('off') or len(cmds) < 2:
            continue
        key = os.path.splitext(fn)[0]
        man = FIX.get(d.get('manufacturer', '').strip(), d.get('manufacturer', '').strip()) or 'Unknown'
        models = [str(x) for x in d.get('supportedModels', [])][:12]
        out = {'m': man, 'n': models, 'min': d.get('minTemperature', 16), 'max': d.get('maxTemperature', 30),
               'step': d.get('precision', 1), 'modes': [x for x in d.get('operationModes', []) if x in cmds],
               'fans': d.get('fanModes', []), 'swings': d.get('swingModes') or [], 't': m.table(), 'c': cmds}
        if not out['modes']:
            continue
        with open(os.path.join(db, 'ac', key + '.json'), 'w', encoding='utf-8') as f:
            json.dump(out, f, ensure_ascii=False, separators=(',', ':'))
        actab.setdefault(man, []).append([key, ', '.join(models)[:80]])
        nac += 1
    index['actab'] = [[k, v] for k, v in sorted(actab.items(), key=lambda kv: kv[0].lower())]

    # TVs / audio, fans, lights -> button remotes
    fid = max([r[1] for arr in index['cats'].values() for r in arr] + [r[1] for r in index['conv']]) + 1
    extra = {}
    for sub, cat in (('media_player', None), ('fan', 'SmartIR_Fans'), ('light', 'SmartIR_Light')):
        sdir = os.path.join(src, 'codes', sub)
        for fn in sorted(os.listdir(sdir), key=lambda x: (len(x), x)):
            d = load(os.path.join(sdir, fn))
            if not d or 'commands' not in d:
                continue
            dec = codes_of(d)
            if not dec:
                continue
            btns = []
            for name, code in flat(d['commands']):
                if isinstance(code, list):
                    code = code[0] if code else None
                if not isinstance(code, str):
                    continue
                r = dec(code)
                if not r or not r[0]:
                    continue
                m = Model()
                m.add(r[0])
                if not m.build():
                    continue
                s = m.sym(r[0])
                nm = re.sub(r'(?<=[a-z])(?=[A-Z])', ' ', name).replace('_', ' ').strip()[:40] or 'Power'
                btns.append([nm, 'S:38000:%s:%s%s' % (','.join(map(str, m.table())), s, ':%d' % r[1] if r[1] else '')])
            if not btns:
                continue
            man = FIX.get(d.get('manufacturer', '').strip(), d.get('manufacturer', '').strip()) or 'Unknown'
            c = cat or ('SmartIR_Audio' if man.lower() in AUDIO else 'SmartIR_TV')
            model = ', '.join(str(x) for x in d.get('supportedModels', []))[:60] or man
            extra.setdefault(c, {}).setdefault(man, []).append([model + ' (SmartIR)', btns])
    search_path = os.path.join(db, 'search.json')
    with open(search_path, encoding='utf-8') as f:
        search = json.load(f)
    nbtn = 0
    for c, brands in extra.items():
        arr = index['cats'].setdefault(c, [])
        for man, models in sorted(brands.items()):
            with open(os.path.join(db, 'b', '%d.json' % fid), 'w', encoding='utf-8') as f:
                json.dump(models, f, ensure_ascii=False, separators=(',', ':'))
            arr.append([man, fid, len(models)])
            for i, (m, _) in enumerate(models):
                search.append([fid, i, man + ' ' + m])
            nbtn += len(models)
            fid += 1
    with open(os.path.join(db, 'index.json'), 'w', encoding='utf-8') as f:
        json.dump(index, f, ensure_ascii=False, separators=(',', ':'))
    with open(search_path, 'w', encoding='utf-8') as f:
        json.dump(search, f, ensure_ascii=False, separators=(',', ':'))
    print('AC tables:', nac, ' AC makers:', len(actab), ' other SmartIR remotes:', nbtn)


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
