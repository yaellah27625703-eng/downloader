#!/usr/bin/env python3
"""Builds the remote-code database bundled in the app (assets/www/db) from Flipper-IRDB (CC0).

usage: python3 build_db.py <Flipper-IRDB checkout> <output dir>

Output:
  index.json   {"cats": {"TVs": [[brand, file_id, models], ...], ...}, "conv": [[BRAND, file_id, models], ...]}
  search.json  [[file_id, model_index, "Brand Model"], ...]
  b/<id>.json  [[model, [[button, signal], ...]], ...]
A signal is "Protocol:ADDRESS:COMMAND" (hex, Flipper semantics) or "R:<frequency>:<µs,µs,...>" for raw captures.
"""
import datetime, json, os, re, shutil, sys, collections

PROTOS = {'NEC', 'NECext', 'NEC42', 'NEC42ext', 'Samsung32', 'RC5', 'RC5X', 'RC6', 'SIRC', 'SIRC15', 'SIRC20', 'Kaseikyo', 'RCA', 'Pioneer'}
POWER = re.compile(r'power|pwr|on.?off|standby', re.I)


def parse(path):
    sigs, cur = [], {}
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith('#'):
                if cur:
                    sigs.append(cur)
                    cur = {}
                continue
            if ':' not in line:
                continue
            k, v = line.split(':', 1)
            k, v = k.strip().lower(), v.strip()
            if k == 'name' and cur.get('name') is not None:
                sigs.append(cur)
                cur = {}
            if k in ('filetype', 'version'):
                continue
            cur[k] = v
    if cur:
        sigs.append(cur)
    return [s for s in sigs if 'name' in s and 'type' in s]


def le(hexbytes):
    return sum(int(b, 16) << (8 * i) for i, b in enumerate(hexbytes.split()[:4]))


def compact(sig):
    if sig['type'] == 'parsed':
        if sig.get('protocol') not in PROTOS:
            return None
        try:
            return '%s:%X:%X' % (sig['protocol'], le(sig['address']), le(sig['command']))
        except (KeyError, ValueError):
            return None
    if sig['type'] == 'raw':
        try:
            freq = int(float(sig.get('frequency', '38000')))
            data = [int(float(x)) for x in sig.get('data', '').split()]
        except ValueError:
            return None
        data = [x for x in data if x > 0]
        return 'R:%d:%s' % (freq, ','.join(map(str, data))) if len(data) >= 4 else None
    return None


def buttons(path):
    out, seen = [], set()
    for s in parse(path):
        c = compact(s)
        if not c:
            continue
        name = re.sub(r'\s+', ' ', s['name'].replace('_', ' ')).strip()[:40]
        if (name.lower(), c) in seen:
            continue
        seen.add((name.lower(), c))
        out.append([name, c])
    return out


# TVs missing from Flipper-IRDB. Saivod CRT sets: standard RC5 address 0 (usual on Vestel / Beko chassis).
EXTRA_TVS = {'Saivod': [['CRT (RC5)', [['Power', 'RC5:0:C'], ['Mute', 'RC5:0:D'], ['Vol up', 'RC5:0:10'], ['Vol dn', 'RC5:0:11'],
    ['Ch next', 'RC5:0:20'], ['Ch prev', 'RC5:0:21'], ['Info', 'RC5:0:F'], ['Source', 'RC5:0:38']]
    + [[str(d), 'RC5:0:%X' % d] for d in range(10)]]]}


def main(root, out):
    shutil.rmtree(out, ignore_errors=True)
    os.makedirs(os.path.join(out, 'b'))
    cats = collections.OrderedDict()
    conv = collections.defaultdict(list)
    for dp, dn, fn in os.walk(root):
        dn.sort()
        if '.git' in dp.split(os.sep):
            continue
        for f in sorted(fn):
            if not f.endswith('.ir'):
                continue
            full = os.path.join(dp, f)
            parts = os.path.relpath(full, root).split(os.sep)
            model = re.sub(r'\s+', ' ', f[:-3].replace('_', ' ')).strip()
            b = buttons(full)
            if not b:
                continue
            if parts[0] == '_Converted_':
                if len(parts) < 4:
                    continue
                if parts[1] == 'Other':
                    brand = parts[2]
                else:
                    brand = parts[3]
                    if len(parts) > 5:
                        model = ' '.join(p.replace('Unknown_', '').replace('_', ' ') for p in parts[4:-1] + [model]).strip()
                conv[brand.replace('_', ' ').strip().upper()].append([model, b])
            else:
                brand = parts[1].replace('_', ' ').strip() if len(parts) > 2 else 'Generic'
                if len(parts) > 3:
                    model = ' '.join(p.replace('_', ' ') for p in parts[2:-1] + [model]).strip()
                cats.setdefault(parts[0], collections.OrderedDict()).setdefault(brand, []).append([model, b])

    for brand, models in EXTRA_TVS.items():
        cats.setdefault('TVs', collections.OrderedDict()).setdefault(brand, []).extend(models)

    state = {'id': 0}
    search = []

    def put(models, label):
        models.sort(key=lambda m: (0 if any(POWER.search(n) for n, _ in m[1]) else 1, -len(m[1]), m[0].lower()))
        fid = state['id']
        with open(os.path.join(out, 'b', '%d.json' % fid), 'w', encoding='utf-8') as fh:
            json.dump(models, fh, ensure_ascii=False, separators=(',', ':'))
        for i, (m, _) in enumerate(models):
            search.append([fid, i, label + ' ' + m])
        state['id'] += 1
        return fid

    index = {'v': 1, 'built': datetime.date.today().isoformat(), 'cats': {}, 'conv': []}
    for cat, brands in cats.items():
        index['cats'][cat] = [[b, put(ms, b), len(ms)] for b, ms in sorted(brands.items(), key=lambda kv: kv[0].lower())]
    for b, ms in sorted(conv.items()):
        index['conv'].append([b, put(ms, b), len(ms)])
    for name, obj in (('index.json', index), ('search.json', search)):
        with open(os.path.join(out, name), 'w', encoding='utf-8') as fh:
            json.dump(obj, fh, ensure_ascii=False, separators=(',', ':'))
    print('brand files:', state['id'], ' models:', len(search))


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2])
