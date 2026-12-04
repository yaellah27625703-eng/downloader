#!/usr/bin/env node
/* Builds the lists used by automatic detection (db/scan/<mode>.json): for each device type, every distinct
   test code (volume-up, power, or an AC "on, cool 24 °C" command) with the brands/models that use it,
   most widespread first. Run after build_db.py and build_smartir.py:
     node build_scan.js <db dir>                                                                        */
'use strict';
const fs = require('fs');
const path = require('path');
const IR = require(path.join(__dirname, '..', 'src', 'main', 'assets', 'www', 'ir.js'));

const db = process.argv[2];
const index = JSON.parse(fs.readFileSync(path.join(db, 'index.json'), 'utf8'));

const POP = {
  tv: ['Samsung', 'LG', 'TCL', 'Hisense', 'Sony', 'Haier', 'Xiaomi', 'Toshiba', 'Philips', 'Panasonic', 'Sharp', 'Hitachi', 'JVC', 'Akai', 'Daewoo', 'Thomson', 'Grundig', 'Telefunken', 'Strong', 'Vizio'],
  rcv: ['STARSAT', 'GEANT', 'TIGER', 'STRONG', 'HUMAX', 'TELESYSTEM', 'TECHNISAT', 'QMAX', 'SUPERMAX', 'STARMAX', 'FERGUSON'],
  sound: ['Samsung', 'LG', 'Sony', 'JBL', 'Bose', 'Xiaomi', 'TCL', 'Philips', 'Yamaha', 'Denon', 'Pioneer', 'Onkyo'],
  proj: ['Epson', 'BenQ', 'Optoma', 'ViewSonic', 'Acer', 'Sony', 'NEC', 'Panasonic', 'Xiaomi'],
  fan: ['Dyson', 'Xiaomi', 'Honeywell', 'Rowenta', 'Tefal', 'Lasko', 'Midea'],
  box: ['Xiaomi', 'Android', 'Amazon', 'Apple', 'Roku', 'Nvidia', 'Google'],
  ac: ['GREE', 'Midea', 'LG', 'Samsung', 'TCL', 'Haier', 'Hisense', 'Carrier', 'Tornado', 'Unionaire', 'Daikin', 'Toshiba', 'Panasonic', 'Sharp', 'Mitsubishi Electric', 'Fujitsu', 'Hitachi', 'AUX', 'Chigo', 'Kelvinator', 'Electra', 'Beko', 'York', 'ZAMIL', 'Electrolux', 'Hyundai', 'Whirlpool']
};
const RECEIVERS = ['STARSAT', 'GEANT', 'TIGER', 'STRONG', 'HUMAX', 'QMAX', 'SUPERMAX', 'TELESYSTEM', 'STARMAX', 'FERGUSON', 'TECHNISAT', 'DREAMBOX', 'VU+', 'ECHOSTAR', 'TOPFIELD', 'EDISION', 'OCTAGON', 'HOMECAST', 'DIGIQUEST', 'SKYMASTER', 'FREESKY', 'DISH NETWORK', 'DISH', 'SKY', 'COOLSAT', 'COOL SAT', 'DUOSAT', 'GOLDEN INTERSTAR', 'GOLDEN MEDIA', 'CANALSAT', 'TELESTAR', 'MAXX', 'GLOBALSAT'];
const MODES = {
  tv_vol: { group: 'tv', cats: ['TVs', 'SmartIR_TV'], keys: ['vol_up'] },
  tv_pwr: { group: 'tv', cats: ['TVs', 'SmartIR_TV'], keys: ['power', 'power_on'] },
  rcv_vol: { group: 'rcv', cats: ['Cable_Boxes', 'DVB-T', 'TV_Tuner'], conv: RECEIVERS, keys: ['vol_up'] },
  rcv_pwr: { group: 'rcv', cats: ['Cable_Boxes', 'DVB-T', 'TV_Tuner'], conv: RECEIVERS, keys: ['power', 'power_on'] },
  sound_vol: { group: 'sound', cats: ['SoundBars', 'Speakers', 'SmartIR_Audio', 'Audio_and_Video_Receivers'], keys: ['vol_up'] },
  proj_pwr: { group: 'proj', cats: ['Projectors'], keys: ['power', 'power_on'] },
  fan_pwr: { group: 'fan', cats: ['Fans', 'SmartIR_Fans'], keys: ['power', 'power_on'] },
  box_pwr: { group: 'box', cats: ['Streaming_Devices'], keys: ['power', 'power_on'] },
  ac_on: { group: 'ac', cats: ['ACs'], conv: ['ZAMIL'], keys: ['power_on', 'power', 'power_off'], ac: true }
};
const ENGINE_BRANDS = {
  'gree:0': ['GREE', 'Tosot', 'Sinclair'],
  'coolix:0': ['Midea', 'Carrier', 'Electrolux', 'York', 'Beko', 'ZAMIL', 'Ballu', 'Timberk', 'Airmax', 'Ariston', 'Ferroli', 'Royal Clima'],
  'midea:0': ['Midea', 'Carrier', 'Comfee'],
  'lg:1': ['LG'], 'lg:2': ['LG', 'Friedrich'],
  'samsung:0': ['Samsung'], 'daikin:0': ['Daikin'], 'haier:0': ['Haier'], 'tcl:0': ['TCL'], 'panasonic:1': ['Panasonic'], 'panasonic:2': ['Panasonic'],
  'mitsubishi:0': ['Mitsubishi', 'Mitsubishi Electric'], 'toshiba:0': ['Toshiba'],
  'mirage:1': ['Changhong', 'Mirage', 'Premier', 'Arrow', 'KColor', 'Starwind', 'Tronitechnik', 'Beko'],
  'mirage:2': ['Changhong', 'Mirage', 'Maxell', 'Premier', 'Arrow', 'KColor', 'Starwind', 'Beko']
};

