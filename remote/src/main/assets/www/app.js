/* Vadila Remote — app logic (ES5 so it runs on older Android WebViews). */
(function () {
  'use strict';
  var A = window.Android || null;
  var PREVIEW = !A;

  /* ---------------- helpers ---------------- */
  function $(s, r) { return (r || document).querySelector(s); }
  function esc(s) { return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) { return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]; }); }
  function h(tag, attrs, kids) {
    var el = document.createElement(tag);
    if (attrs) for (var k in attrs) {
      if (!attrs.hasOwnProperty(k) || attrs[k] == null || attrs[k] === false) continue;
      if (k === 'html') el.innerHTML = attrs[k];
      else if (k === 'text') el.textContent = attrs[k];
      else if (k.indexOf('on') === 0) el.addEventListener(k.slice(2), attrs[k]);
      else el.setAttribute(k, attrs[k] === true ? '' : attrs[k]);
    }
    (kids || []).forEach(function (c) { if (c == null) return; el.appendChild(typeof c === 'string' ? document.createTextNode(c) : c); });
    return el;
  }
  function uid() { return Date.now().toString(36) + Math.random().toString(36).slice(2, 7); }
  function store(k, v) {
    try {
      if (arguments.length > 1) { localStorage.setItem('vr:' + k, JSON.stringify(v)); return v; }
      var s = localStorage.getItem('vr:' + k); return s ? JSON.parse(s) : null;
    } catch (e) { return null; }
  }
  function niceBrand(b) {
    if (!b) return '';
    if (b !== b.toUpperCase() || b.length <= 4 || /\d/.test(b)) return b;
    return b.toLowerCase().replace(/(^|[\s\-+&\/])([a-z])/g, function (m, a, c) { return a + c.toUpperCase(); });
  }
  function devSub(r) {
    var b = niceBrand(r.brand || ''), m = r.model || '';
    if (b && m.toLowerCase().indexOf(b.toLowerCase()) === 0) return m;
    return [b, m].filter(Boolean).join(' · ');
  }

  /* ---------------- icons ---------------- */
  var P = {
    power: '<path d="M12 3v8"/><path d="M6.3 6.8a8 8 0 1 0 11.4 0"/>',
    input: '<path d="M3 12h11"/><path d="M10 8l4 4-4 4"/><path d="M14 4h5a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-5"/>',
    mute: '<path d="M4 9v6h4l5 4V5L8 9H4z"/><path d="M17 9.5l4 5M21 9.5l-4 5"/>',
    up: '<path d="M6 15l6-6 6 6"/>', down: '<path d="M6 9l6 6 6-6"/>', left: '<path d="M15 6l-6 6 6 6"/>', right: '<path d="M9 6l6 6-6 6"/>',
    back: '<path d="M9 14L4 9l5-5"/><path d="M4 9h11a5 5 0 0 1 0 10h-3"/>',
    home: '<path d="M3 11l9-8 9 8"/><path d="M5 10v10h14V10"/>',
    menu: '<path d="M4 6h16M4 12h16M4 18h16"/>',
    play: '<path d="M7 4l12 8-12 8z"/>', pause: '<path d="M8 5v14M16 5v14"/>',
    pp: '<path d="M4 5l8 7-8 7z"/><path d="M16 5v14M20 5v14"/>',
    stop: '<rect x="6" y="6" width="12" height="12" rx="1.5"/>',
    ff: '<path d="M3 6l8 6-8 6zM12 6l8 6-8 6z"/>', rew: '<path d="M21 6l-8 6 8 6zM12 6l-8 6 8 6z"/>',
    next: '<path d="M5 6l9 6-9 6z"/><path d="M18 6v12"/>', prev: '<path d="M19 6l-9 6 9 6z"/><path d="M6 6v12"/>',
    info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v6M12 7.5v.5"/>',
    exit: '<path d="M6 6l12 12M18 6L6 18"/>', close: '<path d="M6 6l12 12M18 6L6 18"/>',
    guide: '<rect x="3" y="4" width="18" height="16" rx="2"/><path d="M3 9h18M8 4v16"/>',
    rec: '<circle cx="12" cy="12" r="6"/>',
    tv: '<rect x="2" y="4" width="20" height="13" rx="2"/><path d="M8 21h8M12 17v4"/>',
    ac: '<rect x="2" y="4" width="20" height="9" rx="2.5"/><path d="M6 10h12"/><path d="M7.5 16.5c0 1.6-1 2.2-1 3.5M12 16.5V20M16.5 16.5c0 1.6 1 2.2 1 3.5"/>',
    rcv: '<rect x="2" y="13" width="20" height="7" rx="1.5"/><path d="M6 16.5h.01M10 16.5h4"/><path d="M6.5 9.5a7 7 0 0 1 11 0"/><path d="M9.3 11a3.4 3.4 0 0 1 5.4 0"/>',
    box: '<rect x="3" y="9" width="18" height="8" rx="2.5"/><path d="M7.5 13h.01"/><path d="M9 9l-3-5M15 9l3-5"/>',
    fan: '<circle cx="12" cy="11" r="1.6"/><path d="M12 9.4C11 5.5 12.2 2.5 15 2.8c2.6.3 1.6 4.2-3 6.6z"/><path d="M13.4 11.8c3.9 1 6.1 3.5 4.8 5.9-1.2 2.2-4.3-.4-4.8-5.9z"/><path d="M10.6 11.9c-2.9 2.8-6 3.4-7 1-1-2.4 2.8-3.6 7-1z"/><path d="M12 13v8M8 21h8"/>',
    proj: '<rect x="2" y="8" width="20" height="9" rx="2.5"/><circle cx="15" cy="12.5" r="2.6"/><path d="M5.5 12.5h4M6 17v2M18 17v2"/>',
    sound: '<rect x="6" y="2" width="12" height="20" rx="2.5"/><circle cx="12" cy="14" r="3.6"/><circle cx="12" cy="6.6" r="1.1"/>',
    amp: '<rect x="2" y="7" width="20" height="10" rx="2"/><circle cx="16" cy="12" r="2.6"/><path d="M5 10h5M5 14h5"/>',
    disc: '<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="2.5"/><path d="M12 5.5a6.5 6.5 0 0 1 6.5 6.5"/>',
    light: '<path d="M9 18h6M10 21h4"/><path d="M12 3a6 6 0 0 0-3.6 10.8c.7.6 1.1 1.3 1.1 2.2h5c0-.9.4-1.6 1.1-2.2A6 6 0 0 0 12 3z"/>',
    heat: '<path d="M12 3c1 3 5 5 5 10a5 5 0 0 1-10 0c0-2 1-3.5 2-4.5 0 2 1 3 2 3 0-3-1-5 1-8.5z"/>',
    air: '<path d="M3 8h11a3 3 0 1 0-3-3"/><path d="M3 12h15a3 3 0 1 1-3 3"/><path d="M3 16h7"/>',
    cam: '<path d="M3 8h4l2-3h6l2 3h4v11H3z"/><circle cx="12" cy="13" r="3.5"/>',
    car: '<path d="M3 13l2-6h14l2 6v5H3z"/><path d="M3 13h18M7 15.5h.01M17 15.5h.01"/>',
    game: '<rect x="2" y="7" width="20" height="10" rx="5"/><path d="M7 10v4M5 12h4M15.5 11h.01M18 13h.01"/>',
    misc: '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
    db: '<ellipse cx="12" cy="5" rx="8" ry="3"/><path d="M4 5v14c0 1.7 3.6 3 8 3s8-1.3 8-3V5"/><path d="M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3"/>',
    file: '<path d="M14 3H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V9z"/><path d="M14 3v6h6"/><path d="M12 18v-6M9 15l3 3 3-3"/>',
    plus: '<path d="M12 5v14M5 12h14"/>', minus: '<path d="M5 12h14"/>',
    search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.5-3.5"/>',
    gear: '<circle cx="12" cy="12" r="3"/><path d="M19.4 15a1.7 1.7 0 0 0 .3 1.8l.1.1a2 2 0 1 1-2.8 2.8l-.1-.1a1.7 1.7 0 0 0-1.8-.3 1.7 1.7 0 0 0-1 1.5V21a2 2 0 1 1-4 0v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1a2 2 0 1 1-2.8-2.8l.1-.1a1.7 1.7 0 0 0 .3-1.8 1.7 1.7 0 0 0-1.5-1H3a2 2 0 1 1 0-4h.1a1.7 1.7 0 0 0 1.5-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1a2 2 0 1 1 2.8-2.8l.1.1a1.7 1.7 0 0 0 1.8.3H9a1.7 1.7 0 0 0 1-1.5V3a2 2 0 1 1 4 0v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.8-.3l.1-.1a2 2 0 1 1 2.8 2.8l-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1H21a2 2 0 1 1 0 4h-.1a1.7 1.7 0 0 0-1.5 1z"/>',
    trash: '<path d="M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3"/>',
    edit: '<path d="M4 20h4L19 9l-4-4L4 16z"/><path d="M13.5 6.5l4 4"/>',
    check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
    fwd: '<path d="M15 6l-6 6 6 6"/>', bk: '<path d="M9 6l6 6-6 6"/>',
    beam: '<circle cx="5" cy="12" r="2"/><path d="M10 8.5a5 5 0 0 1 0 7"/><path d="M13.5 5.5a9.5 9.5 0 0 1 0 13"/><path d="M17 3a13.5 13.5 0 0 1 0 18"/>',
    cool: '<path d="M12 2v20M3.3 7l17.4 10M3.3 17L20.7 7"/><path d="M9.5 3.5L12 6l2.5-2.5M9.5 20.5L12 18l2.5 2.5"/>',
    sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.5 1.5M17.5 17.5L19 19M5 19l1.5-1.5M17.5 6.5L19 5"/>',
    drop: '<path d="M12 3s6 6.5 6 11a6 6 0 0 1-12 0c0-4.5 6-11 6-11z"/>',
    auto: '<path d="M7 19l5-14 5 14M9 14h6"/>',
    swing: '<path d="M4 8c4-4 12-4 16 0"/><path d="M4 16c4 4 12 4 16 0"/><path d="M12 7v10"/>',
    bolt: '<path d="M13 2L4 14h7l-1 8 9-12h-7z"/>',
    dots: '<circle cx="12" cy="5" r="1.2"/><circle cx="12" cy="12" r="1.2"/><circle cx="12" cy="19" r="1.2"/>',
    save: '<path d="M5 3h11l3 3v15H5z"/><path d="M8 3v5h7M8 21v-7h8v7"/>',
    swap: '<path d="M7 7h13l-3-3M17 17H4l3 3"/>',
    phone: '<rect x="6" y="2" width="12" height="20" rx="2.5"/><path d="M11 18h2"/>',
    clock: '<circle cx="12" cy="12" r="8.5"/><path d="M12 7.5V12l3 2"/>',
    moon: '<path d="M20 14.5A8 8 0 0 1 9.5 4a8 8 0 1 0 10.5 10.5z"/>',
    leaf: '<path d="M5 19c0-8 5-13 15-14 0 10-5 15-13 15"/><path d="M5 19c3-4 6-6 9-8"/>',
    thermo: '<path d="M10 14.5V5a2 2 0 0 1 4 0v9.5a4 4 0 1 1-4 0z"/><path d="M12 9v7"/>',
    speaker: '<path d="M4 9.5v5h3.5L12 18.5v-13L7.5 9.5z"/><path d="M15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11"/>',
    list: '<path d="M9 6h11M9 12h11M9 18h11"/><path d="M4.5 6h.01M4.5 12h.01M4.5 18h.01"/>',
    loop: '<path d="M17 2l3 3-3 3"/><path d="M4 11V9a4 4 0 0 1 4-4h12"/><path d="M7 22l-3-3 3-3"/><path d="M20 13v2a4 4 0 0 1-4 4H4"/>',
    vibrate: '<rect x="8" y="4" width="8" height="16" rx="2"/><path d="M4 8v8M20 8v8"/>',
    palette: '<path d="M12 3a9 9 0 1 0 0 18c1.1 0 1.7-.8 1.7-1.7 0-1-.8-1.4-.8-2.3 0-1 .8-1.6 1.8-1.6H17a4 4 0 0 0 4-4C21 6.8 17 3 12 3z"/><path d="M7.5 11h.01M10 7h.01M15 7h.01"/>',
    spark: '<path d="M12 3l2.2 5.8L20 11l-5.8 2.2L12 19l-2.2-5.8L4 11l5.8-2.2z"/>',
    hash: '<path d="M5 9h14M5 15h14M10 4l-2 16M16 4l-2 16"/>',
    restore: '<path d="M3 12a9 9 0 1 0 3-6.7"/><path d="M3 4v5h5"/>',
    star: '<path d="M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z"/>'
  };
  var PAL = {
    red: ['#FF7B7F', '#E8383E'], green: ['#3FDDA4', '#0B9A6A'], purple: ['#B39BFF', '#7046E8'], indigo: ['#8E97FF', '#4B47DD'],
    amber: ['#FFCB47', '#DB8A06'], cyan: ['#3ED3F0', '#0A8FB5'], yellow: ['#FFD84D', '#E2A000'], orange: ['#FF9A4D', '#E2372C'],
    blue: ['#5B9BFF', '#2756D6'], teal: ['#3FE0C9', '#0B9488'], violet: ['#9C8CFF', '#5A45E2'], rose: ['#FF7EBE', '#D42A7E'],
    sky: ['#7FD8FF', '#1588CF'], slate: ['#8796AE', '#3C4A61']
  };
  /* small gradient tile with a white glyph, number or colour swatch */
  function tile(glyph, size, pal, opt) {
    opt = opt || {};
    var c = PAL[pal] || PAL.slate, id = 'tg_' + pal;
    var inner = opt.text != null ? '<text x="12" y="16.3" text-anchor="middle" font-size="' + (String(opt.text).length > 2 ? 8 : 11) + '" font-weight="800" fill="#fff" font-family="system-ui,sans-serif">' + esc(opt.text) + '</text>'
      : '<g transform="translate(5 5) scale(.5833)" fill="none" stroke="#fff" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round">' + (P[glyph] || P.spark) + '</g>';
    var bg = opt.swatch ? '<rect width="24" height="24" rx="7.5" fill="' + opt.swatch + '"/><rect x="1" y="1" width="22" height="22" rx="6.5" fill="none" stroke="#fff" stroke-opacity=".55" stroke-width="1.4"/>'
      : '<defs><linearGradient id="' + id + '" x1="0" y1="0" x2=".9" y2="1"><stop offset="0" stop-color="' + c[0] + '"/><stop offset="1" stop-color="' + c[1] + '"/></linearGradient></defs><rect width="24" height="24" rx="7.5" fill="url(#' + id + ')"/><path d="M0 7.5A7.5 7.5 0 0 1 7.5 0h9A7.5 7.5 0 0 1 24 7.5V9C17 11 7 11 0 8z" fill="#fff" opacity=".13"/>';
    return '<svg class="tile" viewBox="0 0 24 24" style="width:' + size + 'px;height:' + size + 'px" aria-hidden="true">' + bg + (opt.swatch ? '' : inner) + '</svg>';
  }
  function hexA(hex, a) { var n = parseInt(hex.slice(1), 16); return 'rgba(' + (n >> 16) + ',' + ((n >> 8) & 255) + ',' + (n & 255) + ',' + a + ')'; }
  /* coloured glyph on a soft tinted disc, for remote keys */
  function gl(glyph, pal) { var c = (PAL[pal] || PAL.slate)[0]; return '<span class="gl" style="color:' + c + ';background:' + hexA(c, .17) + '">' + ic(glyph) + '</span>'; }
  function ic(name, cls) { return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"' + (cls ? ' class="' + cls + '"' : '') + '>' + (P[name] || P.misc) + '</svg>'; }

  /* ---------------- state ---------------- */
  var S = {
    remotes: store('remotes') || [],
    macros: store('macros') || [],
    set: store('settings') || {}
  };
  function setDefault(k, v) { if (S.set[k] === undefined) S.set[k] = v; }
  setDefault('haptic', true); setDefault('volKeys', true); setDefault('repeat', true); setDefault('theme', 'dark');
  function save() { store('remotes', S.remotes); store('macros', S.macros); store('settings', S.set); }
  function applyTheme() { document.documentElement.className = S.set.theme === 'light' ? 'light' : ''; if (A && A.setTheme) try { A.setTheme(S.set.theme); } catch (e) {} }
  applyTheme();

  /* ---------------- categories ---------------- */
  var RECEIVERS = ['STARSAT', 'GEANT', 'TIGER', 'STRONG', 'HUMAX', 'QMAX', 'SUPERMAX', 'TELESYSTEM', 'STARMAX', 'FERGUSON', 'TECHNISAT', 'DREAMBOX', 'VU+', 'ECHOSTAR', 'TOPFIELD', 'EDISION', 'OCTAGON', 'HOMECAST', 'DIGIQUEST', 'SKYMASTER', 'FREESKY', 'DISH NETWORK', 'DISH', 'SKY', 'COOLSAT', 'COOL SAT', 'DUOSAT', 'GOLDEN INTERSTAR', 'GOLDEN MEDIA', 'CANALSAT', 'TELESTAR', 'STARMAX', 'MAXX', 'GLOBALSAT'];
  var CATS = [
    { k: 'tv', ar: 'تلفاز', ic: 'tv', kind: 'tv', cats: ['TVs', 'Monitors', 'Touchscreen_Displays', 'SmartIR_TV'], conv: 'same', pop: ['Samsung', 'LG', 'TCL', 'Hisense', 'Sony', 'Haier', 'Xiaomi', 'Toshiba', 'Philips', 'Panasonic', 'Sharp', 'Hitachi', 'JVC', 'Akai', 'Daewoo', 'Thomson', 'Grundig', 'Telefunken', 'Strong'] },
    { k: 'ac', ar: 'مكيف', ic: 'ac', kind: 'ac', cats: ['ACs'], conv: 'same', extraConv: ['ZAMIL'], pop: ['GREE', 'Midea', 'LG', 'Samsung', 'TCL', 'Haier', 'Hisense', 'Carrier', 'Tornado', 'Unionaire', 'Daikin', 'Toshiba', 'Panasonic', 'Sharp', 'Mitsubishi Electric', 'Fujitsu', 'Hitachi', 'AUX', 'Chigo', 'Kelvinator', 'Electra', 'Beko', 'York', 'ZAMIL', 'Electrolux', 'Hyundai', 'Whirlpool', 'Tosot', 'Sinclair', 'Airwell'] },
    { k: 'rcv', ar: 'رسيفر', ic: 'rcv', kind: 'tv', cats: ['Cable_Boxes', 'DVB-T', 'TV_Tuner'], extraConv: RECEIVERS, pop: ['STARSAT', 'GEANT', 'TIGER', 'STRONG', 'HUMAX', 'TELESYSTEM', 'TECHNISAT', 'QMAX', 'SUPERMAX', 'STARMAX'] },
    { k: 'box', ar: 'تي في بوكس', ic: 'box', kind: 'tv', cats: ['Streaming_Devices', 'Multimedia'], pop: ['Xiaomi', 'Android', 'Amazon', 'Apple', 'Roku', 'Nvidia'] },
    { k: 'fan', ar: 'مروحة', ic: 'fan', kind: 'generic', cats: ['Fans', 'SmartIR_Fans'], pop: ['Dyson', 'Xiaomi', 'Honeywell', 'Rowenta', 'Tefal', 'Lasko', 'Midea'] },
    { k: 'proj', ar: 'بروجكتور', ic: 'proj', kind: 'tv', cats: ['Projectors'], conv: 'same', pop: ['Epson', 'BenQ', 'Optoma', 'ViewSonic', 'Acer', 'Sony', 'NEC', 'Panasonic', 'Xiaomi'] },
    { k: 'sound', ar: 'ساوندبار ومكبر صوت', ic: 'sound', kind: 'tv', cats: ['SoundBars', 'Speakers', 'SmartIR_Audio'], pop: ['Samsung', 'LG', 'Sony', 'JBL', 'Bose', 'Xiaomi', 'TCL', 'Philips', 'Hisense'] },
    { k: 'amp', ar: 'أمبليفاير ومسرح منزلي', ic: 'amp', kind: 'tv', cats: ['Audio_and_Video_Receivers', 'CD_Players', 'MiniDisc'], conv: 'same', pop: ['Sony', 'Yamaha', 'Denon', 'Onkyo', 'Pioneer', 'Samsung', 'LG', 'Philips'] },
    { k: 'disc', ar: 'DVD وبلوراي', ic: 'disc', kind: 'tv', cats: ['DVD_Players', 'Blu-Ray', 'VCR', 'Laserdisc'], conv: 'same', pop: ['Samsung', 'LG', 'Sony', 'Philips', 'Panasonic', 'Toshiba'] },
    { k: 'light', ar: 'إضاءة LED', ic: 'light', kind: 'generic', cats: ['LED_Lighting', 'SmartIR_Light'], pop: [] },
    { k: 'heat', ar: 'مدفأة وسخان', ic: 'heat', kind: 'generic', cats: ['Heaters', 'Fireplaces'], pop: [] },
    { k: 'air', ar: 'منقي ومرطب هواء', ic: 'air', kind: 'generic', cats: ['Air_Purifiers', 'Humidifiers', 'Dust_Collectors'], pop: [] },
    { k: 'cam', ar: 'كاميرا', ic: 'cam', kind: 'generic', cats: ['Cameras', 'CCTV'], pop: [] },
    { k: 'car', ar: 'شاشة السيارة', ic: 'car', kind: 'tv', cats: ['Car_Multimedia', 'Head_Units'], pop: [] },
    { k: 'game', ar: 'ألعاب وأجهزة ترفيه', ic: 'game', kind: 'generic', cats: ['Consoles', 'Toys'], pop: [] },
    { k: 'misc', ar: 'أجهزة أخرى', ic: 'misc', kind: 'generic', cats: ['Miscellaneous', 'Vacuum_Cleaners', 'Bidet', 'Clocks', 'Computers', 'Converters', 'Digital_Signs', 'Handicap_Ceiling_Lifts', 'KVM', 'Picture_Frames', 'Universal_TV_Remotes', 'Videoconferencing', 'Whiteboards', 'Window_cleaners'], pop: [] },
    { k: 'all', ar: 'القاعدة الموسّعة', ic: 'db', kind: 'tv', cats: [], conv: 'all', pop: ['SAMSUNG', 'LG', 'SONY', 'PHILIPS', 'PANASONIC', 'TOSHIBA', 'SHARP', 'HITACHI', 'JVC', 'STARSAT', 'HUMAX'] }
  ];
  function cat(k) { for (var i = 0; i < CATS.length; i++) if (CATS[i].k === k) return CATS[i]; return CATS[CATS.length - 1]; }

  /* ---------------- database ---------------- */
  var DB = { index: null, files: {}, search: null };
  function asset(path) {
    if (A) {
      return new Promise(function (res, rej) {
        try { var s = A.asset(path); if (s) res(s); else rej(new Error('missing ' + path)); } catch (e) { rej(e); }
      });
    }
    return fetch(path).then(function (r) { if (!r.ok) throw new Error(r.status); return r.text(); });
  }
  function json(path) { return asset(path).then(function (s) { return JSON.parse(s); }); }
  function loadIndex() {
    if (DB.index) return Promise.resolve(DB.index);
    return json('db/index.json').then(function (x) { DB.index = x; return x; });
  }
  DB.tabs = {};
  function acTable(key) {
    if (DB.tabs[key]) return Promise.resolve(DB.tabs[key]);
    return json('db/ac/' + key + '.json').then(function (x) { DB.tabs[key] = x; return x; });
  }
  function brandFile(id) {
    if (DB.files[id]) return Promise.resolve(DB.files[id]);
    return json('db/b/' + id + '.json').then(function (x) { DB.files[id] = x; return x; });
  }
  function brandsFor(c) {
    var map = {}, out = [], idx = DB.index;
    function add(name, file, n, isConv) {
      var key = name.toLowerCase();
      var b = map[key];
      if (!b) { b = map[key] = { name: name, files: [], conv: [], n: 0 }; out.push(b); }
      (isConv ? b.conv : b.files).push(file); b.n += n;
    }
    c.cats.forEach(function (cn) { (idx.cats[cn] || []).forEach(function (r) { add(r[0], r[1], r[2], false); }); });
    var convBy = {};
    idx.conv.forEach(function (r) { convBy[r[0].toLowerCase()] = r; });
    if (c.k === 'ac') (idx.actab || []).forEach(function (r) {
      var key = r[0].toLowerCase(), b = map[key];
      if (!b) { b = map[key] = { name: r[0], files: [], conv: [], n: 0 }; out.push(b); }
      b.tabs = (b.tabs || []).concat(r[1]); b.n += r[1].length;
    });
    if (c.conv === 'all') idx.conv.forEach(function (r) { add(r[0], r[1], r[2], true); });
    else {
      if (c.conv === 'same') out.slice().forEach(function (b) { var r = convBy[b.name.toLowerCase()]; if (r) { b.conv.push(r[1]); b.n += r[2]; } });
      (c.extraConv || []).forEach(function (nm) { var r = convBy[nm.toLowerCase()]; if (r && !map[nm.toLowerCase()]) add(r[0], r[1], r[2], true); });
    }
    out.sort(function (a, b) { return a.name.toLowerCase() < b.name.toLowerCase() ? -1 : 1; });
    return out;
  }

  /* ---------------- button names ---------------- */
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
  var AR = {
    power: 'تشغيل/إيقاف', power_on: 'تشغيل', power_off: 'إيقاف', vol_up: 'رفع الصوت', vol_dn: 'خفض الصوت', ch_up: 'القناة +', ch_dn: 'القناة −',
    mute: 'كتم', input: 'المصدر', ok: 'موافق', up: 'أعلى', down: 'أسفل', left: 'يسار', right: 'يمين', back: 'رجوع', exit: 'خروج', home: 'الرئيسية',
    menu: 'القائمة', info: 'معلومات', guide: 'الدليل', playpause: 'تشغيل/إيقاف مؤقت', play: 'تشغيل', pause: 'إيقاف مؤقت', stop: 'إيقاف', ff: 'تقديم',
    rew: 'ترجيع', next: 'التالي', prev: 'السابق', rec: 'تسجيل', red: 'أحمر', green: 'أخضر', yellow: 'أصفر', blue: 'أزرق', last: 'القناة السابقة'
  };
  var WORDS = {
    speed: 'السرعة', fan: 'المروحة', mode: 'الوضع', timer: 'المؤقت', swing: 'التأرجح', oscillate: 'التأرجح', osc: 'التأرجح', oscillation: 'التأرجح', rotate: 'الدوران', rotation: 'الدوران',
    light: 'الإضاءة', led: 'الإضاءة', lamp: 'المصباح', temp: 'الحرارة', temperature: 'الحرارة', cool: 'تبريد', cold: 'تبريد', cooling: 'تبريد', heat: 'تدفئة', heating: 'تدفئة', dry: 'تجفيف', dh: 'تجفيف',
    dehumidify: 'تجفيف', dehumidifier: 'تجفيف', auto: 'تلقائي', sleep: 'نوم', eco: 'توفير', turbo: 'تيربو', high: 'عالٍ', hi: 'عالٍ', low: 'منخفض', lo: 'منخفض', mid: 'متوسط', med: 'متوسط', medium: 'متوسط',
    brightness: 'السطوع', bright: 'السطوع', brighter: 'سطوع +', dimmer: 'سطوع −', dim: 'تعتيم', color: 'اللون', colour: 'اللون', red: 'أحمر', green: 'أخضر', blue: 'أزرق', white: 'أبيض', yellow: 'أصفر',
    orange: 'برتقالي', purple: 'بنفسجي', pink: 'وردي', cyan: 'سماوي', warm: 'دافئ', flash: 'وميض', fade: 'تلاشي', strobe: 'ستروب', smooth: 'ناعم', on: 'تشغيل', off: 'إيقاف', up: '+', down: '−',
    plus: '+', minus: '−', wind: 'الهواء', natural: 'طبيعي', breeze: 'نسيم', ion: 'أيونات', ionizer: 'أيونات', filter: 'الفلتر', reset: 'إعادة ضبط', clean: 'تنظيف', power: 'تشغيل/إيقاف',
    humidity: 'الرطوبة', mist: 'الرذاذ', display: 'الشاشة', lock: 'قفل', child: 'الأطفال', direction: 'الاتجاه', horizontal: 'أفقي', vertical: 'عمودي', quiet: 'هادئ', silent: 'صامت', night: 'ليلي',
    zoom: 'تكبير', focus: 'التركيز', keystone: 'تصحيح الصورة', freeze: 'تجميد', blank: 'إخفاء الصورة', menu: 'القائمة', enter: 'موافق', ok: 'موافق', back: 'رجوع', exit: 'خروج', mute: 'كتم'
  };
  var PHRASES = {
    'ch list': 'قائمة القنوات', 'channel list': 'قائمة القنوات', 'subtitle': 'الترجمة', 'subtitles': 'الترجمة', 'sttl': 'الترجمة', 'audio': 'الصوت', 'sleep': 'مؤقت النوم',
    'aspect': 'أبعاد الصورة', 'ratio': 'أبعاد الصورة', 'p size': 'حجم الصورة', 'size': 'حجم الصورة', 'p mode': 'وضع الصورة', 'picture mode': 'وضع الصورة', 'picture': 'الصورة',
    's mode': 'وضع الصوت', 'smode': 'وضع الصوت', 'sound mode': 'وضع الصوت', 'sound': 'الصوت', 'text': 'النص', 'teletext': 'النص', 'txt': 'النص', 'text mix': 'النص',
    'fav': 'المفضلة', 'favorite': 'المفضلة', 'favourite': 'المفضلة', 'list': 'القائمة', 'eject': 'إخراج', 'open close': 'فتح/إغلاق', 'repeat': 'تكرار', 'tv': 'التلفاز',
    'still': 'تجميد', 'pip': 'صورة داخل صورة', 'tools': 'الأدوات', 'search': 'بحث', 'clear': 'مسح', 'title': 'العنوان', 'top menu': 'القائمة الرئيسية', 'language': 'اللغة',
    'lang': 'اللغة', 'radio': 'الراديو', 'tv radio': 'تلفاز/راديو', 'slow': 'بطيء', 'shuffle': 'عشوائي', 'cinema': 'سينما', 'game': 'ألعاب', 'music': 'موسيقى', 'movie': 'أفلام',
    'surround': 'محيطي', 'bluetooth': 'بلوتوث', 'bt': 'بلوتوث', 'bt pair': 'إقران بلوتوث', 'optical': 'بصري', 'bass': 'الجهير', 'treble': 'الحدة', 'num input': 'إدخال رقم',
    'cancel': 'إلغاء', 'help': 'مساعدة', 'timer': 'المؤقت', 'brightness': 'السطوع', 'contrast': 'التباين', 'mode': 'الوضع', 'auto': 'تلقائي', 'memory': 'الذاكرة', 'mts': 'لغة الصوت', 'sap': 'لغة الصوت', 'dual i ii': 'لغة الصوت'
  };
  function label(name) {
    var c = canon(name);
    if (c) return AR[c] || (c.charAt(0) === 'd' ? c.slice(1) : name);
    if (PHRASES[norm(name)]) return PHRASES[norm(name)];
    var n = norm(name).replace(/\+/g, ' + ').replace(/-/g, ' - ').replace(/\s+/g, ' ').trim();
    var parts = n.split(' '), out = [], all = true;
    parts.forEach(function (w) {
      if (/^\d+$/.test(w)) out.push(w);
      else if (w === '+' || w === '-') out.push(w === '+' ? '+' : '−');
      else if (/^\d+c$/.test(w)) out.push(w.slice(0, -1) + '°');
      else if (WORDS[w]) out.push(WORDS[w]);
      else all = false;
    });
    out = out.filter(function (w, i) { return i === 0 || w !== out[i - 1]; });
    return all && out.length ? out.join(' ') : name;
  }
  var COLORS = { red: '#E5484D', green: '#30A46C', blue: '#3E63DD', yellow: '#F5D90A', white: '#F1F3F5', orange: '#F76808', purple: '#8E4EC6', pink: '#E93D82', cyan: '#05A2C2', violet: '#6E56CF', warm: '#FFB86B', cold: '#9AD8FF' };
  var KEYART = [
    [/^(off|power ?off|turn ?off|pwr ?off)$/, 'power', 'red'], [/^(on|power ?on|turn ?on|pwr ?on)$/, 'power', 'green'],
    [/power|pwr|on ?\/? ?off|standby|stby/, 'power', 'red'],
    [/timer|delay|clock|hour|\bhr\b/, 'clock', 'purple'], [/sleep|night/, 'moon', 'indigo'], [/eco|energy|saver|save/, 'leaf', 'green'],
    [/turbo|boost|powerful|jet|rapid|strong/, 'bolt', 'amber'], [/swing|osc|rotat|louver|direction|vane|flap|sweep/, 'swing', 'cyan'],
    [/bright|dimmer|\bdim\b/, 'sun', 'yellow'], [/light|led|lamp|disp(lay)?\b|led/, 'light', 'yellow'],
    [/temp|°|\bdeg|thermo/, 'thermo', 'orange'], [/heat|warm/, 'heat', 'orange'], [/cool|cold|ice|snow/, 'cool', 'blue'],
    [/dry|dehum|humid|mist|\bdh\b/, 'drop', 'teal'], [/speed|\bfan\b|wind|breeze|\bair\b|blow/, 'fan', 'green'],
    [/mode|function|program|prog|auto/, 'spark', 'violet'], [/mute/, 'mute', 'rose'], [/vol/, 'speaker', 'blue'],
    [/\bch\b|channel|chan|page|prog/, 'list', 'indigo'], [/input|source|hdmi|\bav\b|usb|aux|tv\/?video/, 'input', 'sky'],
    [/menu|setting|setup|option|tools/, 'menu', 'violet'], [/\bok\b|enter|select|confirm/, 'check', 'violet'],
    [/back|return|exit|esc|cancel/, 'back', 'amber'], [/home|smart/, 'home', 'green'], [/info|guide|epg/, 'info', 'cyan'],
    [/play|pause/, 'pp', 'slate'], [/stop/, 'stop', 'slate'], [/rec(ord)?\b/, 'rec', 'red'], [/\bff\b|forward|fwd|>>/, 'ff', 'slate'],
    [/rew|rewind|<</, 'rew', 'slate'], [/next|skip/, 'next', 'slate'], [/prev/, 'prev', 'slate'],
    [/fav|star/, 'star', 'amber'], [/netflix|youtube|prime|disney|hulu|app/, 'play', 'red']
  ];
  function keyArt(name, size) {
    var n = norm(name);
    if (/^\d{1,3}$/.test(n)) return tile(null, size, 'slate', { text: n });
    var cm = n.replace(/^colou?r ?/, '');
    if (COLORS[cm]) return tile(null, size, null, { swatch: COLORS[cm] });
    if (/(^|\s)(up|\+|plus|increase|inc)$/.test(n) || /\+$/.test(n)) { for (var i = 0; i < KEYART.length; i++) if (KEYART[i][0].test(n)) return tile('plus', size, KEYART[i][2]); return tile('plus', size, 'slate'); }
    if (/(^|\s)(down|dn|-|minus|decrease|dec)$/.test(n) || /-$/.test(n)) { for (var j = 0; j < KEYART.length; j++) if (KEYART[j][0].test(n)) return tile('minus', size, KEYART[j][2]); return tile('minus', size, 'slate'); }
    for (var k = 0; k < KEYART.length; k++) if (KEYART[k][0].test(n)) return tile(KEYART[k][1], size, KEYART[k][2]);
    var L = n.replace(/[^a-z0-9\u0600-\u06ff]/g, '').charAt(0).toUpperCase();
    return tile(null, size, 'slate', { text: L || '•' });
  }
  function findBtn(buttons, keys) {
    for (var k = 0; k < keys.length; k++) for (var i = 0; i < buttons.length; i++) if (canon(buttons[i][0]) === keys[k]) return buttons[i];
    return null;
  }
  function powerBtn(buttons, isAc) {
    var b = findBtn(buttons, isAc ? ['power_on', 'power', 'power_off'] : ['power', 'power_on', 'power_off']);
    if (b) return b;
    for (var i = 0; i < buttons.length; i++) if (/cool|heat|auto|mode|on/i.test(buttons[i][0])) return buttons[i];
    return buttons[0] || null;
  }

  /* ---------------- transmit ---------------- */
  var txSeq = 0, warnedPreview = false, lastFail = 0;
  window.irDone = function (id, ok, msg) {
    if (!ok && Date.now() - lastFail > 3000) { lastFail = Date.now(); toast(msg || 'تعذّر الإرسال'); }
  };
  function transmit(sig) {
    if (!sig || !sig.pattern || !sig.pattern.length) { toast('هذا الزر غير مدعوم'); return false; }
    flashBeam();
    if (S.set.haptic && A) try { A.vibrate(18); } catch (e) {}
    if (!A) { if (!warnedPreview) { warnedPreview = true; toast('معاينة: الإرسال الفعلي يعمل داخل التطبيق على الهاتف'); } return true; }
    if (!IRINFO.has) { toast('هذا الهاتف لا يحتوي على منفذ أشعة تحت الحمراء'); return false; }
    try { A.transmit(++txSeq, sig.freq, sig.pattern.join(',')); } catch (e) { toast('تعذّر الإرسال'); return false; }
    return true;
  }
  function sendCode(code) { return transmit(IR.signal(code)); }
  var beamT = null;
  function flashBeam() {
    var b = $('#beam'); if (!b) return;
    b.classList.remove('on'); void b.offsetWidth; b.classList.add('on');
    clearTimeout(beamT); beamT = setTimeout(function () { b.classList.remove('on'); }, 400);
  }
  var IRINFO = { has: false, ranges: [], model: '' };
  function readIr() {
    if (!A) { IRINFO = { has: true, ranges: [], model: 'معاينة' }; return; }
    try { IRINFO = JSON.parse(A.irInfo()); } catch (e) { IRINFO = { has: false, ranges: [], model: '' }; }
  }

  /* press binding: keys that repeat (volume, channel, arrows, temperature) fire on touch-down and repeat while held;
     other keys fire on tap, so a long grid of keys can still be scrolled with a finger */
  function press(el, fn, repeat) {
    if (!repeat) {
      el.addEventListener('click', function () { el.classList.add('hit'); setTimeout(function () { el.classList.remove('hit'); }, 140); fn(); });
      el.addEventListener('contextmenu', function (e) { e.preventDefault(); });
      return el;
    }
    var t1 = null, t2 = null, touched = false;
    function start(e) {
      if (e.type === 'mousedown' && touched) return;
      if (e.type === 'touchstart') touched = true;
      el.classList.add('hit');
      fn();
      if (S.set.repeat) t1 = setTimeout(function () { t2 = setInterval(fn, 170); }, 450);
      if (e.cancelable) e.preventDefault();
    }
    function end() { el.classList.remove('hit'); clearTimeout(t1); clearInterval(t2); t1 = t2 = null; }
    el.addEventListener('touchstart', start, { passive: false });
    el.addEventListener('mousedown', start);
    ['touchend', 'touchcancel', 'mouseup', 'mouseleave'].forEach(function (ev) { el.addEventListener(ev, end); });
    el.addEventListener('contextmenu', function (e) { e.preventDefault(); });
    return el;
  }

  /* ---------------- shell: bar, router, sheet, toast ---------------- */
  var stack = [];
  var main, bar;
  function setBar(title, sub, opts) {
    opts = opts || {};
    bar.innerHTML = '';
    if (stack.length > 1) bar.appendChild(h('button', { 'class': 'ib', 'aria-label': 'رجوع', html: ic('bk'), onclick: goBack }));
    bar.appendChild(h('h1', { html: esc(title) + (sub ? '<small>' + esc(sub) + '</small>' : '') }));
    (opts.actions || []).forEach(function (a) { bar.appendChild(a); });
    bar.appendChild(h('div', { id: 'beam', html: ic('beam') }));
  }
  function show(view, args) {
    var cur = stack[stack.length - 1];
    if (cur && cur.leave) cur.leave();
    if (cur) cur.scroll = window.scrollY;
    var entry = { view: view, args: args || {} };
    stack.push(entry);
    render(entry);
    window.scrollTo(0, 0);
  }
  function render(entry) {
    if (A) try { A.setVolumeKeys(false); } catch (e) {}
    VOL = null;
    main.innerHTML = '';
    entry.leave = null;
    entry.view(entry.args, entry);
  }
  function replace(view, args) { var e = stack.pop(); if (e && e.leave) e.leave(); show(view, args); }
  function goBack() {
    if (sheetOpen) { closeSheet(); return true; }
    if (stack.length <= 1) return false;
    var e = stack.pop(); if (e && e.leave) e.leave();
    var cur = stack[stack.length - 1];
    render(cur);
    window.scrollTo(0, cur.scroll || 0);
    return true;
  }
  function home() { while (stack.length > 1) { var e = stack.pop(); if (e.leave) e.leave(); } render(stack[0]); window.scrollTo(0, 0); }
  window.goBack = goBack;

  var sheetOpen = false;
  function openSheet(title, body) {
    var sh = $('#sheet');
    sh.innerHTML = '';
    sh.appendChild(h('div', { 'class': 'grab' }));
    if (title) sh.appendChild(h('h3', { text: title }));
    sh.appendChild(body);
    sh.scrollTop = 0;
    $('#scrim').classList.add('on'); sh.classList.add('on'); sheetOpen = true;
  }
  function closeSheet() { $('#scrim').classList.remove('on'); $('#sheet').classList.remove('on'); sheetOpen = false; }
  var toastT = null;
  function toast(msg) {
    var t = $('#toast'); t.textContent = msg; t.classList.add('on');
    clearTimeout(toastT); toastT = setTimeout(function () { t.classList.remove('on'); }, 2600);
  }
  function ask(title, value, okText, cb) {
    var inp = h('input', { value: value || '', maxlength: 40 });
    var body = h('div', {}, [inp, h('div', { 'class': 'row mt' }, [
      h('button', { 'class': 'btn ghost', text: 'إلغاء', onclick: closeSheet }),
      h('button', { 'class': 'btn pri', text: okText || 'حفظ', onclick: function () { var v = inp.value.trim(); if (!v) return; closeSheet(); cb(v); } })
    ])]);
    openSheet(title, body);
    setTimeout(function () { inp.focus(); }, 250);
  }
  function confirmBox(title, text, okText, cb) {
    openSheet(title, h('div', {}, [h('p', { 'class': 'note', text: text }), h('div', { 'class': 'row mt' }, [
      h('button', { 'class': 'btn ghost', text: 'إلغاء', onclick: closeSheet }),
      h('button', { 'class': 'btn dan', text: okText, onclick: function () { closeSheet(); cb(); } })
    ])]));
  }
  function li(icon, title, sub, right, onclick) {
    var lead = null;
    if (icon && icon.indexOf('art:') === 0) lead = h('span', { 'class': 'lead', html: ART.svg(icon.slice(4), 40) });
    else if (icon && icon.indexOf('av:') === 0) lead = h('span', { 'class': 'lead', html: ART.avatar(icon.slice(3), 40) });
    else if (icon && icon.indexOf('tile:') === 0) { var tp = icon.split(':'); lead = h('span', { 'class': 'lead', html: tile(tp[1], 38, tp[2]) }); }
    else if (icon) lead = h('div', { 'class': 'ico', html: ic(icon) });
    return h('button', { 'class': 'li', onclick: onclick }, [
      lead,
      h('div', { 'class': 't', html: '<b>' + esc(title) + '</b>' + (sub ? '<span>' + esc(sub) + '</span>' : '') }),
      right != null ? h('span', { 'class': 'n', text: right }) : null,
      h('span', { 'class': 'go', html: ic('bk') })
    ]);
  }

  /* hardware volume keys -> remote */
  var VOL = null;
  window.hwKey = function (k) { if (VOL && VOL[k]) VOL[k](); };
  function useVolumeKeys(map) {
    VOL = map;
    if (A && S.set.volKeys) try { A.setVolumeKeys(true); } catch (e) {}
  }

  /* ---------------- views ---------------- */
  function viewHome() {
    setBar('ريموت الفضيلة', null, { actions: [h('button', { 'class': 'ib', 'aria-label': 'الإعدادات', html: ic('gear'), onclick: function () { show(viewSettings); } })] });
    var st = IRINFO.has ? h('span', { 'class': 'pill ok', html: ic('beam') + 'منفذ الأشعة جاهز' }) : h('span', { 'class': 'pill warn', html: ic('beam') + 'لا يوجد منفذ أشعة' });
    main.appendChild(h('div', { 'class': 'row', style: 'align-items:center;justify-content:space-between;margin-top:2px' }, [st, h('span', { 'class': 'muted small', text: S.remotes.length ? S.remotes.length + ' أجهزة' : '' })]));
    if (!IRINFO.has && !PREVIEW) main.appendChild(h('div', { 'class': 'banner', html: ic('info') + '<div>هذا الهاتف لا يحتوي على منفذ أشعة تحت الحمراء (IR Blaster)، لذلك لن تصل الإشارة إلى الأجهزة. يعمل التطبيق على هواتف شاومي وريدمي وبوكو وكثير من هواتف هونر وهواوي وتكنو وإنفينكس التي فيها هذا المنفذ.</div>' }));

    var list = S.remotes.slice().sort(function (a, b) { return (b.used || 0) - (a.used || 0); });
    if (!list.length) {
      main.appendChild(h('div', { 'class': 'empty' }, [
        h('div', { 'class': 'hero-art', html: ART.svg('remote', 104) }),
        h('h2', { text: 'أضف أول جهاز' }),
        h('p', { 'class': 'note', text: 'اختر نوع الجهاز وعلامته، ثم جرّب الأزرار حتى يستجيب جهازك. تضم القاعدة المدمجة نحو 9 آلاف ريموت، وتعمل بلا إنترنت.' })
      ]));
    } else {
      main.appendChild(h('div', { 'class': 'sec', html: '<span>أجهزتي</span>' }));
      var g = h('div', { 'class': 'grid2' });
      list.forEach(function (r) {
        var c = cat(r.cat);
        var card = h('button', { 'class': 'dev', onclick: function () { openRemote(r.id); } }, [
          h('div', { 'class': 'art', html: ART.svg(r.kind === 'ac' || r.kind === 'acfile' ? 'ac' : c.ic, 48) }),
          h('div', { style: 'min-width:0' }, [h('b', { text: r.name }), h('span', { text: devSub(r) })])
        ]);
        var pwb = quickPower(r);
        if (pwb) card.appendChild(pwb);
        var lp = null;
        card.addEventListener('touchstart', function () { lp = setTimeout(function () { lp = 'done'; remoteMenu(r); }, 550); }, { passive: true });
        card.addEventListener('touchend', function (e) { if (lp === 'done') { e.preventDefault(); } clearTimeout(lp); lp = null; });
        card.addEventListener('touchmove', function () { clearTimeout(lp); lp = null; }, { passive: true });
        card.addEventListener('contextmenu', function (e) { e.preventDefault(); remoteMenu(r); });
        g.appendChild(card);
      });
      main.appendChild(g);
    }
    // quick actions
    if (S.remotes.length) {
      main.appendChild(h('div', { 'class': 'sec', html: '<span>أوامر سريعة</span><span class="small">زر واحد لعدة أجهزة</span>' }));
      var chips = h('div', { 'class': 'chips' });
      S.macros.forEach(function (m) {
        var ch = h('button', { 'class': 'chip tchip', html: tile('bolt', 24, 'amber') + esc(m.name) });
        ch.addEventListener('click', function () { runMacro(m); });
        ch.addEventListener('contextmenu', function (e) { e.preventDefault(); macroMenu(m); });
        var t = null;
        ch.addEventListener('touchstart', function () { t = setTimeout(function () { t = 'x'; macroMenu(m); }, 550); }, { passive: true });
        ch.addEventListener('touchend', function (e) { if (t === 'x') e.preventDefault(); clearTimeout(t); t = null; });
        chips.appendChild(ch);
      });
      chips.appendChild(h('button', { 'class': 'chip add', html: ic('plus') + 'أمر جديد', onclick: function () { editMacro(null); } }));
      main.appendChild(chips);
    }
    main.appendChild(h('button', { 'class': 'fab', html: ic('plus') + 'إضافة جهاز', onclick: function () { show(viewAdd); } }));
  }
  function quickPower(r) {
    var send = null;
    if (r.kind === 'ac') send = function () { var on = !(r.ac.state && r.ac.state.power); acPower(r, on).then(function () { toast((on ? 'تشغيل ' : 'إيقاف ') + r.name); }); };
    else { var b = powerBtn(r.buttons || [], r.kind === 'acfile'); if (b) send = function () { sendCode(b[1]); touch(r); }; }
    if (!send) return null;
    var el = h('span', { 'class': 'pw', html: ic('power'), role: 'button', 'aria-label': 'تشغيل/إيقاف' });
    el.addEventListener('click', function (e) { e.stopPropagation(); send(); });
    return el;
  }
  function touch(r) { r.used = Date.now(); save(); }
  function remoteMenu(r) {
    var body = h('div', { 'class': 'list' }, [
      li('tile:edit:blue', 'إعادة التسمية', null, null, function () { closeSheet(); setTimeout(function () { ask('اسم الجهاز', r.name, 'حفظ', function (v) { r.name = v; save(); render(stack[stack.length - 1]); }); }, 260); }),
      r.src && (r.src.files || r.src.tabs) ? li('tile:swap:violet', 'تجربة موديل آخر من نفس العلامة', null, null, function () { closeSheet(); show(viewMatch, { cat: r.cat, brand: r.src.brand, files: r.src.files, conv: r.src.conv, tabs: r.src.tabs, replace: r.id }); }) : null,
      li('tile:trash:red', 'حذف الجهاز', null, null, function () {
        closeSheet(); setTimeout(function () {
          confirmBox('حذف «' + r.name + '»؟', 'سيُحذف هذا الريموت من التطبيق. يمكنك إضافته مرة أخرى في أي وقت.', 'حذف', function () {
            S.remotes = S.remotes.filter(function (x) { return x.id !== r.id; });
            S.macros.forEach(function (m) { m.steps = m.steps.filter(function (s) { return s.r !== r.id; }); });
            save(); home(); toast('تم الحذف');
          });
        }, 260);
      })
    ]);
    openSheet(r.name, body);
  }

  function viewAdd() {
    setBar('إضافة جهاز', 'اختر نوع الجهاز');
    var q = h('input', { type: 'search', placeholder: 'ابحث عن علامة أو موديل: Samsung، Gree، Starsat…', autocomplete: 'off' });
    var res = h('div');
    var cats = h('div');
    main.appendChild(h('div', { 'class': 'search' }, [q, h('span', { html: ic('search') })]));
    main.appendChild(res); main.appendChild(cats);
    var g = h('div', { 'class': 'cats mt' });
    CATS.forEach(function (c) {
      g.appendChild(h('button', { 'class': 'cat', onclick: function () { show(viewBrands, { cat: c.k }); } }, [h('div', { 'class': 'art', html: ART.svg(c.ic, 58) }), h('span', { text: c.ar })]));
    });
    cats.appendChild(g);
    cats.appendChild(h('div', { 'class': 'sec', html: '<span>من ملف أو كود</span>' }));
    cats.appendChild(h('div', { 'class': 'list' }, [li('art:file', 'استيراد ريموت', 'ملف ‎.ir‎ (Flipper) أو أكواد Pronto', null, function () { show(viewImport); })]));
    var timer = null;
    q.addEventListener('input', function () {
      clearTimeout(timer);
      timer = setTimeout(function () { doSearch(q.value.trim(), res, cats); }, 180);
    });
  }
  function doSearch(text, res, cats) {
    res.innerHTML = '';
    if (text.length < 2) { cats.hidden = false; return; }
    cats.hidden = true;
    var t = text.toLowerCase();
    var brandHits = [];
    CATS.forEach(function (c) {
      if (c.k === 'all') return;
      brandsFor(c).forEach(function (b) { if (b.name.toLowerCase().indexOf(t) >= 0) brandHits.push({ c: c, b: b }); });
    });
    brandHits.sort(function (x, y) { return (x.b.name.toLowerCase().indexOf(t) - y.b.name.toLowerCase().indexOf(t)) || (y.b.n - x.b.n); });
    var list = h('div', { 'class': 'list' });
    brandHits.slice(0, 30).forEach(function (x) {
      list.appendChild(li('art:' + x.c.ic, niceBrand(x.b.name), x.c.ar, x.b.n + ' ريموت', function () { show(viewMatch, { cat: x.c.k, brand: x.b.name, files: x.b.files, conv: x.b.conv, tabs: x.b.tabs }); }));
    });
    if (brandHits.length) { res.appendChild(h('div', { 'class': 'sec', html: '<span>العلامات</span>' })); res.appendChild(list); }
    var mres = h('div'); res.appendChild(mres);
    var loadS = DB.search ? Promise.resolve(DB.search) : json('db/search.json').then(function (s) { DB.search = s; return s; });
    loadS.then(function (all) {
      var hits = [];
      for (var i = 0; i < all.length && hits.length < 40; i++) if (all[i][2].toLowerCase().indexOf(t) >= 0) hits.push(all[i]);
      if (!hits.length) { if (!brandHits.length) mres.appendChild(h('p', { 'class': 'note mt2', style: 'text-align:center', text: 'لا توجد نتائج. جرّب اسم العلامة بالإنجليزية، أو اختر نوع الجهاز وتصفّح العلامات.' })); return; }
      var l2 = h('div', { 'class': 'list' });
      hits.forEach(function (x) {
        var where = fileCat(x[0]);
        l2.appendChild(li('art:' + where.c.ic, x[2], where.c.ar, null, function () { show(viewMatch, { cat: where.c.k, brand: where.brand, files: [x[0]], conv: [], start: x[1], only: true }); }));
      });
      mres.appendChild(h('div', { 'class': 'sec', html: '<span>الموديلات</span>' })); mres.appendChild(l2);
    });
  }
  function fileCat(id) {
    var idx = DB.index;
    for (var cn in idx.cats) {
      var arr = idx.cats[cn];
      for (var i = 0; i < arr.length; i++) if (arr[i][1] === id) {
        for (var j = 0; j < CATS.length; j++) if (CATS[j].cats.indexOf(cn) >= 0) return { c: CATS[j], brand: arr[i][0] };
      }
    }
    for (var k = 0; k < idx.conv.length; k++) if (idx.conv[k][1] === id) {
      var nm = idx.conv[k][0];
      return { c: RECEIVERS.indexOf(nm) >= 0 ? cat('rcv') : nm === 'ZAMIL' ? cat('ac') : cat('all'), brand: nm };
    }
    return { c: cat('all'), brand: '' };
  }

  function viewBrands(args) {
    var c = cat(args.cat);
    setBar(c.ar, 'اختر العلامة التجارية');
    var all = brandsFor(c);
    var models = 0; all.forEach(function (b) { models += b.n; });
    main.appendChild(h('div', { 'class': 'hero' }, [h('div', { html: ART.svg(c.ic, 58) }), h('div', { html: '<b>' + esc(c.ar) + '</b><span>' + all.length + ' علامة · ' + models + ' ريموت</span>' })]));
    var q = h('input', { type: 'search', placeholder: 'ابحث عن العلامة…', autocomplete: 'off' });
    main.appendChild(h('div', { 'class': 'search' }, [q, h('span', { html: ic('search') })]));
    var box = h('div'); main.appendChild(box);
    function go(b) { show(viewMatch, { cat: c.k, brand: b.name, files: b.files, conv: b.conv, tabs: b.tabs }); }
    function draw() {
      box.innerHTML = '';
      var t = q.value.trim().toLowerCase();
      var shown = all.filter(function (b) { return !t || b.name.toLowerCase().indexOf(t) >= 0; });
      if (!t && c.pop.length) {
        var pops = [];
        c.pop.forEach(function (p) { all.forEach(function (b) { if (b.name.toLowerCase() === p.toLowerCase() && pops.indexOf(b) < 0) pops.push(b); }); });
        if (pops.length) {
          box.appendChild(h('div', { 'class': 'sec', html: '<span>الأكثر انتشارًا</span>' }));
          var ch = h('div', { 'class': 'chips' });
          pops.forEach(function (b) { ch.appendChild(h('button', { 'class': 'chip bchip', html: ART.avatar(niceBrand(b.name), 24) + esc(niceBrand(b.name)), onclick: function () { go(b); } })); });
          box.appendChild(ch);
        }
      }
      if (c.k === 'ac' && !t) {
        box.appendChild(h('div', { 'class': 'sec', html: '<span>لا تعرف العلامة أو لم تجدها؟</span>' }));
        box.appendChild(h('div', { 'class': 'list' }, [li('art:ac', 'مكيف آخر — جرّب الأنواع الشائعة', 'Gree · Midea · Coolix · LG — تحكم كامل بالحرارة', null, function () { show(viewMatch, { cat: 'ac', brand: '', files: [], conv: [] }); })]));
      }
      box.appendChild(h('div', { 'class': 'sec', html: '<span>كل العلامات</span><span>' + shown.length + '</span>' }));
      var list = h('div', { 'class': 'list' }), last = '';
      var frag = document.createDocumentFragment(), count = 0;
      shown.forEach(function (b) {
        var L = b.name.charAt(0).toUpperCase();
        if (!/[A-Z]/.test(L)) L = '#';
        if (!t && L !== last) { if (list.childNodes.length) { frag.appendChild(list); list = h('div', { 'class': 'list' }); } frag.appendChild(h('div', { 'class': 'letter', text: L })); last = L; }
        list.appendChild(li('av:' + niceBrand(b.name), niceBrand(b.name), null, b.n + ' ريموت', function () { go(b); }));
        count++;
      });
      if (list.childNodes.length) frag.appendChild(list);
      box.appendChild(frag);
      if (!shown.length) box.appendChild(h('p', { 'class': 'note', style: 'text-align:center', text: 'لم نجد هذه العلامة هنا. جرّب «القاعدة الموسّعة» أو البحث من شاشة إضافة جهاز.' }));
    }
    var tm = null;
    q.addEventListener('input', function () { clearTimeout(tm); tm = setTimeout(draw, 120); });
    draw();
  }

  /* AC engines a brand most likely uses (checked in order) */
  var ENG = {
    gree: ['gree', 'tosot', 'sinclair'],
    coolix: ['midea', 'carrier', 'electrolux', 'york', 'beko', 'zamil', 'boston bay', 'royal clima', 'ballu', 'timberk', 'airmax', 'ariston', 'ferroli', 'inventum', 'windfree'],
    lg: ['lg', 'friedrich']
  };
  function enginesFor(brand) {
    var b = (brand || '').toLowerCase(), out = [];
    function addE(e, v, lab) { out.push({ engine: e, variant: v, label: lab }); }
    var g = ENG.gree.indexOf(b) >= 0, c = ENG.coolix.indexOf(b) >= 0, l = ENG.lg.indexOf(b) >= 0;
    if (l) { addE('lg', 1, 'بروتوكول LG (النوع 1)'); addE('lg', 2, 'بروتوكول LG (النوع 2)'); }
    if (g) addE('gree', 0, 'بروتوكول Gree');
    if (c) { addE('coolix', 0, 'بروتوكول Coolix (Midea R51)'); addE('midea', 0, 'بروتوكول Midea'); }
    var rest = [['gree', 0, 'بروتوكول Gree'], ['coolix', 0, 'بروتوكول Coolix (Midea R51)'], ['midea', 0, 'بروتوكول Midea'], ['lg', 1, 'بروتوكول LG (النوع 1)'], ['lg', 2, 'بروتوكول LG (النوع 2)']];
    var tail = [];
    rest.forEach(function (r) { if (!out.some(function (o) { return o.engine === r[0] && o.variant === r[1]; })) tail.push({ engine: r[0], variant: r[1], label: r[2], generic: true }); });
    return { first: out, tail: tail };
  }
  function acDefaultState() { return { power: true, mode: 'cool', temp: 24, fan: 'auto', swing: false, light: true, turbo: false }; }

  var TESTKEYS = { tv: [['power', 'تشغيل', 'power', 'red'], ['vol_up', 'رفع الصوت', 'speaker', 'blue'], ['mute', 'كتم', 'mute', 'rose'], ['ch_up', 'قناة +', 'list', 'violet']], generic: [['power', 'تشغيل', 'power', 'red']] };

  function viewMatch(args, entry) {
    var c = cat(args.cat);
    var isAc = c.kind === 'ac';
    setBar(args.brand ? niceBrand(args.brand) : c.ar, c.ar + ' · مطابقة الريموت');
    var wrap = h('div', { 'class': 'wz' }, [h('p', { 'class': 'note mt2', text: 'جارٍ تحميل الريموتات…' })]);
    main.appendChild(wrap);
    var files = (args.files || []).map(function (f) { return { id: f, conv: false }; }).concat((args.conv || []).map(function (f) { return { id: f, conv: true }; }));
    Promise.all(files.map(function (f) { return brandFile(f.id).then(function (ms) { return { f: f, ms: ms }; }); })).then(function (loaded) {
      var cands = [], seen = {};
      var eng = isAc ? enginesFor(args.brand) : { first: [], tail: [] };
      eng.first.forEach(function (e) { cands.push({ type: 'engine', e: e, label: e.label }); });
      loaded.forEach(function (L) {
        L.ms.forEach(function (m, i) {
          if (args.only && i !== args.start) return;
          if (isAc && L.f.conv && !/air ?con|conditioner|(^|[^a-z])a\/?c([^a-z]|$)|klima|clim|split|aircon|cool/i.test(m[0])) return;
          var buttons = m[1].filter(function (b) { return IR.supported(b[1]); });
          if (!buttons.length) return;
          var pb = powerBtn(buttons, isAc);
          var key = sigKey(pb ? pb[1] : buttons[0][1]);
          if (seen[key]) {
            var o = seen[key], bad = /service|factory|svc|test/i;
            o.alts.push({ m: m[0], file: L.f.id, i: i, buttons: buttons });
            var better = bad.test(o.model) && !bad.test(m[0]) || (bad.test(o.model) === bad.test(m[0]) && buttons.length > o.buttons.length);
            if (better) { o.buttons = buttons; o.model = m[0]; o.file = L.f.id; o.i = i; }
            return;
          }
          var cd = { type: 'model', model: m[0], file: L.f.id, i: i, buttons: buttons, conv: L.f.conv, alts: [] };
          seen[key] = cd; cands.push(cd);
        });
      });
      var engines = cands.filter(function (x) { return x.type === 'engine'; }), models = cands.filter(function (x) { return x.type === 'model'; });
      models.forEach(function (m, k) { m.order = k; });
      models.sort(function (a, b) { return (a.conv - b.conv) || (b.alts.length - a.alts.length) || (a.order - b.order); });
      var tabs = args.only ? [] : (args.tabs || []).map(function (t) { return { type: 'tab', key: t[0], model: t[1] || 'Unknown', label: (t[1] && t[1] !== 'Unknown' ? t[1] : niceBrand(args.brand)) }; });
      cands = engines.concat(tabs, models);
      if (isAc && !args.only) eng.tail.forEach(function (e) { cands.push({ type: 'engine', e: e, label: e.label, generic: true }); });
      if (!cands.length) { wrap.innerHTML = ''; wrap.appendChild(h('p', { 'class': 'note mt2', text: 'لا توجد ريموتات قابلة للإرسال لهذه العلامة. جرّب القاعدة الموسّعة أو استيراد ملف.' })); return; }
      wizard(wrap, c, args, cands, entry);
    }).catch(function (e) { wrap.innerHTML = ''; wrap.appendChild(h('p', { 'class': 'note', text: 'تعذّر تحميل البيانات: ' + e.message })); });
  }

  /* key that is equal for the same code whether stored parsed or as a raw capture */
  function sigKey(code) {
    if (/^RC[56]/.test(code)) return code;
    var s = IR.signal(code); if (!s) return code;
    var p = s.pattern, i = p[0] > 2000 ? 2 : 0, marks = [], spaces = [];
    for (var j = i; j + 1 < p.length; j += 2) { if (p[j + 1] > 6000) break; marks.push(p[j]); spaces.push(p[j + 1]); }
    if (spaces.length < 8) return code;
    var mm = Math.min.apply(null, marks), ms = Math.min.apply(null, spaces), out = i ? Math.round(p[0] / 1000) + '/' + Math.round(p[1] / 1000) + ':' : '';
    for (var k = 0; k < spaces.length; k++) out += (marks[k] > 1.6 * mm ? 2 : 0) + (spaces[k] > 1.6 * ms ? 1 : 0);
    return out;
  }
  function wizard(wrap, c, args, cands, entry) {
    var isAc = c.kind === 'ac';
    var i = 0, tested = false, auto = null, key = 'power';
    var keys = isAc || c.kind === 'generic' ? TESTKEYS.generic : TESTKEYS.tv;
    entry.leave = function () { stopAuto(); };
    function testSig(cd) {
      if (cd.type === 'engine') { var st0 = acDefaultState(); st0.fresh = true; return IR.acSignal(cd.e.engine, cd.e.variant, st0); }
      if (cd.type === 'tab') return acTable(cd.key).then(function (T) { return IR.tabSignal(T, tabState(T)); });
      var b = null;
      if (key !== 'power') b = findBtn(cd.buttons, [key]);
      if (!b) b = powerBtn(cd.buttons, isAc);
      return b ? IR.signal(b[1]) : null;
    }
    function fire() {
      var cd = cands[i], s = testSig(cd);
      if (s && s.then) s.then(function (x) { if (x) transmit(x); else toast('لا يوجد كود تشغيل في هذا الجدول'); }).catch(function () { toast('تعذّر تحميل الجدول'); });
      else if (s) transmit(s);
      tested = true; draw();
    }
    function stopAuto() { if (auto) { clearInterval(auto); auto = null; } }
    function draw() {
      wrap.innerHTML = '';
      var cd = cands[i];
      var pct = Math.round((i + 1) * 100 / cands.length);
      wrap.appendChild(h('div', { 'class': 'row', style: 'justify-content:space-between;align-items:center' }, [
        h('div', { 'class': 'row', style: 'align-items:center;gap:10px' }, [h('span', { html: ART.svg(c.ic, 34) }), h('b', { text: 'المحاولة ' + (i + 1) + ' من ' + cands.length })]),
        h('button', { 'class': 'pill', html: ic('menu') + 'القائمة', onclick: pickList })
      ]));
      wrap.appendChild(h('div', { 'class': 'prog', html: '<i style="width:' + pct + '%"></i>' }));
      wrap.appendChild(h('div', { 'class': 'model', text: cd.type === 'engine' ? cd.label : cd.type === 'tab' ? 'تحكم كامل · ' + cd.label : cd.model + (cd.alts.length ? '  (+' + cd.alts.length + ')' : '') + (cd.conv ? ' · القاعدة الموسّعة' : '') }));
      if (keys.length > 1 && !auto) {
        var ch = h('div', { 'class': 'chips mt', style: 'justify-content:center' });
        keys.forEach(function (k) { ch.appendChild(h('button', { 'class': 'chip tchip' + (k[0] === key ? ' on' : ''), html: tile(k[2], 24, k[3]) + k[1], onclick: function () { key = k[0]; tested = false; draw(); } })); });
        wrap.appendChild(ch);
      }
      var kinfo = keys.filter(function (k) { return k[0] === key; })[0] || keys[0];
      var tb = h('button', { 'class': 'testbtn' + (tested || auto ? '' : ' pulse'), html: ic(isAc ? 'power' : kinfo[2]) + '<span>' + (auto ? 'بحث تلقائي…' : 'اضغط للاختبار') + '</span>' });
      tb.addEventListener('click', function () { if (auto) return; fire(); });
      wrap.appendChild(tb);
      if (auto) {
        wrap.appendChild(h('p', { 'class': 'note', text: 'يُرسل التطبيق إشارة كل ثانيتين ونصف. اضغط «استجاب!» فور تفاعل الجهاز.' }));
        wrap.appendChild(h('button', { 'class': 'btn okb mt', style: 'width:100%', html: ic('check') + 'استجاب! توقف', onclick: function () { stopAuto(); tested = true; draw(); toast('جرّب الضغط مرة أخرى للتأكد'); } }));
        return;
      }
      if (!tested) {
        wrap.appendChild(h('p', { 'class': 'note', text: isAc ? 'وجّه أعلى الهاتف نحو المكيف من مسافة قريبة واضغط الزر. سيُرسل أمر تشغيل على التبريد 24°.' : 'وجّه أعلى الهاتف نحو الجهاز من مسافة قريبة، ثم اضغط الزر.' }));
      } else {
        wrap.appendChild(h('h3', { style: 'margin:6px 0 0', text: isAc ? 'هل استجاب المكيف (صوت تنبيه أو تشغيل)؟' : 'هل استجاب الجهاز؟' }));
        wrap.appendChild(h('div', { 'class': 'q' }, [
          h('button', { 'class': 'btn ghost', html: 'لا، التالي ' + ic('fwd'), onclick: next }),
          h('button', { 'class': 'btn okb', html: ic('check') + 'نعم', onclick: function () { accept(cands[i]); } })
        ]));
      }
      wrap.appendChild(h('div', { 'class': 'row mt' }, [
        h('button', { 'class': 'btn ghost', disabled: i === 0 ? true : null, html: ic('bk') + 'السابق', onclick: function () { if (i > 0) { i--; tested = false; draw(); } } }),
        h('button', { 'class': 'btn ghost', html: ic('play') + 'بحث تلقائي', onclick: startAuto })
      ]));
      wrap.appendChild(h('p', { 'class': 'note mt2', text: 'نصيحة: إذا لم يستجب أي ريموت فتأكد أن هاتفك فيه منفذ أشعة، وجرّب «القاعدة الموسّعة» أو علامة قريبة (كثير من الأجهزة الصينية تستخدم أكواد علامات أخرى).' }));
    }
    function next() {
      if (i < cands.length - 1) { i++; tested = false; draw(); }
      else {
        tested = false; draw();
        toast('انتهت المحاولات لهذه العلامة');
        openSheet('لم يستجب الجهاز؟', h('div', {}, [
          h('p', { 'class': 'note', text: 'جرّبنا كل الريموتات المتاحة لهذه العلامة. يمكنك:' }),
          h('div', { 'class': 'list mt' }, [
            li('art:db', 'البحث في القاعدة الموسّعة', 'كل العلامات (أكثر من ألف علامة)', null, function () { closeSheet(); show(viewBrands, { cat: 'all' }); }),
            li('art:file', 'استيراد ملف ريموت', '‎.ir‎ أو Pronto', null, function () { closeSheet(); show(viewImport); }),
            li('tile:restore:violet', 'البدء من الأول', null, null, function () { closeSheet(); i = 0; tested = false; draw(); })
          ])
        ]));
      }
    }
    function startAuto() {
      stopAuto(); tested = false;
      auto = setInterval(function () {
        if (i < cands.length - 1) { i++; } else { stopAuto(); tested = true; draw(); return; }
        fire();
      }, 2500);
      fire();
    }
    function pickList() {
      stopAuto();
      var l = h('div', { 'class': 'list' });
      cands.forEach(function (cd, k) {
        var full = cd.type === 'engine' || cd.type === 'tab';
        l.appendChild(li(full ? 'art:ac' : null, cd.type === 'engine' ? cd.label : cd.type === 'tab' ? cd.label : cd.model, full ? 'تحكم كامل بالحرارة والوضع والمروحة' : cd.buttons.length + ' زر' + (cd.conv ? ' · القاعدة الموسّعة' : ''), String(k + 1), function () { closeSheet(); i = k; tested = false; draw(); }));
      });
      openSheet('كل المحاولات', l);
    }
    function accept(cd) {
      stopAuto();
      var base = args.brand ? niceBrand(args.brand) : '';
      var def = (c.k === 'all' ? 'جهاز' : c.ar.split(' ')[0]) + (base ? ' ' + base : '');
      ask('سمِّ الجهاز', def, 'حفظ', function (name) {
        var r;
        if (args.replace) r = S.remotes.filter(function (x) { return x.id === args.replace; })[0];
        if (!r) { r = { id: uid(), created: Date.now() }; S.remotes.push(r); }
        r.name = name; r.cat = c.k; r.brand = args.brand || ''; r.used = Date.now();
        if (cd.type === 'engine') {
          r.kind = 'ac'; r.model = cd.e.engine === 'lg' ? 'LG ' + cd.e.variant : IR.AC[cd.e.engine].name;
          r.ac = { engine: cd.e.engine, variant: cd.e.variant, state: acDefaultState() };
          delete r.buttons;
        } else if (cd.type === 'tab') {
          r.kind = 'ac'; r.model = cd.model && cd.model !== 'Unknown' ? cd.model.split(',')[0] : 'تحكم كامل';
          r.ac = { tab: cd.key, state: null };
          delete r.buttons;
        } else {
          r.kind = isAc ? 'acfile' : c.kind; r.model = cd.model; r.buttons = cd.buttons; delete r.ac;
        }
        r.src = (args.files && args.files.length) || (args.conv && args.conv.length) || (args.tabs && args.tabs.length) ? { brand: args.brand, files: args.files || [], conv: args.conv || [], tabs: args.tabs || [] } : null;
        save();
        while (stack.length > 1) { var e = stack.pop(); if (e.leave) e.leave(); }
        show(viewRemote, { id: r.id });
        toast('تم حفظ «' + name + '»');
      });
    }
    if (args.start && !args.only) { for (var k = 0; k < cands.length; k++) if (cands[k].i === args.start) { i = k; break; } }
    draw();
  }

  function openRemote(id) { show(viewRemote, { id: id }); }
  function getRemote(id) { return S.remotes.filter(function (r) { return r.id === id; })[0]; }

  function viewRemote(args, entry) {
    var r = getRemote(args.id);
    if (!r) { home(); return; }
    touch(r);
    setBar(r.name, devSub(r), { actions: [h('button', { 'class': 'ib', 'aria-label': 'خيارات', html: ic('dots'), onclick: function () { remoteMenu(r); } })] });
    if (r.kind === 'ac') return acRemote(r);
    var map = {}, used = {};
    (r.buttons || []).forEach(function (b, ix) { var k = canon(b[0]); if (k && !map[k]) { map[k] = b; used[ix] = 1; } });
    var tvLike = r.kind === 'tv' && Object.keys(map).length >= 3;
    if (!tvLike) return gridRemote(r);
    tvRemote(r, map, used);
  }
  function sendBtn(b) { if (b) sendCode(b[1]); }
  function key(map, k, cls, inner, repeat) {
    var b = map[k];
    var el = h('button', { 'class': 'k ' + (cls || '') + (b ? '' : ' off'), html: inner, 'aria-label': AR[k] || k });
    if (b) press(el, function () { sendBtn(b); }, repeat);
    return el;
  }
  function tvRemote(r, map, used) {
    var rc = h('div', { 'class': 'rc' });
    var pw = map.power || map.power_on || map.power_off;
    var m2 = {}; for (var x in map) m2[x] = map[x]; m2.power = pw;
    rc.appendChild(h('div', { 'class': 'r3' }, [
      key(m2, 'mute', 'round', gl('mute', 'rose')),
      key(m2, 'input', 'round', gl('input', 'sky')),
      key(m2, 'power', 'round pw', ic('power'))
    ]));
    function rock(up, dn, lab) {
      var el = h('div', { 'class': 'rock' });
      var pal = lab === 'VOL' ? 'blue' : 'violet', col = PAL[pal][0];
      var bu = h('button', { 'class': map[up] ? '' : 'off', html: '<span style="color:' + col + '">' + ic('plus') + '</span>', 'aria-label': AR[up] }), bd = h('button', { 'class': map[dn] ? '' : 'off', html: '<span style="color:' + col + '">' + ic('minus') + '</span>', 'aria-label': AR[dn] });
      if (map[up]) press(bu, function () { sendBtn(map[up]); }, true);
      if (map[dn]) press(bd, function () { sendBtn(map[dn]); }, true);
      el.appendChild(bu); el.appendChild(h('span', { 'class': 'rl', html: gl(lab === 'VOL' ? 'speaker' : 'list', pal) + '<b>' + lab + '</b>' })); el.appendChild(bd);
      return el;
    }
    var dp = h('div', { 'class': 'dpad' });
    [['up', 'u', 'up'], ['down', 'd', 'down'], ['left', 'l', 'left'], ['right', 'r', 'right']].forEach(function (d) {
      var el = h('button', { 'class': d[1] + (map[d[0]] ? '' : ' off'), html: ic(d[2]), 'aria-label': AR[d[0]] });
      if (map[d[0]]) press(el, function () { sendBtn(map[d[0]]); }, true);
      dp.appendChild(el);
    });
    var okb = h('button', { 'class': 'c' + (map.ok ? '' : ' off'), text: 'OK' });
    if (map.ok) press(okb, function () { sendBtn(map.ok); });
    dp.appendChild(okb);
    rc.appendChild(h('div', { 'class': 'mid' }, [rock('vol_up', 'vol_dn', 'VOL'), dp, rock('ch_up', 'ch_dn', 'CH')]));
    rc.appendChild(h('div', { 'class': 'r3' }, [
      key(map, 'back', '', gl('back', 'amber') + '<small>رجوع</small>'),
      key(map, 'home', '', gl('home', 'green') + '<small>الرئيسية</small>'),
      key(map, 'menu', '', gl('menu', 'violet') + '<small>القائمة</small>')
    ]));
    var hasMedia = map.play || map.pause || map.playpause || map.stop || map.ff || map.rew;
    if (hasMedia) {
      var pp = map.playpause ? 'playpause' : map.play ? 'play' : 'pause';
      rc.appendChild(h('div', { 'class': 'media' }, [key(map, 'rew', '', ic('rew'), true), key(map, pp, '', ic(map.playpause ? 'pp' : pp === 'play' ? 'play' : 'pause')), key(map, map.stop ? 'stop' : 'pause', '', ic(map.stop ? 'stop' : 'pause')), key(map, 'ff', '', ic('ff'), true)]));
    }
    // numbers + extras
    var hasNum = 0; for (var d = 0; d <= 9; d++) if (map['d' + d]) hasNum++;
    var extras = (r.buttons || []).filter(function (b, ix) { return !used[ix]; });
    ['exit', 'info', 'guide', 'last', 'rec', 'next', 'prev'].forEach(function (k) { if (map[k]) extras.unshift(map[k]); });
    if (map.play && map.pause && pp === 'play') extras.unshift(map.pause);
    var hasColors = map.red || map.green || map.yellow || map.blue;
    var tabs = h('div', { 'class': 'tabs' }), panel = h('div');
    var tabList = [];
    if (hasNum >= 5) tabList.push(['num', 'الأرقام']);
    if (extras.length || hasColors) tabList.push(['more', 'أزرار أخرى (' + (extras.length + (hasColors ? 4 : 0)) + ')']);
    function showTab(t) {
      Array.prototype.forEach.call(tabs.children, function (b) { b.classList.toggle('on', b.getAttribute('data-t') === t); });
      panel.innerHTML = '';
      if (t === 'num') {
        var pad = h('div', { 'class': 'pad' });
        [1, 2, 3, 4, 5, 6, 7, 8, 9].forEach(function (n) { pad.appendChild(key(map, 'd' + n, '', String(n))); });
        pad.appendChild(key(map, 'last', '', gl('swap', 'amber')));
        pad.appendChild(key(map, 'd0', '', '0'));
        pad.appendChild(key(map, 'info', '', gl('info', 'cyan')));
        panel.appendChild(pad);
      } else {
        if (hasColors) {
          var cl = h('div', { 'class': 'colors' });
          [['red', '#e5484d'], ['green', '#30a46c'], ['yellow', '#f5d90a'], ['blue', '#3e63dd']].forEach(function (x) {
            var el = key(map, x[0], '', ''); el.style.background = x[1]; if (!map[x[0]]) el.style.opacity = '.2'; cl.appendChild(el);
          });
          panel.appendChild(cl);
        }
        var g = h('div', { 'class': 'xgrid', style: hasColors ? 'margin-top:10px' : '' });
        extras.forEach(function (b) { g.appendChild(gridKey(b)); });
        panel.appendChild(g);
      }
    }
    tabList.forEach(function (t) { tabs.appendChild(h('button', { 'data-t': t[0], text: t[1], onclick: function () { showTab(t[0]); } })); });
    if (tabList.length) { rc.appendChild(tabs); rc.appendChild(panel); showTab(tabList[0][0]); }
    main.appendChild(rc);
    if (map.vol_up || map.vol_dn) useVolumeKeys({ vol_up: function () { sendBtn(map.vol_up); }, vol_dn: function () { sendBtn(map.vol_dn); } });
  }
  function isRepeat(name) {
    var c = canon(name);
    if (c) return /^(vol_|ch_|up$|down$|left$|right$)/.test(c);
    var n = norm(name);
    return /(\+|-|\bup|\bdown|\bdn)$/.test(n) && /(vol|temp|bright|speed|fan|ch|light|dim|level|bass|treble|zoom|focus)/.test(n);
  }
  function gridKey(b) {
    var lab = label(b[0]);
    var el = h('button', { 'class': 'k art', html: keyArt(b[0], 30) + '<span class="kl">' + esc(lab) + '</span>' + (lab !== b[0] ? '<small>' + esc(b[0]) + '</small>' : '') });
    press(el, function () { sendBtn(b); }, isRepeat(b[0]));
    return el;
  }
  function gridRemote(r) {
    var rc = h('div', { 'class': 'rc' });
    var bs = (r.buttons || []).slice();
    var pw = powerBtn(bs, r.kind === 'acfile');
    var g = h('div', { 'class': 'xgrid' });
    if (pw && canon(pw[0])) {
      var el = h('button', { 'class': 'k pw', html: ic('power') + esc(label(pw[0])) + (label(pw[0]) !== pw[0] ? '<small>' + esc(pw[0]) + '</small>' : '') });
      press(el, function () { sendBtn(pw); }); g.appendChild(el);
      bs = bs.filter(function (b) { return b !== pw; });
    }
    bs.forEach(function (b) { g.appendChild(gridKey(b)); });
    rc.appendChild(g);
    if (r.kind === 'acfile') rc.appendChild(h('p', { 'class': 'note', text: 'هذا الريموت محفوظ كأزرار مسجّلة من ريموت أصلي. إذا أردت التحكم الكامل بالحرارة فجرّب «تجربة موديل آخر» واختر أحد البروتوكولات (Gree أو Midea أو Coolix أو LG).' }));
    main.appendChild(rc);
    var vu = findBtn(r.buttons || [], ['vol_up']), vd = findBtn(r.buttons || [], ['vol_dn']);
    if (vu || vd) useVolumeKeys({ vol_up: function () { sendBtn(vu); }, vol_dn: function () { sendBtn(vd); } });
  }

  /* air conditioner with full state: built-in protocol engines or code tables */
  var MODE_INFO = {
    cool: ['تبريد', 'cool', 'blue'], heat: ['تدفئة', 'sun', 'orange'], dry: ['تجفيف', 'drop', 'teal'], fan: ['مروحة', 'fan', 'green'], fan_only: ['مروحة', 'fan', 'green'],
    auto: ['تلقائي', 'auto', 'violet'], heat_cool: ['تلقائي', 'auto', 'violet'], cold: ['تبريد', 'cool', 'blue'], ai: ['ذكي', 'spark', 'purple'], ifeel: ['إحساس', 'spark', 'purple'],
    ion: ['أيونات', 'spark', 'cyan'], humidity: ['رطوبة', 'drop', 'teal'], cool_econo: ['تبريد موفّر', 'leaf', 'green'], cool_powerful: ['تبريد قوي', 'bolt', 'amber'], sweep: ['تأرجح', 'swing', 'cyan']
  };
  function modeInfo(m) { return MODE_INFO[m] || MODE_INFO[String(m).toLowerCase()] || [String(m).replace(/_/g, ' '), 'spark', 'slate']; }
  var FAN_AR = { auto: 'تلقائي', low: 'منخفض', lowest: 'الأدنى', ultralow: 'الأدنى', quiet: 'هادئ', silent: 'صامت', night: 'ليلي', mid: 'متوسط', medium: 'متوسط', med: 'متوسط', middle: 'متوسط',
    mediumlow: 'متوسط−', lowmedium: 'متوسط−', mediumhigh: 'متوسط+', high: 'عالٍ', highest: 'الأعلى', max: 'الأقصى', turbo: 'تيربو', powerful: 'قوي', strong: 'قوي', focus: 'مركّز', diffuse: 'منتشر' };
  function fanLabel(f) { var k = String(f).toLowerCase().replace(/[\s_-]/g, ''), m = k.match(/^(level|speed)(\d)$/); return m ? 'مستوى ' + m[2] : FAN_AR[k] || String(f); }
  function fanLevel(f, list) { var k = String(f).toLowerCase(); if (/auto/.test(k)) return 0; var i = list.indexOf(f), n = list.filter(function (x) { return !/auto/i.test(x); }).length || 1, j = list.filter(function (x) { return !/auto/i.test(x); }).indexOf(f); return j < 0 ? i : Math.max(1, Math.round((j + 1) * 3 / n)); }
  var SWING_AR = { off: 'متوقف', on: 'يعمل', auto: 'تلقائي', both: 'كل الاتجاهات', vertical: 'عمودي', horizontal: 'أفقي', swing: 'تأرجح', fixed: 'ثابت', stop: 'متوقف', high: 'أعلى', highest: 'الأعلى',
    mid: 'وسط', middle: 'وسط', low: 'أسفل', lowest: 'الأسفل', top: 'أعلى', bottom: 'أسفل', left: 'يسار', right: 'يمين', '3d': 'ثلاثي الأبعاد', full: 'كامل' };
  function swingLabel(w) { var k = String(w).toLowerCase(); return SWING_AR[k] || String(w).replace(/_/g, ' '); }
  function tabState(T) {
    var fan = T.fans.filter(function (f) { return /auto/i.test(f); })[0] || T.fans[0];
    var mode = T.modes.indexOf('cool') >= 0 ? 'cool' : T.modes[0];
    var t = Math.min(T.max, Math.max(T.min, 24));
    return { power: true, mode: mode, fan: fan, temp: t, swing: T.swings[0] };
  }
  /* -> Promise of {min,max,step,modes,fans,swings,send(state, extra),extras,name} */
  function acModel(r) {
    if (r.ac.tab) return acTable(r.ac.tab).then(function (T) {
      if (!r.ac.state) r.ac.state = tabState(T);
      var st = r.ac.state;
      if (T.modes.indexOf(st.mode) < 0) st.mode = T.modes[0];
      if (T.fans.length && T.fans.indexOf(st.fan) < 0) st.fan = T.fans[0];
      if (T.swings.length && T.swings.indexOf(st.swing) < 0) st.swing = T.swings[0];
      return { min: T.min, max: T.max, step: T.step || 1, modes: T.modes, fans: T.fans, swings: T.swings.length > 1 ? T.swings : [], name: T.m,
        send: function (state) { var sg = IR.tabSignal(T, state); if (!sg) { toast('هذا الوضع غير موجود في ريموت هذا المكيف'); return false; } return transmit(sg); }, extras: [] };
    });
    var e = IR.AC[r.ac.engine];
    var extras = [];
    if (r.ac.engine === 'gree') extras = [['swing', 'التأرجح', 'swing', 'cyan', 'toggle'], ['light', 'إضاءة الشاشة', 'light', 'yellow', 'toggle'], ['turbo', 'تيربو', 'bolt', 'amber', 'toggle']];
    else if (e.extra) {
      if (e.extra.swing) extras.push(['swing', 'التأرجح', 'swing', 'cyan', 'code']);
      if (e.extra.swing_step) extras.push(['swing_step', 'اتجاه الهواء', 'swap', 'violet', 'code']);
      if (e.extra.light) extras.push(['light', 'إضاءة الشاشة', 'light', 'yellow', 'code']);
    }
    return Promise.resolve({ min: e.min, max: e.max, step: 1, modes: e.modes, fans: e.fans, swings: [], name: e.name, extras: extras,
      send: function (state, extra) { return transmit(IR.acSignal(r.ac.engine, r.ac.variant, state, extra)); } });
  }
  function acSend(r, extra) { return acModel(r).then(function (m) { return m.send(r.ac.state, extra); }); }
  function acPower(r, on) {
    return acModel(r).then(function (m) { var st = r.ac.state; st.power = on; st.fresh = on; m.send(st); st.fresh = false; save(); });
  }
  function gauge(st, m) {
    var f = m.max > m.min ? (st.temp - m.min) / (m.max - m.min) : .5, R = 76, C = 2 * Math.PI * R, arc = C * .75;
    var dash = st.power && st.mode !== 'fan' && st.mode !== 'fan_only' ? Math.max(.02, f) * arc : 0;
    return '<svg class="gauge" viewBox="0 0 200 200"><defs><linearGradient id="gg" x1="0" y1="1" x2="1" y2="0"><stop offset="0" stop-color="#4cc3ff"/><stop offset=".55" stop-color="#9c8cff"/><stop offset="1" stop-color="#ff8a4c"/></linearGradient></defs>' +
      '<circle cx="100" cy="100" r="' + R + '" fill="none" stroke="currentColor" stroke-opacity=".12" stroke-width="12" stroke-linecap="round" stroke-dasharray="' + arc + ' ' + C + '" transform="rotate(135 100 100)"/>' +
      '<circle cx="100" cy="100" r="' + R + '" fill="none" stroke="url(#gg)" stroke-width="12" stroke-linecap="round" stroke-dasharray="' + dash + ' ' + C + '" transform="rotate(135 100 100)"/></svg>';
  }
  function bars(level) {
    var o = '<svg viewBox="0 0 24 24" class="bars" aria-hidden="true">';
    [[5, 15, 4], [11, 11, 8], [17, 6, 13]].forEach(function (b, i) { o += '<rect x="' + (b[0] - 1.8) + '" y="' + b[1] + '" width="3.6" height="' + (19 - b[1]) + '" rx="1.8" fill="currentColor" opacity="' + (level === 0 || i < level ? 1 : .25) + '"/>'; });
    return o + (level === 0 ? '<text x="12" y="9" text-anchor="middle" font-size="7" font-weight="800" fill="currentColor">A</text>' : '') + '</svg>';
  }
  function acRemote(r) {
    var rc = h('div', { 'class': 'rc' }, [h('p', { 'class': 'note', text: 'جارٍ التحميل…' })]);
    main.appendChild(rc);
    acModel(r).then(function (m) { rc.innerHTML = ''; acBuild(r, m, rc); }).catch(function () { rc.innerHTML = ''; rc.appendChild(h('p', { 'class': 'note', text: 'تعذّر تحميل ريموت هذا المكيف.' })); });
  }
  function acBuild(r, m, rc) {
    var st = r.ac.state;
    var scr = h('div'), modesEl = h('div', { 'class': 'modes' }), fansEl = h('div', { 'class': 'fans' }), swEl = h('div', { 'class': 'fans' });
    function paint() {
      var md = modeInfo(st.mode);
      scr.className = 'acs' + (!st.power ? ' offst' : st.mode === 'heat' ? ' heat' : '');
      var fanOnly = st.mode === 'fan' || st.mode === 'fan_only';
      var tt = String(st.temp).replace(/\.0$/, '');
      scr.innerHTML = gauge(st, m) + '<div class="st">' + (st.power ? '<i class="dot"></i>يعمل' : 'متوقف') + '</div>' +
        '<div class="tp">' + (fanOnly && st.power ? '<span class="fo">' + ic('fan') + '</span>' : tt + '<sup>°C</sup>') + '</div>' +
        '<div class="meta"><span>' + tile(md[1], 20, md[2]) + md[0] + '</span><span>' + bars(fanLevel(st.fan, m.fans)) + fanLabel(st.fan) + '</span>' + (m.swings.length && st.swing ? '<span>' + ic('swing') + swingLabel(st.swing) + '</span>' : st.swing === true ? '<span>' + ic('swing') + 'تأرجح</span>' : '') + '</div>';
      Array.prototype.forEach.call(modesEl.children, function (b) { b.classList.toggle('on', b.getAttribute('data-v') === st.mode); });
      Array.prototype.forEach.call(fansEl.children, function (b) { b.classList.toggle('on', b.getAttribute('data-v') === st.fan); });
      Array.prototype.forEach.call(swEl.children, function (b) { b.classList.toggle('on', b.getAttribute('data-v') === String(st.swing)); });
    }
    function change(fn) { var wasOff = !st.power; fn(); if (wasOff) st.power = true; st.fresh = wasOff; m.send(st); st.fresh = false; save(); paint(); }
    rc.appendChild(scr);
    var minus = h('button', { 'class': 'k tk', html: '<span style="color:#4cc3ff">' + ic('minus') + '</span>', 'aria-label': 'خفض الحرارة' }), plus = h('button', { 'class': 'k tk', html: '<span style="color:#ff8a4c">' + ic('plus') + '</span>', 'aria-label': 'رفع الحرارة' });
    var pw = h('button', { 'class': 'k pw round', html: ic('power'), 'aria-label': 'تشغيل/إيقاف' });
    function tUp() { if (st.temp < m.max) change(function () { st.temp = Math.round((st.temp + m.step) * 10) / 10; }); else toast('أعلى درجة ' + m.max + '°'); }
    function tDn() { if (st.temp > m.min) change(function () { st.temp = Math.round((st.temp - m.step) * 10) / 10; }); else toast('أدنى درجة ' + m.min + '°'); }
    press(minus, tDn, true); press(plus, tUp, true);
    press(pw, function () { st.power = !st.power; st.fresh = st.power; m.send(st); st.fresh = false; save(); paint(); });
    rc.appendChild(h('div', { 'class': 'acrow' }, [minus, pw, plus]));
    rc.appendChild(h('div', { 'class': 'lbl', text: 'الوضع' }));
    m.modes.forEach(function (md) {
      var info = modeInfo(md);
      modesEl.appendChild(h('button', { 'data-v': md, html: tile(info[1], 30, info[2]) + '<span>' + esc(info[0]) + '</span>', onclick: function () { change(function () { st.mode = md; }); } }));
    });
    rc.appendChild(modesEl);
    if (m.fans.length) {
      rc.appendChild(h('div', { 'class': 'lbl', text: 'سرعة المروحة' }));
      m.fans.forEach(function (f) { fansEl.appendChild(h('button', { 'data-v': f, html: bars(fanLevel(f, m.fans)) + '<span>' + esc(fanLabel(f)) + '</span>', onclick: function () { change(function () { st.fan = f; }); } })); });
      rc.appendChild(fansEl);
    }
    if (m.swings.length) {
      rc.appendChild(h('div', { 'class': 'lbl', text: 'اتجاه الهواء والتأرجح' }));
      m.swings.forEach(function (w) { swEl.appendChild(h('button', { 'data-v': w, html: ic('swing') + '<span>' + esc(swingLabel(w)) + '</span>', onclick: function () { change(function () { st.swing = w; }); } })); });
      rc.appendChild(swEl);
    }
    if (m.extras.length) {
      var ex = h('div', { 'class': 'xgrid' });
      m.extras.forEach(function (x) {
        var el = h('button', { 'class': 'k art', html: tile(x[2], 30, x[3]) + '<span class="kl">' + x[1] + '</span>' });
        press(el, function () {
          if (x[4] === 'toggle') { change(function () { if (x[0] === 'light') st.light = st.light === false; else st[x[0]] = !st[x[0]]; }); toast(x[1] + ': ' + ((x[0] === 'light' ? st.light !== false : st[x[0]]) ? 'يعمل' : 'متوقف')); }
          else { m.send(st, x[0]); if (x[0] === 'swing') { st.swing = !st.swing; save(); paint(); } }
        });
        ex.appendChild(el);
      });
      rc.appendChild(ex);
    }
    rc.appendChild(h('p', { 'class': 'note', text: 'كل ضغطة ترسل الحالة كاملة (التشغيل والوضع والحرارة والمروحة) كما يفعل الريموت الأصلي. إذا تغيّر المكيف من ريموته الأصلي فاضغط أي زر هنا لمزامنته.' }));
    paint();
    useVolumeKeys({ vol_up: tUp, vol_dn: tDn });
  }

  /* ---------------- quick actions (macros) ---------------- */
  function stepLabel(s) {
    var r = getRemote(s.r); if (!r) return null;
    var k = s.k === 'ac:on' ? 'تشغيل' : s.k === 'ac:off' ? 'إيقاف' : label(s.k);
    return r.name + ' ← ' + k;
  }
  function runMacro(m) {
    var steps = m.steps.filter(function (s) { return getRemote(s.r); });
    if (!steps.length) { toast('هذا الأمر فارغ'); return; }
    toast('تشغيل «' + m.name + '»');
    var n = 0;
    (function nextStep() {
      if (n >= steps.length) return;
      var s = steps[n++], r = getRemote(s.r);
      if (r.kind === 'ac') acPower(r, s.k === 'ac:on');
      else { var b = (r.buttons || []).filter(function (x) { return x[0] === s.k; })[0]; if (b) sendCode(b[1]); }
      setTimeout(nextStep, 800);
    })();
  }
  function macroMenu(m) {
    openSheet(m.name, h('div', { 'class': 'list' }, [
      li('tile:play:green', 'تشغيل', null, null, function () { closeSheet(); runMacro(m); }),
      li('tile:edit:blue', 'تعديل', null, null, function () { closeSheet(); setTimeout(function () { editMacro(m); }, 260); }),
      li('tile:trash:red', 'حذف', null, null, function () { closeSheet(); S.macros = S.macros.filter(function (x) { return x.id !== m.id; }); save(); render(stack[stack.length - 1]); })
    ]));
  }
  function editMacro(m) {
    var draft = m ? { id: m.id, name: m.name, steps: m.steps.slice() } : { id: uid(), name: '', steps: [] };
    var body = h('div');
    function draw() {
      body.innerHTML = '';
      var nm = h('input', { value: draft.name, placeholder: 'اسم الأمر، مثل: تشغيل التلفاز والرسيفر', maxlength: 30 });
      nm.addEventListener('input', function () { draft.name = nm.value; });
      body.appendChild(nm);
      var st = h('div', { 'class': 'steps mt' });
      draft.steps.forEach(function (s, ix) {
        var t = stepLabel(s); if (!t) return;
        st.appendChild(h('div', { 'class': 'stepi' }, [h('div', { 'class': 't', text: t }), h('button', { 'class': 'ib', html: ic('trash'), onclick: function () { draft.steps.splice(ix, 1); draw(); } })]));
      });
      body.appendChild(st);
      body.appendChild(h('button', { 'class': 'btn ghost mt', style: 'width:100%', html: ic('plus') + 'إضافة خطوة', onclick: pickRemote }));
      body.appendChild(h('div', { 'class': 'row mt' }, [
        h('button', { 'class': 'btn ghost', text: 'إلغاء', onclick: closeSheet }),
        h('button', { 'class': 'btn pri', text: 'حفظ', onclick: function () {
          if (!draft.name.trim()) { toast('اكتب اسمًا للأمر'); return; }
          if (!draft.steps.length) { toast('أضف خطوة واحدة على الأقل'); return; }
          draft.name = draft.name.trim();
          var ix = -1; S.macros.forEach(function (x, k) { if (x.id === draft.id) ix = k; });
          if (ix >= 0) S.macros[ix] = draft; else S.macros.push(draft);
          save(); closeSheet(); render(stack[stack.length - 1]);
        } })
      ]));
      openSheet(m ? 'تعديل الأمر' : 'أمر سريع جديد', body);
    }
    function pickRemote() {
      var l = h('div', { 'class': 'list' });
      S.remotes.forEach(function (r) { l.appendChild(li('art:' + (r.kind === 'ac' || r.kind === 'acfile' ? 'ac' : cat(r.cat).ic), r.name, niceBrand(r.brand), null, function () { pickKey(r); })); });
      l.appendChild(h('button', { 'class': 'btn ghost mt', style: 'width:100%', text: 'رجوع', onclick: draw }));
      openSheet('اختر الجهاز', l);
    }
    function pickKey(r) {
      var l = h('div', { 'class': 'list' });
      var opts = r.kind === 'ac' ? [['ac:on', 'تشغيل'], ['ac:off', 'إيقاف']] : (r.buttons || []).map(function (b) { return [b[0], label(b[0])]; });
      opts.forEach(function (o) { l.appendChild(li(null, o[1], o[1] !== o[0] && o[0].indexOf('ac:') ? o[0] : null, null, function () { draft.steps.push({ r: r.id, k: o[0] }); draw(); })); });
      openSheet(r.name + ': اختر الزر', h('div', {}, [l, h('button', { 'class': 'btn ghost mt', style: 'width:100%', text: 'رجوع', onclick: pickRemote })]));
    }
    draw();
  }

  /* ---------------- import ---------------- */
  function viewImport() {
    setBar('استيراد ريموت', 'ملف ‎.ir‎ أو أكواد Pronto');
    var parsed = [];
    var info = h('p', { 'class': 'note', text: 'اختر ملف ريموت بصيغة Flipper Zero (‎.ir‎)، أو الصق محتواه، أو الصق أكواد Pronto (سطر لكل زر، ويمكن كتابة اسم الزر قبل الكود ثم نقطتين).' });
    var file = h('input', { type: 'file', accept: '.ir,.txt,text/plain,application/octet-stream,*/*', style: 'display:none' });
    var ta = h('textarea', { placeholder: 'Filetype: IR signals file\nname: Power\ntype: parsed\nprotocol: NEC\naddress: 04 00 00 00\ncommand: 08 00 00 00\n\nأو:\nPower: 0000 006D 0022 0002 0157 00AC …' });
    var result = h('div', { 'class': 'note mt' });
    var kindSel = h('div', { 'class': 'seg mt' });
    var kind = 'tv';
    [['tv', 'تلفاز/رسيفر'], ['acfile', 'مكيف'], ['generic', 'جهاز آخر']].forEach(function (k) {
      kindSel.appendChild(h('button', { 'data-v': k[0], 'class': k[0] === kind ? 'on' : '', text: k[1], onclick: function () { kind = k[0]; Array.prototype.forEach.call(kindSel.children, function (b) { b.classList.toggle('on', b.getAttribute('data-v') === kind); }); } }));
    });
    var name = h('input', { placeholder: 'اسم الجهاز', maxlength: 40, 'class': 'mt' });
    function parse(text) {
      parsed = IR.parseFlipper(text);
      if (!parsed.length) {
        parsed = [];
        String(text).split(/\r?\n/).forEach(function (line, ix) {
          line = line.trim(); if (!line) return;
          var nm = 'زر ' + (ix + 1), code = line, m = line.match(/^([^:]{1,40}):\s*(.+)$/);
          if (m && /^[0-9a-f]{4}\s/i.test(m[2].trim())) { nm = m[1].trim(); code = m[2]; }
          var sig = IR.parsePronto(code); if (sig) parsed.push([nm, sig]);
        });
      }
      var ok = parsed.filter(function (b) { return IR.supported(b[1]); });
      var bad = parsed.length - ok.length;
      parsed = ok;
      result.textContent = parsed.length ? 'وُجد ' + parsed.length + ' زر' + (bad ? ' (تجاهلنا ' + bad + ' بصيغة غير مدعومة)' : '') + '.' : (text.trim() ? 'لم نتعرف على أي زر في هذا النص.' : '');
      var m2 = String(text).match(/#\s*([^\n]{3,40})/);
      if (!name.value && m2) name.value = m2[1].trim();
    }
    file.addEventListener('change', function () {
      var f = file.files && file.files[0]; if (!f) return;
      var rd = new FileReader();
      rd.onload = function () { ta.value = String(rd.result).slice(0, 400000); if (!name.value) name.value = f.name.replace(/\.[^.]+$/, '').replace(/_/g, ' '); parse(ta.value); };
      rd.readAsText(f);
    });
    var tm = null;
    ta.addEventListener('input', function () { clearTimeout(tm); tm = setTimeout(function () { parse(ta.value); }, 250); });
    main.appendChild(info);
    main.appendChild(h('button', { 'class': 'btn mt', style: 'width:100%', html: ic('file') + 'اختيار ملف من الهاتف', onclick: function () { file.click(); } }));
    main.appendChild(file);
    main.appendChild(h('div', { 'class': 'mt' }, [ta]));
    main.appendChild(result);
    main.appendChild(h('div', { 'class': 'lbl mt2', text: 'نوع الجهاز' }));
    main.appendChild(kindSel);
    main.appendChild(name);
    main.appendChild(h('div', { 'class': 'row mt' }, [
      h('button', { 'class': 'btn ghost', html: ic('beam') + 'اختبار أول زر', onclick: function () { if (!parsed.length) { toast('لا توجد أزرار بعد'); return; } var p = powerBtn(parsed, kind === 'acfile'); sendCode(p[1]); } }),
      h('button', { 'class': 'btn pri', html: ic('save') + 'حفظ الريموت', onclick: function () {
        if (!parsed.length) { toast('لا توجد أزرار بعد'); return; }
        var r = { id: uid(), created: Date.now(), used: Date.now(), name: name.value.trim() || 'ريموت مستورد', cat: kind === 'acfile' ? 'ac' : kind === 'tv' ? 'tv' : 'misc', brand: '', model: 'مستورد', kind: kind, buttons: parsed };
        S.remotes.push(r); save();
        while (stack.length > 1) { var e = stack.pop(); if (e.leave) e.leave(); }
        show(viewRemote, { id: r.id }); toast('تم الحفظ');
      } })
    ]));
    main.appendChild(h('p', { 'class': 'note mt2', text: 'مصادر مجانية للملفات: مستودع Flipper-IRDB على GitHub (موجود كاملًا داخل التطبيق)، وموقع irdb.tk لأكواد Pronto.' }));
  }

  /* ---------------- settings ---------------- */
  function viewSettings() {
    setBar('الإعدادات');
    function sw(keyName, title, sub, art) {
      var s = h('span', { 'class': 'sw' + (S.set[keyName] ? ' on' : '') });
      return h('button', { 'class': 'li', onclick: function () { S.set[keyName] = !S.set[keyName]; s.classList.toggle('on', !!S.set[keyName]); save(); } }, [
        art ? h('span', { 'class': 'lead', html: tile(art[0], 38, art[1]) }) : null,
        h('div', { 'class': 't', html: '<b>' + esc(title) + '</b>' + (sub ? '<span>' + esc(sub) + '</span>' : '') }), s
      ]);
    }
    main.appendChild(h('div', { 'class': 'sec', html: '<span>التحكم</span>' }));
    main.appendChild(h('div', { 'class': 'list' }, [
      sw('haptic', 'اهتزاز عند الضغط', 'إحساس بأن الزر أُرسل', ['vibrate', 'purple']),
      sw('volKeys', 'أزرار الصوت في الهاتف', 'تتحكم في صوت التلفاز أو حرارة المكيف أثناء فتح الريموت', ['speaker', 'blue']),
      sw('repeat', 'التكرار عند الضغط المطوّل', 'للصوت والقنوات والأسهم والحرارة', ['loop', 'green'])
    ]));
    main.appendChild(h('div', { 'class': 'sec', html: '<span>المظهر</span>' }));
    var seg = h('div', { 'class': 'seg' });
    [['dark', 'داكن'], ['light', 'فاتح']].forEach(function (t) {
      seg.appendChild(h('button', { 'class': S.set.theme === t[0] ? 'on' : '', text: t[1], onclick: function () { S.set.theme = t[0]; save(); applyTheme(); render(stack[stack.length - 1]); } }));
    });
    main.appendChild(seg);
    main.appendChild(h('div', { 'class': 'sec', html: '<span>منفذ الأشعة تحت الحمراء</span>' }));
    var card = h('div', { 'class': 'card' }, [
      h('div', { 'class': 'kv', html: '<span>الحالة</span><span>' + (IRINFO.has ? 'متوفر ✓' : 'غير متوفر') + '</span>' }),
      IRINFO.model ? h('div', { 'class': 'kv', html: '<span>الهاتف</span><span>' + esc(IRINFO.model) + '</span>' }) : null,
      IRINFO.ranges && IRINFO.ranges.length ? h('div', { 'class': 'kv', html: '<span>الترددات</span><span>' + IRINFO.ranges.map(function (x) { return Math.round(x[0] / 1000) + '–' + Math.round(x[1] / 1000) + ' kHz'; }).join('، ') + '</span>' }) : null,
      h('p', { 'class': 'note', style: 'margin:10px 0 0', text: 'للتأكد أن المنفذ يعمل: افتح كاميرا الهاتف الأمامية لهاتف آخر ووجّه إليها أعلى هاتفك واضغط أي زر؛ سترى ضوءًا بنفسجيًا خافتًا يومض.' })
    ]);
    main.appendChild(card);
    main.appendChild(h('div', { 'class': 'sec', html: '<span>النسخ الاحتياطي</span>' }));
    var inFile = h('input', { type: 'file', accept: '.json,application/json,text/plain,*/*', style: 'display:none' });
    inFile.addEventListener('change', function () {
      var f = inFile.files && inFile.files[0]; if (!f) return;
      var rd = new FileReader();
      rd.onload = function () {
        try {
          var d = JSON.parse(rd.result); if (!d || !d.remotes) throw new Error('bad');
          var ids = {}; S.remotes.forEach(function (r) { ids[r.id] = 1; });
          var add = 0;
          d.remotes.forEach(function (r) { if (!ids[r.id] && (r.buttons || r.ac)) { S.remotes.push(r); add++; } });
          (d.macros || []).forEach(function (m) { if (!S.macros.some(function (x) { return x.id === m.id; })) S.macros.push(m); });
          save(); toast('تمت استعادة ' + add + ' جهاز');
        } catch (e) { toast('الملف غير صالح'); }
      };
      rd.readAsText(f);
    });
    main.appendChild(inFile);
    main.appendChild(h('div', { 'class': 'list' }, [
      li('tile:save:teal', 'حفظ نسخة احتياطية', 'ملف يضم كل أجهزتك وأوامرك السريعة', null, function () {
        var data = JSON.stringify({ app: 'vadila-remote', v: 1, date: new Date().toISOString(), remotes: S.remotes, macros: S.macros }, null, 1);
        if (A && A.saveFile) A.saveFile('vadila-remote-backup.json', data);
        else { var a = document.createElement('a'); a.href = URL.createObjectURL(new Blob([data], { type: 'application/json' })); a.download = 'vadila-remote-backup.json'; a.click(); }
      }),
      li('tile:restore:amber', 'استعادة من نسخة احتياطية', null, null, function () { inFile.click(); })
    ]));
    main.appendChild(h('div', { 'class': 'sec', html: '<span>حول التطبيق</span>' }));
    var meta = DB.index ? DB.index : {};
    main.appendChild(h('div', { 'class': 'card' }, [
      h('div', { 'class': 'kv', html: '<span>الإصدار</span><span>' + esc(A && A.version ? A.version() : '1.0') + '</span>' }),
      h('div', { 'class': 'kv', html: '<span>قاعدة الريموتات</span><span>' + (DB.search ? DB.search.length : '≈8900') + ' ريموت + ' + ((DB.index && DB.index.actab) ? DB.index.actab.reduce(function (a, x) { return a + x[1].length; }, 0) : 0) + ' مكيف بتحكم كامل</span>' }),
      h('div', { 'class': 'kv', html: '<span>العلامات التجارية</span><span>' + countBrands() + '</span>' }),
      h('p', { 'class': 'note', style: 'margin:10px 0 0', html: 'مصادر الأكواد: مشروع Flipper-IRDB المفتوح (CC0)، وجداول المكيفات من SmartIR (ترخيص MIT، حقوق Vassilis Panos والمساهمين). بروتوكولات Gree وMidea وCoolix وLG مطابَقة مع تسجيلات حقيقية من ريموتات أصلية. التطبيق لا يحتاج إلى الإنترنت ولا يجمع أي بيانات.' + (meta.built ? '<br>تاريخ القاعدة: ' + esc(meta.built) : '') }),
      h('p', { 'class': 'note ltr', style: 'margin:8px 0 0;font-size:11.5px;text-align:left', text: 'Contains/accesses irdb by Simon Peter and contributors, used under permission. For licensing details and for information on how to contribute to the database, see https://github.com/probonopd/irdb' })
    ]));
  }

  function countBrands() {
    var seen = {};
    CATS.forEach(function (c) { brandsFor(c).forEach(function (b) { seen[b.name.toLowerCase().replace(/[^a-z0-9]/g, '')] = 1; }); });
    return Object.keys(seen).length;
  }

  /* ---------------- boot ---------------- */
  function boot() {
    main = $('main'); bar = $('#bar');
    $('#scrim').addEventListener('click', closeSheet);
    readIr();
    stack = [];
    main.innerHTML = '<p class="note" style="text-align:center;margin-top:40px">جارٍ التحميل…</p>';
    loadIndex().then(function () { show(viewHome); }).catch(function (e) {
      show(viewHome);
      toast('تعذّر تحميل قاعدة الريموتات');
    });
  }
  window.toast = toast;
  window.onResumeApp = function () { readIr(); if (VOL && A && S.set.volKeys) try { A.setVolumeKeys(true); } catch (e) {} };
  window.__app = { S: S, show: show, views: { home: viewHome, add: viewAdd, brands: viewBrands, match: viewMatch, remote: viewRemote, settings: viewSettings, imp: viewImport }, label: label, canon: canon, brandsFor: brandsFor, cat: cat, DB: DB };
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', boot); else boot();
})();
