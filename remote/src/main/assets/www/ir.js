/* Vadila Remote — infrared signal engine (protocol encoders, file parsers, air-conditioner state engines).
   Pure functions: no DOM, works in the app's WebView and in node for tests.
   Patterns are arrays of microseconds: mark, space, mark, ... (always starting with a mark). */
var IR = (function () {
  'use strict';

  function fieldLSB(out, value, n) { for (var i = 0; i < n; i++) out.push((Math.floor(value / Math.pow(2, i)) & 1)); }
  function fieldMSB(out, value, n) { for (var i = n - 1; i >= 0; i--) out.push((Math.floor(value / Math.pow(2, i)) & 1)); }
  function bytesLSB(bytes) { var o = []; for (var i = 0; i < bytes.length; i++) fieldLSB(o, bytes[i] & 255, 8); return o; }
  function bytesMSB(bytes) { var o = []; for (var i = 0; i < bytes.length; i++) fieldMSB(o, bytes[i] & 255, 8); return o; }

  /* pulse-distance / pulse-width frame: header, one (mark,space) per bit, optional stop mark */
  function pdFrame(t, bits, stop) {
    var p = [];
    if (t.hm) { p.push(t.hm, t.hs); }
    for (var i = 0; i < bits.length; i++) {
      if (bits[i]) p.push(t.m1, t.s1); else p.push(t.m0, t.s0);
    }
    if (stop) p.push(stop); else p.pop(); // pulse-width codes end on the last mark
    return p;
  }
  /* Manchester: list of [level, duration] half-bits -> merged pattern starting with a mark */
  function merge(levels) {
    var p = [], cur = null, acc = 0;
    for (var i = 0; i < levels.length; i++) {
      var l = levels[i][0], d = levels[i][1];
      if (l === cur) acc += d; else { if (cur !== null) p.push([cur, acc]); cur = l; acc = d; }
    }
    if (cur !== null) p.push([cur, acc]);
    while (p.length && !p[0][0]) p.shift();
    while (p.length && !p[p.length - 1][0]) p.pop();
    return p.map(function (x) { return x[1]; });
  }

  var NEC_T = { hm: 9000, hs: 4500, m1: 560, s1: 1690, m0: 560, s0: 560 };
  var SAM_T = { hm: 4500, hs: 4500, m1: 550, s1: 1650, m0: 550, s0: 550 };
  var KAS_U = 432, KAS_T = { hm: 8 * KAS_U, hs: 4 * KAS_U, m1: KAS_U, s1: 3 * KAS_U, m0: KAS_U, s0: KAS_U };
  var SIRC_T = { hm: 2400, hs: 600, m1: 1200, s1: 600, m0: 600, s0: 600 };
  var RCA_T = { hm: 4000, hs: 4000, m1: 500, s1: 2000, m0: 500, s0: 1000 };
  var PIO_T = { hm: 8500, hs: 4225, m1: 500, s1: 1500, m0: 500, s0: 500 };

  var state = { rc5: 0, rc6: 0 };

  /* Encode a parsed (protocol, address, command) signal as in Flipper .ir files.
     Returns {freq, frames:[pattern...], gap} or null when the protocol is unknown. */
  function encode(proto, a, c) {
    a = a >>> 0; c = c >>> 0;
    var b = [];
    switch (proto) {
      case 'NEC':
        b = bytesLSB([a, ~a, c, ~c]);
        return { freq: 38000, frames: [pdFrame(NEC_T, b, 560)], gap: 40000, repeat: [9000, 2250, 560], period: 110000 };
      case 'NECext':
        b = bytesLSB([a, a >>> 8, c, c >>> 8]);
        return { freq: 38000, frames: [pdFrame(NEC_T, b, 560)], gap: 40000, repeat: [9000, 2250, 560], period: 110000 };
      case 'NEC42':
        fieldLSB(b, a & 0x1FFF, 13); fieldLSB(b, (~a) & 0x1FFF, 13); fieldLSB(b, c & 255, 8); fieldLSB(b, (~c) & 255, 8);
        return { freq: 38000, frames: [pdFrame(NEC_T, b, 560)], gap: 40000, repeat: [9000, 2250, 560], period: 110000 };
      case 'NEC42ext':
        fieldLSB(b, a & 0x3FFFFFF, 26); fieldLSB(b, c & 0xFFFF, 16);
        return { freq: 38000, frames: [pdFrame(NEC_T, b, 560)], gap: 40000, repeat: [9000, 2250, 560], period: 110000 };
      case 'Samsung32':
        b = bytesLSB([a, a, c, ~c]);
        return { freq: 38000, frames: [pdFrame(SAM_T, b, 550)], gap: 46000, period: 108000 };
      case 'RC5': case 'RC5X': {
        var t = state.rc5 ^= 1, bits = [1, proto === 'RC5' ? 1 : 0, t];
        fieldMSB(bits, a & 31, 5); fieldMSB(bits, c & 63, 6);
        var lv = [];
        bits.forEach(function (x) { if (x) { lv.push([0, 888], [1, 888]); } else { lv.push([1, 888], [0, 888]); } });
        return { freq: 36000, frames: [merge(lv)], gap: 89000, period: 113778 };
      }
      case 'RC6': {
        var t6 = state.rc6 ^= 1, lv6 = [[1, 2666], [0, 889]];
        var add = function (x, d) { if (x) lv6.push([1, d], [0, d]); else lv6.push([0, d], [1, d]); };
        add(1, 444); add(0, 444); add(0, 444); add(0, 444); add(t6, 888);
        var ab = []; fieldMSB(ab, a & 255, 8); fieldMSB(ab, c & 255, 8);
        ab.forEach(function (x) { add(x, 444); });
        return { freq: 36000, frames: [merge(lv6)], gap: 83000, period: 106000 };
      }
      case 'SIRC': case 'SIRC15': case 'SIRC20': {
        var n = proto === 'SIRC' ? 5 : proto === 'SIRC15' ? 8 : 13;
        fieldLSB(b, c & 127, 7); fieldLSB(b, a & (Math.pow(2, n) - 1), n);
        var f = pdFrame(SIRC_T, b, 0);
        return { freq: 40000, frames: [f, f, f], period: 45000 };
      }
      case 'Kaseikyo': {
        var id = (a >>> 24) & 3, vendor = (a >>> 8) & 0xFFFF, g1 = (a >>> 4) & 15, g2 = a & 15, cmd = c & 0x3FF;
        var d = [vendor & 255, vendor >>> 8, 0, 0, 0, 0];
        var vp = d[0] ^ d[1]; vp = (vp & 15) ^ (vp >>> 4);
        d[2] = (vp & 15) | (g1 << 4);
        d[3] = (g2 & 15) | ((cmd & 15) << 4);
        d[4] = (id << 6) | (cmd >>> 4);
        d[5] = d[2] ^ d[3] ^ d[4];
        return { freq: 37000, frames: [pdFrame(KAS_T, bytesLSB(d), KAS_U)], gap: 74000 };
      }
      case 'RCA':
        fieldLSB(b, a & 15, 4); fieldLSB(b, c & 255, 8); fieldLSB(b, (~a) & 15, 4); fieldLSB(b, (~c) & 255, 8);
        return { freq: 56000, frames: [pdFrame(RCA_T, b, 500)], gap: 8000 };
      case 'Pioneer': {
        b = bytesLSB([a, ~a, c, ~c]);
        var fp = pdFrame(PIO_T, b, 500);
        return { freq: 40000, frames: [fp, fp], gap: 26000 };
      }
    }
    return null;
  }

  /* Sending strength. 0: the minimum a decoder needs. 1 (default): like a real short key press - the protocol's own
     repeats (NEC repeat codes, a second frame with the same toggle bit, Sony's three frames), so a frame lost at a
     distance is not fatal and a key press is never counted twice. 2: longest press, for the far end of a room. */
  var level = 1;
  function setLevel(l) { level = l === 0 || l === 2 ? l : 1; }
  function boost(proto, e) {
    var f = e.frames[0], k, extra = 0;
    if (/^NEC/.test(proto)) { extra = level === 0 ? 0 : level === 1 ? 2 : 4; for (k = 0; k < extra; k++) e.frames.push(e.repeat); return e; }
    if (/^SIRC/.test(proto)) { e.frames = []; extra = level === 2 ? 5 : 3; for (k = 0; k < extra; k++) e.frames.push(f); return e; }
    if (proto === 'Pioneer') { e.frames = []; extra = level === 2 ? 3 : 2; for (k = 0; k < extra; k++) e.frames.push(f); return e; }
    extra = level === 0 ? 0 : level === 1 ? 1 : 2;
    if (proto === 'Kaseikyo' || proto === 'RCA' || proto === 'Samsung32' || /^RC[56]/.test(proto)) for (k = 0; k < extra; k++) e.frames.push(f);
    return e;
  }
  /* an idempotent command (an AC state) sent twice for reliability, when it fits in Android's 2 s limit */
  function twice(sg, gap) {
    if (!sg || level === 0) return sg;
    var t = 0; for (var i = 0; i < sg.pattern.length; i++) t += sg.pattern[i];
    if (2 * t + gap > 1900000) return sg;
    return { freq: sg.freq, pattern: sg.pattern.concat([gap], sg.pattern) };
  }

  /* Build one transmit pattern (all frames, gaps between them), capped at 2 s as Android requires. */
  function toPattern(enc) {
    var p = [];
    enc.frames.forEach(function (fr, i) {
      if (i > 0) {
        var gap = enc.gap || 0;
        if (enc.period) { var len = 0; enc.frames[i - 1].forEach(function (x) { len += x; }); gap = Math.max(enc.gap || 0, enc.period - len); }
        p.push(gap);
      }
      for (var j = 0; j < fr.length; j++) p.push(fr[j]);
    });
    return clamp(p);
  }
  function clamp(p) {
    var out = [], tot = 0;
    for (var i = 0; i < p.length; i++) {
      var v = Math.max(1, Math.round(p[i]));
      if (tot + v > 1950000) break;
      out.push(v); tot += v;
    }
    if (out.length % 2 === 0) out.pop(); // end on a mark
    return out;
  }

  /* Compact signal string stored in the database / remotes:
     "NECext:BF00:12ED"  (protocol:address hex:command hex, Flipper semantics)
     "R:38000:9024,4512,..." (raw) */
  var ALPHA = 'abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789';
  /* compact code: one character per pulse, indexing a table of durations; "2|abc" = send 3 times */
  function symbols(tbl, code) {
    var rep = 0, k = code.indexOf('|');
    if (k > 0) { rep = Math.min(3, parseInt(code.slice(0, k), 10) || 0); code = code.slice(k + 1); }
    var p = [];
    for (var i = 0; i < code.length; i++) { var v = tbl[ALPHA.indexOf(code.charAt(i))]; if (!(v > 0)) return null; p.push(v); }
    var out = p.slice();
    for (var r = 0; r < rep; r++) { out.push(50000); out = out.concat(p); }
    return clamp(out);
  }
  function signal(sig) {
    if (!sig) return null;
    if (sig.charAt(0) === 'S' && sig.charAt(1) === ':') {
      var q = sig.split(':');
      var pat = symbols(q[2].split(',').map(Number), (q[4] ? q[4] + '|' : '') + q[3]);
      return pat ? { freq: parseInt(q[1], 10) || 38000, pattern: pat } : null;
    }
    if (sig.charAt(0) === 'R' && sig.charAt(1) === ':') {
      var i = sig.indexOf(':', 2), freq = parseInt(sig.substring(2, i), 10) || 38000;
      var d = sig.substring(i + 1).split(',').map(function (x) { return parseInt(x, 10); }).filter(function (x) { return x > 0; });
      return { freq: freq, pattern: clamp(d) };
    }
    var s = sig.split(':');
    var e = encode(s[0], parseInt(s[1], 16), parseInt(s[2], 16));
    if (!e) return null;
    return { freq: e.freq, pattern: toPattern(boost(s[0], e)) };
  }
  function supported(sig) {
    if (!sig) return false;
    if (sig.indexOf('R:') === 0 || sig.indexOf('S:') === 0) return true;
    return /^(NEC|NECext|NEC42|NEC42ext|Samsung32|RC5|RC5X|RC6|SIRC|SIRC15|SIRC20|Kaseikyo|RCA|Pioneer):/.test(sig);
  }

  /* ---------- file formats ---------- */
  function le(hex) {
    var bs = String(hex || '').trim().split(/\s+/), v = 0;
    for (var i = 0; i < bs.length && i < 4; i++) v += (parseInt(bs[i], 16) & 255) * Math.pow(2, 8 * i);
    return v;
  }
  /* Flipper Zero .ir text -> [[name, sig], ...] */
  function parseFlipper(text) {
    var out = [], cur = {};
    function flush() {
      if (cur.name && cur.type) {
        var sig = null;
        if (cur.type === 'parsed' && cur.protocol) sig = cur.protocol + ':' + le(cur.address).toString(16).toUpperCase() + ':' + le(cur.command).toString(16).toUpperCase();
        else if (cur.type === 'raw' && cur.data) {
          var d = cur.data.trim().split(/\s+/).map(function (x) { return Math.round(parseFloat(x)); }).filter(function (x) { return x > 0; });
          if (d.length >= 4) sig = 'R:' + (Math.round(parseFloat(cur.frequency)) || 38000) + ':' + d.join(',');
        }
        if (sig) out.push([String(cur.name).trim().slice(0, 40), sig]);
      }
      cur = {};
    }
    String(text).split(/\r?\n/).forEach(function (line) {
      line = line.trim();
      if (!line || line.charAt(0) === '#') { flush(); return; }
      var k = line.indexOf(':'); if (k < 0) return;
      var key = line.slice(0, k).trim().toLowerCase(), val = line.slice(k + 1).trim();
      if (key === 'name' && cur.name) flush();
      if (key === 'data' && cur.data) { cur.data += ' ' + val; return; }
      cur[key] = val;
    });
    flush();
    return out;
  }
  /* Pronto hex (learned, 0000 type) -> sig string */
  function parsePronto(text) {
    var w = String(text).trim().split(/[\s,]+/).filter(Boolean).map(function (x) { return parseInt(x, 16); });
    if (w.length < 6 || w[0] !== 0 || w.some(isNaN)) return null;
    var period = w[1] * 0.241246, freq = Math.round(1000000 / period);
    var n1 = w[2], n2 = w[3], body = w.slice(4);
    if (body.length < 2 * (n1 + n2)) return null;
    var seq = body.slice(0, 2 * (n1 > 0 ? n1 : n2));
    if (n1 > 0 && n2 > 0) seq = body.slice(0, 2 * (n1 + n2));
    else if (n1 === 0) seq = body.slice(0, 2 * n2);
    var d = seq.map(function (x) { return Math.round(x * period); });
    return 'R:' + freq + ':' + d.join(',');
  }

  /* ---------- air conditioners (full state) ---------- */
  function rev8(x) { var r = 0; for (var i = 0; i < 8; i++) if (x & (1 << i)) r |= 1 << (7 - i); return r; }
  function inv(x) { return (~x) & 255; }
  var COOLIX_TEMP = [0, 1, 3, 2, 6, 7, 5, 4, 12, 13, 9, 8, 10, 11]; // 17..30 °C

  /* s = {power, mode:'cool|heat|dry|fan|auto', temp, fan:'auto|low|med|high', fresh(LG: turning on)} */
  var AC = {
    coolix: {
      name: 'Coolix', min: 17, max: 30,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        if (!s.power) return [0xB2, 0x7B, 0xE0];
        var m = { cool: 0, dry: 1, auto: 2, heat: 3, fan: 1 }[s.mode];
        var f = { auto: 5, low: 4, med: 2, high: 1 }[s.fan];
        if (s.mode === 'auto' || s.mode === 'dry') f = 0;
        var t = s.mode === 'fan' ? 14 : COOLIX_TEMP[Math.min(30, Math.max(17, s.temp)) - 17];
        return [0xB2, (f << 5) | 0x1F, (t << 4) | (m << 2)];
      },
      extra: { swing: [0xB2, 0x6B, 0xE0], swing_step: [0xB2, 0x0F, 0xE0], sleep: [0xB2, 0xE0, 0x03], turbo: [0xB5, 0xF5, 0xA2],
        led: [0xB5, 0xF5, 0xA5], clean: [0xB5, 0xF5, 0xAA] },
      frames: function (b) {
        var bits = [];
        b.forEach(function (x) { fieldMSB(bits, x, 8); fieldMSB(bits, inv(x), 8); });
        var f = pdFrame({ hm: 4450, hs: 4400, m1: 560, s1: 1600, m0: 560, s0: 540 }, bits, 560);
        return f.concat([5200], f);
      }
    },
    midea: {
      name: 'Midea', min: 17, max: 30,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var m = { cool: 0, dry: 1, auto: 2, heat: 3, fan: 4 }[s.mode];
        var f = { auto: 0, low: 1, med: 2, high: 3 }[s.fan];
        var t = Math.min(30, Math.max(17, s.temp)) - 17;
        var ot = Math.min(1440, Math.max(0, s.offTimer | 0)), hh = Math.floor(ot / 30);
        var tb = s.power && hh ? 0x81 | (((hh - 1) & 0x3F) << 1) : 0xFF;
        return AC.midea.sum([0xA1, (s.power ? 0x80 : 0) | (s.sleep && s.power ? 0x40 : 0) | (f << 3) | m, 0x40 | t, tb, 0xFF]);
      },
      sum: function (b5) {
        var sum = 0; for (var i = 0; i < 5; i++) sum += rev8(b5[i]);
        return b5.concat([rev8((256 - (sum & 255)) & 255)]);
      },
      extra: { swing: [0xA2, 0x01, 0xFF, 0xFF, 0xFF, 0x7C], light: [0xA2, 0x08, 0xFF, 0xFF, 0xFF, 0x75], turbo: [0xA2, 0x09, 0xFF, 0xFF, 0xFF, 0x74],
        clean: [0xA2, 0x0D, 0xFF, 0xFF, 0xFF, 0x70], quiet_on: [0xA2, 0x12, 0xFF, 0xFF, 0xFF, 0x6E], quiet_off: [0xA2, 0x13, 0xFF, 0xFF, 0xFF, 0x6F] },
      frames: function (b) {
        var t = { hm: 4450, hs: 4400, m1: 560, s1: 1600, m0: 560, s0: 540 };
        var f1 = pdFrame(t, bytesMSB(b), 560), f2 = pdFrame(t, bytesMSB(b.map(inv)), 560);
        return f1.concat([5200], f2);
      }
    },
    gree: {
      name: 'Gree', min: 16, max: 30,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var m = { auto: 0, cool: 1, dry: 2, fan: 3, heat: 4 }[s.mode];
        var f = { auto: 0, low: 1, med: 2, high: 3 }[s.fan];
        var t = Math.min(30, Math.max(16, s.temp)) - 16;
        var b = [0, 0, 0, 0x50, 0, 0x20, 0, 0];
        b[0] = m | (s.power ? 8 : 0) | (f << 4) | (s.swing ? 0x40 : 0) | (s.sleep ? 0x80 : 0);
        b[1] = t;
        b[2] = (s.light === false ? 0 : 0x20) | (s.turbo ? 0x10 : 0) | (s.xfan && (m === 1 || m === 2) ? 0x80 : 0);
        var ot = Math.min(1440, Math.max(0, s.offTimer | 0));
        if (ot >= 30 && s.power) { var hr = Math.floor(ot / 60); b[1] |= 0x80 | (ot % 60 >= 30 ? 0x10 : 0) | ((Math.floor(hr / 10) & 3) << 5); b[2] |= hr % 10; }
        b[4] = s.swing ? 1 : 0;
        return AC.gree.sum(b);
      },
      sum: function (b) {
        var sum = 10, i;
        for (i = 0; i < 4; i++) sum += b[i] & 15;
        for (i = 4; i < 7; i++) sum += b[i] >> 4;
        b[7] = (b[7] & 15) | ((sum & 15) << 4);
        return b;
      },
      frames: function (b) {
        var t = { hm: 9000, hs: 4500, m1: 620, s1: 1600, m0: 620, s0: 540 };
        var bits = bytesLSB(b.slice(0, 4)).concat([0, 1, 0]);
        var p = pdFrame(t, bits, 620);
        p.push(19980);
        var p2 = pdFrame({ m1: 620, s1: 1600, m0: 620, s0: 540 }, bytesLSB(b.slice(4)), 620);
        return p.concat(p2);
      }
    },
    lg: {
      name: 'LG', min: 16, max: 30,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var raw;
        if (!s.power) raw = 0x88C0051;
        else {
          var m = { cool: 0, dry: 1, fan: 2, auto: 3, heat: 4 }[s.mode];
          var f = { low: 0, med: 2, high: 4, auto: 5 }[s.fan];
          var t = Math.min(30, Math.max(16, s.temp)) - 15;
          raw = 0x8800000 + ((m | (s.fresh ? 0 : 8)) << 12) + (t << 8) + (f << 4);
          var x = raw >>> 4, sum = 0;
          for (var i = 0; i < 6; i++) { sum += x & 15; x >>>= 4; }
          raw += sum & 15;
        }
        return [raw];
      },
      extra: { swing: [0x8810001], led: [0x88C00A6] },
      frames: function (b, variant) {
        var bits = []; fieldMSB(bits, b[0], 28);
        var t = variant === 2 ? { hm: 3200, hs: 9850, m1: 560, s1: 1480, m0: 560, s0: 450 } : { hm: 8500, hs: 4250, m1: 550, s1: 1600, m0: 550, s0: 550 };
        return pdFrame(t, bits, 550);
      }
    },
    /* Changhong-made remotes (KKG9A-C1, KKG23B-C8, KKG29A-C1 ...) used by Changhong, Mirage, Premier, Arrow, KColor,
       Starwind, Maxell, Tronitechnik and some Beko units. 120-bit LSB-first state message; layout and checksum follow
       the protocol notes of IRremoteESP8266 (ir_Mirage). variant 1 = KKG29A-C1 family, 2 = KKG9A-C1 family. */
    mirage: {
      name: 'Changhong KKG', min: 16, max: 32,
      names: { 1: 'Changhong / Mirage KKG (النوع 1)', 2: 'Changhong / Mirage KKG (النوع 2)' },
      modes: ['cool', 'heat', 'dry', 'fan'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s, variant) {
        var m = { heat: 1, cool: 2, dry: 3, fan: 5 }[s.mode] || 2;
        var t = Math.min(32, Math.max(16, s.temp));
        var b = [0x56, 0x5C + t, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
        if (variant === 2) {
          b[4] = (m << 4) | ({ auto: 0, high: 1, med: 2, low: 3 }[s.fan] || 0);
          b[5] = (((s.swing ? 13 : 0) + (s.power ? 0 : 0x5F)) & 0x7F) << 1;
          if (s.turbo && m === 2) b[7] = 0x08;
          if (s.sleep) b[6] |= 0x80;
          b[8] = 0x0C; b[10] = 0x0C;
        } else {
          b[4] = (m << 4) | ({ auto: 0, high: 1, low: 2, med: 3 }[s.fan] || 0);
          b[5] = (s.swing ? 0x02 : 0) | (s.power ? 0 : 0xC0);
          if (s.turbo) b[8] = 0x80;
          if (s.quiet) b[3] |= 0x01;            /* Quiet */
          if (s.sleep) b[6] |= 0x08;            /* Sleep */
          if (s.led) b[5] |= 0x04;              /* display (LED) toggle, one-shot */
          if (s.clean) b[7] |= 0x40;            /* Self Clean toggle, one-shot */
          var ot = Math.min(1440, Math.max(0, s.offTimer | 0));
          if (ot > 0 && s.power) { b[4] |= 0x04; b[10] = Math.floor(ot / 60) & 0x1F; b[11] = (ot % 60) & 0x3F; }  /* off timer */
        }
        var sum = 0;
        for (var i = 0; i < 14; i++) sum += (b[i] >> 4) + (b[i] & 15);
        b[14] = sum & 255;
        return b;
      },
      frames: function (b) {
        return pdFrame({ hm: 8360, hs: 4248, m1: 554, s1: 1592, m0: 554, s0: 545 }, bytesLSB(b), 554);
      }
    },
    /* ---- Full-state protocols for Samsung, Daikin, Haier, TCL, Panasonic, Mitsubishi Electric and Toshiba.
       Byte layouts, defaults, checksums and timings follow IRremoteESP8266 (IRac mappings), and were checked
       against that library's own encoder output. ---- */
    samsung: {
      name: 'Samsung', min: 16, max: 30,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var b = [0x02, 0x92, 0x0F, 0x00, 0x00, 0x00, 0xF0, 0x01, 0x02, 0xAE, 0x71, 0x00, 0x15, 0xF0];
        var mode = { auto: 0, cool: 1, dry: 2, fan: 3, heat: 4 }[s.mode] || 0;
        var pw = s.power ? 3 : 0;
        b[6] = (b[6] & 0xCF) | (pw << 4); b[13] = (b[13] & 0xCF) | (pw << 4);
        b[12] = (b[12] & 0x8F) | (mode << 4);
        var fan = (b[12] >> 1) & 7;
        function setFan(v) { if (mode === 0 ? v !== 6 : v === 6) return; fan = v; }
        if (mode === 0) fan = 6; else if (fan === 6) fan = 0;
        b[11] = (b[11] & 0x0F) | ((Math.min(30, Math.max(16, s.temp)) - 16) << 4);
        setFan({ auto: 0, low: 2, med: 4, high: 5 }[s.fan] || 0);
        var swing = s.swing ? 2 : 7;
        var quiet = false, special = 0;
        if (s.quiet) { quiet = true; setFan(0); special = 0; }
        if (s.turbo) { special = mode === 0 ? 0 : 3; setFan(7); quiet = false; } else special = 0;  /* Powerful needs the Turbo fan, which Auto mode refuses */
        b[5] = (b[5] & 0xDF) | (quiet ? 0x20 : 0);
        b[9] = (b[9] & 0x8F) | (swing << 4);
        b[10] = (b[10] & 0x61) | (special << 1) | (s.light === false ? 0 : 0x10) | (s.clean ? 0x80 : 0);
        b[11] = (b[11] & 0xFC) | (s.clean ? 0x02 : 0);
        b[12] = (b[12] & 0xF1) | (fan << 1);
        b[13] &= 0xFB;
        var x = b.slice(0, 7).concat([0x01, 0xD2, 0x0F, 0x00, 0x00, 0x00, 0x00], b.slice(7));
        function pc(v) { var c = 0; while (v) { c += v & 1; v >>= 1; } return c; }
        for (var o = 0; o < 21; o += 7) {
          var sum = pc(x[o]) + pc(x[o + 1] & 15) + pc(x[o + 2] >> 4) + pc(x[o + 3]) + pc(x[o + 4]) + pc(x[o + 5]) + pc(x[o + 6]);
          sum = (sum ^ 255) & 255;
          x[o + 1] = (x[o + 1] & 0x0F) | ((sum & 15) << 4);
          x[o + 2] = (x[o + 2] & 0xF0) | (sum >> 4);
        }
        return x;
      },
      frames: function (b) {
        var p = [690, 17844], t = { hm: 3086, hs: 8864, m1: 586, s1: 1432, m0: 586, s0: 436 };
        for (var o = 0; o < b.length; o += 7) p = p.concat(pdFrame(t, bytesLSB(b.slice(o, o + 7)), 586), [2886]);
        p.pop(); return p;
      }
    },
    daikin: {
      name: 'Daikin', min: 16, max: 32,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var b = []; for (var i = 0; i < 35; i++) b.push(0);
        [[0, 0x11], [1, 0xDA], [2, 0x27], [4, 0xC5], [8, 0x11], [9, 0xDA], [10, 0x27], [12, 0x42], [16, 0x11], [17, 0xDA], [18, 0x27],
          [21, 0x49], [22, 0x1E], [24, 0xB0], [27, 0x06], [28, 0x60], [31, 0xC0]].forEach(function (q) { b[q[0]] = q[1]; });
        var m = { auto: 0, dry: 2, cool: 3, heat: 4, fan: 6 }[s.mode] || 0;
        b[21] = (b[21] & 0x8E) | (s.power ? 1 : 0) | (m << 4);
        b[22] = Math.min(32, Math.max(10, s.temp)) * 2;
        var fan = { auto: 10, low: 3, med: 5, high: 6 }[s.fan] || 10;
        var sw = s.swing ? 15 : 0;
        b[24] = sw | (fan << 4); b[25] = (b[25] & 0xF0) | 0;
        var quiet = !!s.quiet, pow = false, eco = false;
        if (s.turbo) { pow = true; quiet = false; eco = false; }
        if (s.econo) { eco = true; pow = false; }
        b[29] = (pow ? 1 : 0) | (quiet ? 0x20 : 0);
        b[32] = (b[32] & 0xFB) | (eco ? 4 : 0);
        b[33] = (b[33] & 0xFD) | (s.clean ? 2 : 0);
        function sum(a, z) { var t = 0; for (var k = a; k < z; k++) t += b[k]; return t & 255; }
        b[7] = sum(0, 7); b[15] = sum(8, 15); b[34] = sum(16, 34);
        return b;
      },
      frames: function (b) {
        var t = { hm: 3650, hs: 1623, m1: 428, s1: 1280, m0: 428, s0: 428 };
        var p = pdFrame({ m1: 428, s1: 1280, m0: 428, s0: 428 }, [0, 0, 0, 0, 0], 428).concat([29428]);
        p = p.concat(pdFrame(t, bytesLSB(b.slice(0, 8)), 428), [29428], pdFrame(t, bytesLSB(b.slice(8, 16)), 428), [29428], pdFrame(t, bytesLSB(b.slice(16)), 428));
        return p;
      }
    },
    haier: {
      name: 'Haier', min: 16, max: 30,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var b = []; for (var i = 0; i < 22; i++) b.push(0);
        var m = { auto: 0, cool: 1, dry: 2, heat: 4, fan: 6 }[s.mode] || 0;
        var f = { auto: 5, high: 1, med: 2, low: 3 }[s.fan] || 5;
        var t = Math.min(30, Math.max(16, s.temp)) - 16;
        var turbo = false, quiet = false;
        if (m === 1 || m === 4) { quiet = !!s.quiet; if (quiet) turbo = false; if (s.turbo) { turbo = true; quiet = false; } }
        b[0] = 0xA6;
        b[1] = (s.swing ? 0xC : 0) | (t << 4);
        b[4] = s.power ? 0x40 : 0;
        b[5] = f << 5;
        b[6] = (turbo ? 0x40 : 0) | (quiet ? 0x80 : 0);
        b[7] = m << 5;
        b[8] = s.sleep ? 0x80 : 0;
        b[12] = 0x05;               /* button: power */
        b[14] = 0xB7;
        b[16] = (f === 5 ? 0 : f) << 6;
        var a = 0, k; for (k = 0; k < 13; k++) a += b[k]; b[13] = a & 255;
        a = 0; for (k = 14; k < 21; k++) a += b[k]; b[21] = a & 255;
        return b;
      },
      frames: function (b) {
        return [3000, 3000].concat(pdFrame({ hm: 3000, hs: 4300, m1: 520, s1: 1650, m0: 520, s0: 650 }, bytesMSB(b), 520));
      }
    },
    tcl: {
      name: 'TCL', min: 16, max: 31,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var b = [0x23, 0xCB, 0x26, 0x01, 0x00, 0x24, 0x03, 0x07, 0x40, 0x00, 0x00, 0x00, 0x00, 0x03];
        var m = { heat: 1, dry: 2, cool: 3, fan: 7, auto: 8 }[s.mode] || 8;
        var fan = b[8] & 7, swv = (b[8] >> 3) & 7;
        b[5] = (b[5] & 0xFB) | (s.power ? 4 : 0);
        if (m === 7) fan = 5;
        b[6] = (b[6] & 0xF0) | m;
        var t = Math.min(31, Math.max(16, s.temp));
        b[7] = (b[7] & 0xF0) | (31 - t); b[12] &= 0xDF;
        fan = { auto: 0, low: 2, med: 3, high: 5 }[s.fan] || 0;
        swv = s.swing ? 7 : 0;
        b[12] &= 0xF7;
        if (s.turbo) { b[6] |= 0x20; fan = 5; swv = 7; } else b[6] &= 0xDF;
        b[5] = (b[5] & 0xBF) | (s.light === false ? 0x40 : 0);
        b[5] = (b[5] & 0x7F) | (s.econo ? 0x80 : 0);
        b[6] &= 0xEF;
        b[8] = (b[8] & 0xC0) | fan | (swv << 3);
        b[12] |= 0x80;
        var a = 0; for (var k = 0; k < 13; k++) a += b[k]; b[13] = a & 255;
        if (!s.quiet && !s.quietChanged) return [b];
        var q = [0x23, 0xCB, 0x26, 0x02, 0x00, s.quiet ? 0x60 : 0x40, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0];
        a = 0xF; for (k = 0; k < 13; k++) a += q[k]; q[13] = a & 255;
        return [q, b];
      },
      frames: function (list) {
        if (typeof list[0] === 'number') list = [list];
        var p = [];
        list.forEach(function (b, i) {
          if (i) p.push(100000);
          p = p.concat(pdFrame({ hm: 3000, hs: 1650, m1: 500, s1: 1050, m0: 500, s0: 325 }, bytesLSB(b), 500));
        });
        return p;
      }
    },
    panasonic: {
      name: 'Panasonic', min: 16, max: 30, freq: 36700,
      names: { 1: 'Panasonic (DKE)', 2: 'Panasonic (NKE)' },
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s, variant) {
        var b = [0x02, 0x20, 0xE0, 0x04, 0x00, 0x00, 0x00, 0x06, 0x02, 0x20, 0xE0, 0x04, 0x00, 0x00, 0x00, 0x80, 0x00, 0x00,
          0x00, 0x0E, 0xE0, 0x00, 0x00, 0x81, 0x00, 0x00, 0x00];
        var nke = variant === 2;
        b[13] &= 0xF0; b[17] = 0; b[21] &= 0xEF; b[23] = 0x81; b[25] = 0;
        if (nke) b[17] = 0x06; else { b[23] = 0x01; b[25] = 0x06; b[17] = (b[17] & 0xF0) | 6; }
        var m = { auto: 0, dry: 2, cool: 3, heat: 4, fan: 6 }[s.mode] || 0;
        b[13] = (b[13] & 0x0E) | (s.power ? 1 : 0) | (m << 4);
        var t = Math.min(30, Math.max(16, s.temp));
        b[14] = (b[14] & 0xC1) | (t << 1);
        var f = { auto: 7, low: 1, med: 2, high: 3 }[s.fan]; if (f === undefined) f = 7;
        b[16] = ((f + 3) << 4) | (s.swing ? 0xF : 3);
        b[17] = (b[17] & 0xF0) | (nke ? 6 : 0xD);
        var q = !!s.quiet, pw = false;
        if (s.turbo) { pw = true; q = false; }
        b[21] = (b[21] & 0xDE) | (q ? 1 : 0) | (pw ? 0x20 : 0);
        if (!nke) b[22] &= 0xFE;
        var a = 0xF4; for (var k = 0; k < 26; k++) a += b[k]; b[26] = a & 255;
        return b;
      },
      frames: function (b) {
        var t = { hm: 3456, hs: 1728, m1: 432, s1: 1296, m0: 432, s0: 432 };
        return pdFrame(t, bytesLSB(b.slice(0, 8)), 432).concat([10000], pdFrame(t, bytesLSB(b.slice(8)), 432));
      }
    },
    mitsubishi: {
      name: 'Mitsubishi Electric', min: 16, max: 31, once: true,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var b = [0x23, 0xCB, 0x26, 0x01, 0x00, 0x20, 0x08, 0x06, 0x30, 0x45, 0x67, 0, 0, 0, 0, 0, 0, 0];
        b[5] = (b[5] & 0xDF) | (s.power ? 0x20 : 0);
        var m = { heat: 1, dry: 2, cool: 3, auto: 4, fan: 7 }[s.mode] || 4;
        b[8] = { 4: 0x30, 3: 0x36, 2: 0x32, 1: 0x30, 7: 0x37 }[m];
        b[6] = (b[6] & 0xC7) | (m << 3);
        var t = Math.min(31, Math.max(16, s.temp));
        b[7] = (b[7] & 0xE0) | (t - 16);
        var f = { auto: 0, low: 1, med: 2, high: 3 }[s.fan] || 0;
        if (s.quiet) f = 6;
        var fa = f === 0; if (f >= 5) f--;
        var v = s.swing ? 7 : 0;
        b[9] = f | (v << 3) | 0x40 | (fa ? 0x80 : 0);
        b[16] = (b[16] & 0xC7) | (v << 3);
        b[8] = (b[8] & 0x0F) | (3 << 4);
        b[15] &= 0xDF;
        var a = 0; for (var k = 0; k < 17; k++) a += b[k]; b[17] = a & 255;
        return b;
      },
      frames: function (b) {
        var f = pdFrame({ hm: 3400, hs: 1750, m1: 450, s1: 1300, m0: 450, s0: 420 }, bytesLSB(b), 440);
        return f.concat([15500], f);
      }
    },
    toshiba: {
      name: 'Toshiba', min: 17, max: 30, once: true,
      modes: ['cool', 'heat', 'dry', 'fan', 'auto'], fans: ['auto', 'low', 'med', 'high'],
      bytes: function (s) {
        var m = { auto: 0, cool: 1, dry: 2, heat: 3, fan: 4 }[s.mode] || 0;
        var len = 9, eco = 0;
        if (s.turbo) { eco = 1; len = 10; }
        if (s.econo) { eco = 3; len = 10; }
        if (!s.power) { m = 7; len = 9; }
        var t = Math.min(30, Math.max(17, s.temp)) - 17;
        var f = { auto: 0, low: 3, med: 4, high: 5 }[s.fan] || 0;
        function msg(n, swingMsg) {
          var b = [0xF2, 0, 0, 0, 0x01, 0, 0, 0, 0, 0];
          b[2] = n - 6;
          b[4] = 0x01 | (n === 10 ? 0x08 : 0) | (n === 7 ? 0x20 : 0);
          b[5] = swingMsg ? (s.swing ? 1 : 2) : (t << 4);
          b[6] = m | (f << 5);
          b[8] = eco;
          b[1] = (~b[0]) & 255; b[3] = (~b[2]) & 255;
          b = b.slice(0, n);
          var x = 0; for (var k = 0; k < n - 1; k++) x ^= b[k]; b[n - 1] = x;
          return b;
        }
        return [msg(len, false), msg(7, true)];
      },
      frames: function (list) {
        var t = { hm: 4400, hs: 4300, m1: 580, s1: 1600, m0: 580, s0: 490 }, p = [];
        list.forEach(function (b, i) {
          var f = pdFrame(t, bytesMSB(b), 580);
          if (i) p.push(7400);
          p = p.concat(f, [7400], f);
        });
        return p;
      }
    }
  };
  /* "AC:engine[:variant]" + state -> transmit pattern */
  function acSignal(engine, variant, s, extraKey) {
    var e = AC[engine]; if (!e) return null;
    var b = extraKey ? (e.extra || {})[extraKey] : e.bytes(s, variant);
    if (!b) return null;
    return { freq: e.freq || 38000, pattern: clamp(e.frames(b, variant)), once: !!e.once };
  }

  /* ---------- air-conditioner code tables (mode -> fan -> [swing] -> temperature -> code) ---------- */
  function isNum(k) { return /^-?\d+(\.\d+)?$/.test(k); }
  function tabCode(T, st) {
    if (!st.power) return T.c.off || null;
    var node = T.c[st.mode] || T.c[T.modes[0]];
    for (var guard = 0; guard < 5 && node && typeof node === 'object'; guard++) {
      var keys = Object.keys(node); if (!keys.length) return null;
      var next = null;
      if (keys.every(isNum)) {
        var best = null, bd = 1e9;
        keys.forEach(function (k) { var d = Math.abs(parseFloat(k) - st.temp); if (d < bd) { bd = d; best = k; } });
        next = node[best];
      } else if (T.swings && T.swings.length && keys.some(function (k) { return T.swings.indexOf(k) >= 0; }) && !keys.some(function (k) { return T.fans.indexOf(k) >= 0; })) {
        next = node[st.swing] || node[T.swings[0]] || node[keys[0]];
      } else {
        next = node[st.fan];
        if (next == null) for (var i = 0; i < T.fans.length && next == null; i++) next = node[T.fans[i]];
        if (next == null) next = node[keys[0]];
      }
      node = next;
    }
    return typeof node === 'string' ? node : null;
  }
  function tabSignal(T, st) {
    var code = tabCode(T, st);
    if (!code) return null;
    var p = symbols(T.t, code);
    return p ? { freq: 38000, pattern: p } : null;
  }

  /* ---------- button names -> canonical keys (power, vol_up, ...) ---------- */
  var CANON = [
    ['power_off', /^(power ?off|pwr ?off|off|discrete ?off|standby ?off|turn ?off|ac ?off)$/],
    ['power_on', /^(power ?on|pwr ?on|on|discrete ?on|turn ?on|ac ?on)$/],
    ['power', /(^|[^a-z])(power|pwr|on ?off|on\/off|onoff|standby|stand by|stby)([^a-z]|$)/],
    ['vol_up', /^(vol(ume)? ?(up|\+|plus|u)|v ?\+|v ?up|volume ?\+|vol ?\+)$/],
    ['vol_dn', /^(vol(ume)? ?(dn|down|dwn|-|minus|d)|v ?-|v ?(down|dn)|volume ?-|vol ?-)$/],
    ['ch_up', /^(ch(annel)? ?(up|\+|next|plus|u)|ch ?\+|p ?\+|p ?max|p ?up|prog(ram)? ?(\+|up)|page ?up|pg ?up|chan ?up)$/],
    ['ch_dn', /^(ch(annel)? ?(dn|down|dwn|-|prev|minus|d)|ch ?-|p ?-|p ?min|p ?(down|dn)|prog(ram)? ?(-|down|dn)|page ?down|pg ?dn|chan ?down)$/],
    ['mute', /^(mute|muting|mute ?on ?\/? ?off|silence|audio ?mute|av ?mute|tv ?mute)$/],
    ['input', /^(input|source|sources|src|av|tv ?\/ ?av|av ?\/ ?tv|inputs|input ?select|ext|tv ?\/ ?video|video|hdmi|input ?source|signal|tv ?input)$/],
    ['ok', /^(ok|enter|select|confirm|center|ok ?\/? ?enter|enter ?\/? ?ok|sel)$/],
    ['up', /^(up|arrow ?up|cursor ?up|nav ?up|up ?arrow|dir ?up)$/],
    ['down', /^(down|dn|arrow ?down|cursor ?down|nav ?down|down ?arrow|dir ?down)$/],
    ['left', /^(left|arrow ?left|cursor ?left|nav ?left|left ?arrow|dir ?left)$/],
    ['right', /^(right|arrow ?right|cursor ?right|nav ?right|right ?arrow|dir ?right)$/],
    ['back', /^(back|return|ret|go ?back|previous ?menu)$/],
    ['exit', /^(exit|quit|esc)$/],
    ['home', /^(home|smart ?hub|smart|smart ?tv|dashboard|my ?apps|apps)$/],
    ['menu', /^(menu|settings|setup|setting|options|option|tools|quick ?menu|q ?menu)$/],
    ['info', /^(info|information|display|disp|osd|i|status)$/],
    ['guide', /^(guide|epg|program ?guide|tv ?guide)$/],
    ['playpause', /^(play ?\/? ?pause|pause ?\/? ?play|play ?pause|play ?pa)$/],
    ['play', /^play$/], ['pause', /^pause$/], ['stop', /^stop$/],
    ['ff', /^(ff|fast ?forward|fast ?fwd|fast ?fo|fwd|forward|>>|f ?fwd|ffwd|scan ?\+)$/],
    ['rew', /^(rew|rewind|fr|fast ?rewind|fast ?ba|backward|reverse|rev|<<|rwd|f ?rew|scan ?-)$/],
    ['next', /^(next|skip ?\+|skip ?next|next ?track|skip ?fwd)$/],
    ['prev', /^(prev|previous|skip ?-|skip ?prev|prev ?track|skip ?back)$/],
    ['rec', /^(rec|record)$/],
    ['red', /^(colou?r ?)?red$/], ['green', /^(colou?r ?)?green$/], ['yellow', /^(colou?r ?)?yellow$/], ['blue', /^(colou?r ?)?blue$/],
    ['last', /^(last|recall|prev ?ch|pre ?ch|flashback|q ?view)$/]
  ];
  for (var dg = 0; dg <= 9; dg++) CANON.push(['d' + dg, new RegExp('^(' + dg + '|num ?' + dg + '|key ?' + dg + '|digit ?' + dg + '|btn ?' + dg + '|n' + dg + ')$')]);
  function norm(n) { return String(n).toLowerCase().replace(/[_.]+/g, ' ').replace(/\s+/g, ' ').trim(); }
  function canon(name) {
    var n = norm(name);
    for (var i = 0; i < CANON.length; i++) if (CANON[i][1].test(n)) return CANON[i][0];
    return null;
  }

  /* key that is equal for the same code whether stored parsed or as a raw capture */
  function key(code) {
    if (/^RC[56]/.test(code)) return code;
    var s = signal(code); if (!s) return code;
    var p = s.pattern, i = p[0] > 2000 ? 2 : 0, marks = [], spaces = [];
    for (var j = i; j + 1 < p.length; j += 2) { if (p[j + 1] > 6000) break; marks.push(p[j]); spaces.push(p[j + 1]); }
    if (spaces.length < 8) return code;
    var mm = Math.min.apply(null, marks), ms = Math.min.apply(null, spaces), out = i ? Math.round(p[0] / 1000) + '/' + Math.round(p[1] / 1000) + ':' : '';
    for (var k = 0; k < spaces.length; k++) out += (marks[k] > 1.6 * mm ? 2 : 0) + (spaces[k] > 1.6 * ms ? 1 : 0);
    return out;
  }
  /* Device family = protocol + device address: codes of one family drive the same device, whatever the model.
     Raw captures of NEC and Samsung frames are decoded so they join their family too. */
  function famPattern(p) {
    if (!p || p.length < 66 || p[0] < 3500) return null;
    var hs = p[1], kind = p[0] > 7000 && hs > 3500 && hs < 5500 ? 'N' : p[0] > 3500 && p[0] < 5500 && hs > 3500 && hs < 5500 ? 'S' : null;
    if (!kind) return null;
    var bits = [];
    for (var i = 2; i + 1 < p.length && bits.length < 32; i += 2) {
      if (p[i] > 1200) return null;
      bits.push(p[i + 1] > 1100 ? 1 : 0);
    }
    if (bits.length < 32) return null;
    var b0 = 0, b1 = 0, b2 = 0, b3 = 0;
    for (var k = 0; k < 8; k++) { b0 |= bits[k] << k; b1 |= bits[8 + k] << k; b2 |= bits[16 + k] << k; b3 |= bits[24 + k] << k; }
    if ((b2 ^ b3) !== 255) return null;
    if (kind === 'S') return b0 === b1 ? 'S:' + b0.toString(16) : null;
    return 'N:' + ((b0 ^ b1) === 255 ? b0.toString(16) : (b0 | (b1 << 8)).toString(16));
  }
  function fam(code) {
    if (!code) return null;
    var q = code.split(':'), p = q[0];
    if (p === 'R' || p === 'S') { var sg = signal(code); return sg ? famPattern(sg.pattern) : null; }
    var a = parseInt(q[1], 16);
    if (isNaN(a)) return null;
    if (p === 'NEC') return 'N:' + (a & 255).toString(16);
    if (p === 'NECext') return 'N:' + ((((a >> 8) & 255) ^ (a & 255)) === 255 ? (a & 255) : a).toString(16);
    if (p === 'Samsung32') return 'S:' + (a & 255).toString(16);
    if (p === 'RC5X') return 'RC5:' + a.toString(16);
    return p + ':' + a.toString(16);
  }

  /* default "on" state used to test an AC table: cooling, 24 °C, automatic fan */
  function tabDefault(T) {
    var fan = T.fans.filter(function (f) { return /auto/i.test(f); })[0] || T.fans[0];
    var mode = T.modes.indexOf('cool') >= 0 ? 'cool' : T.modes[0];
    return { power: true, mode: mode, fan: fan, temp: Math.min(T.max, Math.max(T.min, 24)), swing: T.swings[0] };
  }
  /* several signals of one carrier in one transmission, a gap between them; ends[i] = µs when code i finishes */
  function burst(sigs, gap) {
    var p = [], ends = [], t = 0;
    sigs.forEach(function (sg, i) {
      if (i > 0) { p.push(gap); t += gap; }
      for (var k = 0; k < sg.pattern.length; k++) { p.push(sg.pattern[k]); t += sg.pattern[k]; }
      ends.push(t);
    });
    return { freq: sigs.length ? sigs[0].freq : 38000, pattern: p, ends: ends, total: t };
  }
  function duration(sg) { var t = 0; for (var i = 0; i < sg.pattern.length; i++) t += sg.pattern[i]; return t; }

  return {
    norm: norm, canon: canon, key: key, tabDefault: tabDefault, burst: burst, duration: duration,
    setLevel: setLevel, level: function () { return level; }, twice: twice, fam: fam, famPattern: famPattern,
    tabCode: tabCode, tabSignal: tabSignal,
    encode: encode, toPattern: toPattern, signal: signal, supported: supported,
    parseFlipper: parseFlipper, parsePronto: parsePronto,
    AC: AC, acSignal: acSignal, _state: state, _pd: pdFrame, _merge: merge
  };
})();
if (typeof module !== 'undefined') module.exports = IR;