function bonus(group, brand) {
  const list = POP[group] || [];
  const i = list.findIndex(x => x.toLowerCase() === String(brand).toLowerCase());
  return i < 0 ? 0 : Math.max(5, 60 - 3 * i);
}
function findBtn(buttons, keys) {
  for (const k of keys) for (const b of buttons) if (IR.canon(b[0]) === k) return b;
  return null;
}
const fileCache = {};
function brandFile(id) {
  if (!fileCache[id]) fileCache[id] = JSON.parse(fs.readFileSync(path.join(db, 'b', id + '.json'), 'utf8'));
  return fileCache[id];
}

fs.mkdirSync(path.join(db, 'scan'), { recursive: true });
const summary = [];
for (const [mode, cfg] of Object.entries(MODES)) {
  const files = [];
  for (const c of cfg.cats) for (const r of index.cats[c] || []) files.push([r[0], r[1]]);
  for (const r of index.conv) if ((cfg.conv || []).indexOf(r[0]) >= 0) files.push([r[0], r[1]]);
  const byKey = new Map();
  const add = (k, entry) => {
    let e = byKey.get(k);
    if (!e) { e = { c: entry.c, w: 0, b: [], n: 0, r: [], bc: {} }; byKey.set(k, e); }
    if (entry.b) { if (e.b.indexOf(entry.b) < 0) e.b.push(entry.b); e.bc[entry.b] = (e.bc[entry.b] || 0) + 1; }
    e.n += entry.n || 1;
    if (entry.r && e.r.length < 12) e.r.push(entry.r);
    e.w = Math.max(e.w, entry.w0 || 0);
    e.bonus = Math.max(e.bonus || 0, bonus(cfg.group, entry.b));
  };
  if (cfg.ac) {
    let k = 0;
    for (const [ev, brands] of Object.entries(ENGINE_BRANDS)) {
      const [engine, variant] = ev.split(':');
      const sg = IR.acSignal(engine, +variant, { power: true, mode: 'cool', temp: 24, fan: 'auto', fresh: true });
      let sigKey = keyOfPattern(sg.pattern);
      if (byKey.has(sigKey)) sigKey += '#' + ev;  // variants that differ only late in the message
      byKey.set(sigKey, { c: 'E:' + ev, w: 100000 - (k++), b: brands.slice(), n: 0, r: [], bonus: 0, bc: {}, fixed: true });
    }
    for (const [man, list] of index.actab || []) {
      for (const [tkey] of list) {
        const T = JSON.parse(fs.readFileSync(path.join(db, 'ac', tkey + '.json'), 'utf8'));
        let code = IR.tabCode(T, IR.tabDefault(T));
        if (!code) continue;
        let rep = '';
        const bar = code.indexOf('|');
        if (bar > 0) { rep = ':' + code.slice(0, bar); code = code.slice(bar + 1); }
        const sig = 'S:38000:' + T.t.join(',') + ':' + code + rep;
        const sg = IR.signal(sig);
        if (!sg) continue;
        add(keyOfPattern(sg.pattern), { c: sig, b: man, r: 'T:' + tkey, w0: 500 });
      }
    }
  }
  for (const [brand, fid] of files) {
    brandFile(fid).forEach((m, i) => {
      const buttons = m[1].filter(b => IR.supported(b[1]));
      let b = findBtn(buttons, cfg.keys);
      if (!b && cfg.ac) b = buttons.find(x => /cool|heat|auto|mode|on/i.test(x[0])) || null;
      if (!b) return;
      if (/service|factory|svc/i.test(m[0])) return;
      let sigKey;
      if (/^RC[56]/.test(b[1])) sigKey = b[1];
      else { const sg = IR.signal(b[1]); if (!sg) return; sigKey = keyOfPattern(sg.pattern); }
      add(sigKey, { c: b[1], b: brand, r: [fid, i], w0: cfg.ac ? 100 : 0 });
    });
  }
  const list = Array.from(byKey.values()).map(e => {
    const w = e.w + e.n * 2 + (e.bonus || 0) * (cfg.ac ? 5 : 1);
    const brands = e.fixed ? e.b : e.b.slice().sort((x, y) => (bonus(cfg.group, y) - bonus(cfg.group, x)) || ((e.bc[y] || 0) - (e.bc[x] || 0)) || x.localeCompare(y));
    return { c: e.c, w, b: brands.slice(0, 8), n: e.n, r: e.r };
  }).sort((a, b) => b.w - a.w);
  fs.writeFileSync(path.join(db, 'scan', mode + '.json'), JSON.stringify({ v: 1, mode, list }));
  summary.push(mode + ':' + list.length);
}
console.log('scan lists', summary.join(' '));

/* deep lists: every other distinct test code in the whole database (all device types, all brands), so a device
   missing from the common lists can still be found: <mode>_all.json */
const allFiles = [];
for (const arr of Object.values(index.cats)) for (const r of arr) allFiles.push([r[0], r[1]]);
for (const r of index.conv) allFiles.push([r[0], r[1]]);
const deepSummary = [];
for (const [mode, cfg] of Object.entries(MODES)) {
  const main = JSON.parse(fs.readFileSync(path.join(db, 'scan', mode + '.json'), 'utf8')).list;
  const have = new Set();
  for (const e of main) {
    const sg = e.c.indexOf('E:') === 0 ? null : IR.signal(e.c);
    if (sg) have.add(/^RC[56]/.test(e.c) ? e.c : keyOfPattern(sg.pattern));
  }
  const byKey = new Map();
  for (const [brand, fid] of allFiles) {
    brandFile(fid).forEach((m, i) => {
      if (cfg.ac && !/air ?con|conditioner|(^|[^a-z])a\/?c([^a-z]|$)|klima|clim|split|aircon|cool|heat/i.test(m[0] + ' ' + brand)) return;
      const buttons = m[1].filter(b => IR.supported(b[1]));
      const b = findBtn(buttons, cfg.keys);
      if (!b || /service|factory|svc/i.test(m[0])) return;
      let k;
      if (/^RC[56]/.test(b[1])) k = b[1];
      else { const sg = IR.signal(b[1]); if (!sg) return; k = keyOfPattern(sg.pattern); }
      if (have.has(k)) return;
      let e = byKey.get(k);
      if (!e) { e = { c: b[1], b: [], n: 0, r: [] }; byKey.set(k, e); }
      if (e.b.indexOf(brand) < 0 && e.b.length < 8) e.b.push(brand);
      e.n++;
      if (e.r.length < 8) e.r.push([fid, i]);
    });
  }
  const list = Array.from(byKey.values()).sort((a, b) => b.n - a.n).map(e => ({ c: e.c, w: e.n, b: e.b, n: e.n, r: e.r }));
  fs.writeFileSync(path.join(db, 'scan', mode + '_all.json'), JSON.stringify({ v: 1, mode: mode + '_all', list }));
  deepSummary.push(mode + '_all:' + list.length);
}
console.log('deep lists', deepSummary.join(' '));

/* families: protocol + device address -> models (most buttons first), to repair or add single buttons */
const fams = new Map();
for (const [brand, fid] of allFiles) {
  brandFile(fid).forEach((m, i) => {
    const count = {};
    let best = null;
    for (const b of m[1]) {
      if (!IR.supported(b[1])) continue;
      const f = IR.fam(b[1]);
      if (!f) continue;
      count[f] = (count[f] || 0) + 1;
      if (!best || count[f] > count[best]) best = f;
    }
    if (!best || count[best] < 2) return;
    if (!fams.has(best)) fams.set(best, []);
    fams.get(best).push([fid, i, m[1].length]);
  });
}
const famOut = {};
let famModels = 0;
for (const [f, list] of fams) {
  if (list.length < 2) continue;
  list.sort((a, b) => b[2] - a[2]);
  famOut[f] = list.slice(0, 120).map(x => [x[0], x[1]]);
  famModels += famOut[f].length;
}
fs.writeFileSync(path.join(db, 'fam.json'), JSON.stringify(famOut));
console.log('families', Object.keys(famOut).length, 'models', famModels);

/* same idea as IR.key(), from a ready pattern */
function keyOfPattern(p) {
  const i = p[0] > 2000 ? 2 : 0, marks = [], spaces = [];
  for (let j = i; j + 1 < p.length; j += 2) { if (p[j + 1] > 6000) break; marks.push(p[j]); spaces.push(p[j + 1]); }
  if (spaces.length < 8) return p.slice(0, 40).join(',');
  const mm = Math.min(...marks), ms = Math.min(...spaces);
  let out = i ? Math.round(p[0] / 1000) + '/' + Math.round(p[1] / 1000) + ':' : '';
  for (let k = 0; k < spaces.length; k++) out += (marks[k] > 1.6 * mm ? 2 : 0) + (spaces[k] > 1.6 * ms ? 1 : 0);
  return out;
}

/* NEC sweep for unknown (mostly Chinese, white-label) TVs: their remotes are nearly always 8-bit NEC, but with an
   address that no stored remote uses. So try every address with the power / volume-up commands that NEC TV remotes
   use most, after the deep lists (<mode>_nec.json). nec_layout.json keeps, for NEC TV remotes, which command each
   key usually has (overall, and given the power or volume-up command), to build a likely full remote once the
   address is known. */
{
  const tvFiles = [];
  for (const cn of ['TVs', 'SmartIR_TV', 'Monitors']) for (const r of index.cats[cn] || []) tvFiles.push(r[1]);
  const necRe = /^NEC:([0-9A-F]+):([0-9A-F]+)$/i;
  const cnt = { power: {}, vol_up: {} }, glob = {}, byP = {}, byV = {};
  const inc = (o, k, c) => { o[k] = o[k] || {}; o[k][c] = (o[k][c] || 0) + 1; };
  for (const fid of tvFiles) for (const m of brandFile(fid)) {
    const keys = {};
    for (const b of m[1]) { const k = IR.canon(b[0]); const x = necRe.exec(b[1]); if (k && x && !keys[k]) keys[k] = [x[1].toUpperCase(), x[2].toUpperCase()]; }
    const anchor = keys.power || keys.vol_up; if (!anchor) continue;
    const addr = anchor[0];
    const P = keys.power && keys.power[0] === addr ? keys.power[1] : null, V = keys.vol_up && keys.vol_up[0] === addr ? keys.vol_up[1] : null;
    if (P) cnt.power[P] = (cnt.power[P] || 0) + 1;
    if (V) cnt.vol_up[V] = (cnt.vol_up[V] || 0) + 1;
    for (const k in keys) {
      if (keys[k][0] !== addr) continue;
      const c = keys[k][1];
      inc(glob, k, c);
      if (P) { byP[P] = byP[P] || {}; inc(byP[P], k, c); }
      if (V) { byV[V] = byV[V] || {}; inc(byV[V], k, c); }
    }
  }
  const top = (o, n) => Object.entries(o || {}).sort((a, b) => b[1] - a[1]).slice(0, n).map(x => x[0]);
  const lay = o => { const r = {}; for (const k in o) r[k] = top(o[k], 12); return r; };
  const layout = { g: lay(glob), p: {}, v: {} };
  for (const P in byP) layout.p[P] = lay(byP[P]);
  for (const V in byV) layout.v[V] = lay(byV[V]);
  fs.writeFileSync(path.join(db, 'scan', 'nec_layout.json'), JSON.stringify(layout));
  const sweepSummary = [];
  for (const [mode, key, n] of [['tv_pwr', 'power', 10], ['tv_vol', 'vol_up', 8]]) {
    const have = new Set();
    for (const f of [mode + '.json', mode + '_all.json']) for (const e of JSON.parse(fs.readFileSync(path.join(db, 'scan', f), 'utf8')).list) {
      const x = necRe.exec(e.c); if (x) have.add(parseInt(x[1], 16) + ':' + parseInt(x[2], 16));
    }
    const cmds = top(cnt[key], n), list = [];
    for (const c of cmds) for (let a = 0; a < 256; a++) {
      if (have.has(a + ':' + parseInt(c, 16))) continue;
      list.push({ c: 'NEC:' + a.toString(16).toUpperCase() + ':' + c, w: 0, b: [], n: 0, r: [], sw: 1 });
    }
    fs.writeFileSync(path.join(db, 'scan', mode + '_nec.json'), JSON.stringify({ v: 1, mode: mode + '_nec', list }));
    sweepSummary.push(mode + '_nec:' + list.length + ' (' + cmds.join(',') + ')');
  }
  console.log('nec sweep', sweepSummary.join(' '));
}
