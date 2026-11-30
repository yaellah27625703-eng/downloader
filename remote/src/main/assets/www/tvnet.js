/* Wi-Fi control of smart TVs: Samsung (Tizen, 2016+), LG (webOS) and Roku TVs.
   The phone talks to the TV over the home network, so distance and walls do not matter.
   Protocol facts from samsung-tv-ws-api (xchwarze, LGPL-3.0) and aiowebostv (Apache-2.0); see README. */
(function () {
  'use strict';
  var A = window.Android || null;
  var APP = 'Vadila Remote';
  var seq = 0, socks = {}, reqs = {};

  function b64(s) { try { return btoa(unescape(encodeURIComponent(s))); } catch (e) { return ''; } }

  /* ---- sockets and HTTP through the app (they only reach the home network) ---- */
  function Sock(url) {
    var me = this;
    me.id = ++seq; me.isOpen = false; me.onopen = me.onmessage = me.onclose = null;
    socks[me.id] = me;
    try { A.wsOpen(me.id, url); } catch (e) { setTimeout(function () { me._ev('close', 'no bridge'); }, 0); }
  }
  Sock.prototype._ev = function (k, t) {
    if (k === 'open') { this.isOpen = true; if (this.onopen) this.onopen(); }
    else if (k === 'msg') { if (this.onmessage) this.onmessage(t); }
    else { this.isOpen = false; delete socks[this.id]; var f = this.onclose; this.onclose = null; if (f) f(t || ''); }
  };
  Sock.prototype.send = function (t) { if (!this.isOpen) return false; try { return !!A.wsSend(this.id, t); } catch (e) { return false; } };
  Sock.prototype.close = function () { var f = this.onclose; this.onclose = null; this.isOpen = false; delete socks[this.id]; try { A.wsClose(this.id); } catch (e) {} if (f) f('closed'); };
  window.onWs = function (id, k, t) { var s = socks[id]; if (s) s._ev(k, t); };

  function http(method, url, body) {
    return new Promise(function (ok) {
      var id = ++seq;
      reqs[id] = ok;
      setTimeout(function () { if (reqs[id]) { delete reqs[id]; ok({ status: 0, body: '' }); } }, 7000);
      try { A.http(id, method, url, body || ''); } catch (e) { delete reqs[id]; ok({ status: 0, body: '' }); }
    });
  }
  window.onHttp = function (id, status, body) { var f = reqs[id]; if (f) { delete reqs[id]; f({ status: status, body: body }); } };

  function base(net, save) {
    var d = { net: net, save: save || function () {}, state: 'idle', subs: [], pending: null };
    d.set = function (s) { if (d.state === s) return; d.state = s; d.subs.slice().forEach(function (f) { try { f(s); } catch (e) {} }); };
    d.on = function (f) { d.subs.push(f); return function () { d.subs = d.subs.filter(function (x) { return x !== f; }); }; };
    d.has = function (k) { return !!(d.map[k] || (d.extra && d.extra[k])); };
    return d;
  }
  function digits(map, fmt) { for (var i = 0; i <= 9; i++) map['d' + i] = fmt(i); return map; }

  /* ---------------- Samsung ---------------- */
  var SAMSUNG = digits({
    power: 'KEY_POWER', vol_up: 'KEY_VOLUP', vol_dn: 'KEY_VOLDOWN', mute: 'KEY_MUTE', ch_up: 'KEY_CHUP', ch_dn: 'KEY_CHDOWN', input: 'KEY_SOURCE',
    up: 'KEY_UP', down: 'KEY_DOWN', left: 'KEY_LEFT', right: 'KEY_RIGHT', ok: 'KEY_ENTER', back: 'KEY_RETURN', exit: 'KEY_EXIT', home: 'KEY_HOME',
    menu: 'KEY_MENU', info: 'KEY_INFO', guide: 'KEY_GUIDE', last: 'KEY_PRECH', play: 'KEY_PLAY', pause: 'KEY_PAUSE', stop: 'KEY_STOP', ff: 'KEY_FF',
    rew: 'KEY_REWIND', rec: 'KEY_REC', red: 'KEY_RED', green: 'KEY_GREEN', yellow: 'KEY_YELLOW', blue: 'KEY_CYAN'
  }, function (i) { return 'KEY_' + i; });

  function samsung(net, save) {
    var d = base(net, save), sock = null;
    d.map = SAMSUNG;
    d.extra = { tools: ['Tools', 'KEY_TOOLS'], cc: ['Subtitles', 'KEY_CAPTION'] };
    function url(tls) {
      return (tls ? 'wss://' : 'ws://') + net.ip + ':' + (tls ? 8002 : 8001) + '/api/v2/channels/samsung.remote.control?name=' + b64(APP) +
        (tls && net.token ? '&token=' + encodeURIComponent(net.token) : '');
    }
    d.connect = function () {
      if (d.state === 'ready' && sock && sock.isOpen) return Promise.resolve();
      if (d.pending) return d.pending;
      d.set('connecting');
      d.pending = new Promise(function (ok, fail) {
        var order = net.port === 8001 ? [false, true] : [true, false], k = 0, why = 'off';
        function attempt() {
          if (k >= order.length) { d.pending = null; d.set(why); fail(new Error(why)); return; }
          var tls = order[k++], s = new Sock(url(tls)), done = false, prompt = null, giveUp = null;
          s.onopen = function () {
            /* a TV that already trusts us answers at once; otherwise the owner sees a prompt on the screen */
            prompt = setTimeout(function () { if (!done) d.set('pairing'); }, 1200);
            giveUp = setTimeout(function () { if (!done) { why = 'timeout'; k = order.length; s.close(); } }, 45000);
          };
          s.onmessage = function (m) {
            var o; try { o = JSON.parse(m); } catch (e) { return; }
            if (o.event === 'ms.channel.connect') {
              done = true; clearTimeout(prompt); clearTimeout(giveUp);
              var p = tls ? 8002 : 8001, tok = o.data && o.data.token;
              if ((tok && String(tok) !== net.token) || net.port !== p) { if (tok) net.token = String(tok); net.port = p; d.save(); }
              sock = s;
              s.onclose = function () { if (sock === s) sock = null; d.set('idle'); };
              d.pending = null; d.set('ready'); ok();
            } else if (o.event === 'ms.channel.unauthorized') {
              done = true; clearTimeout(prompt); clearTimeout(giveUp); why = 'denied';
              k = order.length; s.close();
            } else if (o.event === 'ms.channel.timeOut') {
              done = true; why = 'timeout'; k = order.length; s.close();
            }
          };
          s.onclose = function () { clearTimeout(prompt); clearTimeout(giveUp); attempt(); };
        }
        attempt();
      });
      return d.pending;
    };
    d.press = function (key) {
      return !!(sock && sock.send(JSON.stringify({ method: 'ms.remote.control', params: { Cmd: 'Click', DataOfCmd: key, Option: 'false', TypeOfRemote: 'SendRemoteKey' } })));
    };
    d.send = function (k) {
      var key = SAMSUNG[k] || (d.extra[k] && d.extra[k][1]);
      if (!key) return Promise.resolve(false);
      return d.connect().then(function () { return d.press(key); });
    };
    d.close = function () { if (sock) { var s = sock; sock = null; s.close(); } d.set('idle'); };
    d.info = function () {
      return http('GET', 'http://' + net.ip + ':8001/api/v2/').then(function (r) {
        if (r.status !== 200) return null;
        var o; try { o = JSON.parse(r.body); } catch (e) { return null; }
        var dv = o.device || {};
        return { name: dv.name || o.name, model: dv.modelName, mac: dv.wifiMac, tokenAuth: String(dv.TokenAuthSupport) === 'true' };
      });
    };
    return d;
  }

  /* ---------------- LG webOS ---------------- */
  var LGKEYS = digits({
    power: 'POWER', vol_up: 'VOLUMEUP', vol_dn: 'VOLUMEDOWN', mute: 'MUTE', ch_up: 'CHANNELUP', ch_dn: 'CHANNELDOWN', input: 'INPUT_HUB',
    up: 'UP', down: 'DOWN', left: 'LEFT', right: 'RIGHT', ok: 'ENTER', back: 'BACK', exit: 'EXIT', home: 'HOME', menu: 'MENU', info: 'INFO',
    guide: 'GUIDE', play: 'PLAY', pause: 'PAUSE', stop: 'STOP', ff: 'FASTFORWARD', rew: 'REWIND', rec: 'RECORD',
    red: 'RED', green: 'GREEN', yellow: 'YELLOW', blue: 'BLUE'
  }, function (i) { return String(i); });
  /* used when the pointer socket is not available */
  var LGSSAP = { vol_up: 'audio/volumeUp', vol_dn: 'audio/volumeDown', ch_up: 'tv/channelUp', ch_dn: 'tv/channelDown', play: 'media.controls/play',
    pause: 'media.controls/pause', stop: 'media.controls/stop', ff: 'media.controls/fastForward', rew: 'media.controls/rewind' };
  var LG_SIG = 'eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR' +
    '+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4' +
    'RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM' +
    '2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw==';
  var LG_PERMS = ['LAUNCH', 'LAUNCH_WEBAPP', 'APP_TO_APP', 'CLOSE', 'TEST_OPEN', 'TEST_PROTECTED', 'CONTROL_AUDIO', 'CONTROL_DISPLAY',
    'CONTROL_INPUT_JOYSTICK', 'CONTROL_INPUT_MEDIA_RECORDING', 'CONTROL_INPUT_MEDIA_PLAYBACK', 'CONTROL_INPUT_TV', 'CONTROL_POWER',
    'CONTROL_TV_SCREEN', 'READ_APP_STATUS', 'READ_CURRENT_CHANNEL', 'READ_INPUT_DEVICE_LIST', 'READ_NETWORK_STATE', 'READ_RUNNING_APPS',
    'READ_TV_CHANNEL_LIST', 'WRITE_NOTIFICATION_TOAST', 'READ_POWER_STATE', 'READ_COUNTRY_INFO', 'CONTROL_INPUT_TEXT',
    'CONTROL_MOUSE_AND_KEYBOARD', 'READ_INSTALLED_APPS', 'READ_SETTINGS'];
  var LG_SIGNED_PERMS = ['TEST_SECURE', 'CONTROL_INPUT_TEXT', 'CONTROL_MOUSE_AND_KEYBOARD', 'READ_INSTALLED_APPS', 'READ_LGE_SDX',
    'READ_NOTIFICATIONS', 'SEARCH', 'WRITE_SETTINGS', 'WRITE_NOTIFICATION_ALERT', 'CONTROL_POWER', 'READ_CURRENT_CHANNEL',
    'READ_RUNNING_APPS', 'READ_UPDATE_INFO', 'UPDATE_FROM_REMOTE_APP', 'READ_LGE_TV_INPUT_EVENTS', 'READ_TV_CURRENT_TIME'];
  function lgRegister(signed, key) {
    var manifest = { appVersion: '1.1', manifestVersion: 1 };
    if (signed) {
      manifest.permissions = LG_PERMS.slice();
      manifest.signatures = [{ signature: LG_SIG, signatureVersion: 1 }];
      manifest.signed = { appId: 'com.lge.test', created: '20140509', localizedAppNames: { '': 'LG Remote App', 'ko-KR': '리모컨 앱', 'zxx-XX': 'ЛГ Rэмotэ AПП' },
        localizedVendorNames: { '': 'LG Electronics' }, permissions: LG_SIGNED_PERMS.slice(), serial: '2f930e2d2cfe083771f68e4fe7bb07', vendorId: 'com.lge' };
    } else {
      var all = {}; LG_PERMS.concat(LG_SIGNED_PERMS).forEach(function (p) { all[p] = 1; });
      manifest.permissions = Object.keys(all).sort();
    }
    var payload = { forcePairing: false, manifest: manifest, pairingType: 'PROMPT' };
    if (key) payload['client-key'] = key;
    return { type: 'register', id: 'register_0', payload: payload };
  }

  function lg(net, save) {
    var d = base(net, save), main = null, ptr = null, waits = {}, n = 0;
    d.map = LGKEYS;
    d.extra = { netflix: ['Netflix', 'NETFLIX'], amazon: ['Prime Video', 'AMAZON'], youtube: ['YouTube', 'app:youtube.leanback.v4'], qmenu: ['Quick settings', 'QMENU'], recent: ['Recent', 'RECENT'] };
    function request(sock, uri, payload) {
      return new Promise(function (ok) {
        var id = 'q' + (++n);
        waits[id] = ok;
        setTimeout(function () { if (waits[id]) { delete waits[id]; ok(null); } }, 5000);
        if (!sock.send(JSON.stringify({ id: id, type: 'request', uri: 'ssap://' + uri, payload: payload || {} }))) { delete waits[id]; ok(null); }
      });
    }
    d.request = function (uri, payload) { return main ? request(main, uri, payload) : Promise.resolve(null); };
    d.connect = function () {
      if (d.state === 'ready' && main && main.isOpen) return Promise.resolve();
      if (d.pending) return d.pending;
      d.set('connecting');
      d.pending = new Promise(function (ok, fail) {
        var order = net.tls === false ? [false, true] : [true, false], k = 0, why = 'off';
        function attempt() {
          if (k >= order.length) { d.pending = null; d.set(why); fail(new Error(why)); return; }
          var tls = order[k++], s = new Sock((tls ? 'wss://' : 'ws://') + net.ip + ':' + (tls ? 3001 : 3000) + '/');
          var step = 'hello', signed = true, stepTimer = null, giveUp = null, settled = false;
          function next(fn, ms) { clearTimeout(stepTimer); stepTimer = setTimeout(fn, ms); }
          function sys() { step = 'sys'; s.send(JSON.stringify({ id: 'get_sys_info', type: 'request', uri: 'ssap://system/getSystemInfo', payload: {} })); next(register, 2000); }
          function register() { step = 'reg'; clearTimeout(stepTimer); s.send(JSON.stringify(lgRegister(signed, net.key))); }
          function registered(key) {
            settled = true; clearTimeout(stepTimer); clearTimeout(giveUp);
            if ((key && key !== net.key) || net.tls !== tls) { if (key) net.key = key; net.tls = tls; d.save(); }
            main = s;
            s.onclose = function () { if (main === s) main = null; if (ptr) { var p = ptr; ptr = null; p.close(); } d.set('idle'); };
            request(s, 'com.webos.service.networkinput/getPointerInputSocket').then(function (o) {
              var path = o && o.payload && o.payload.socketPath;
              if (path) {
                var p = new Sock(path);
                p.onopen = function () { ptr = p; };
                p.onclose = function () { if (ptr === p) ptr = null; };
              }
              d.pending = null; d.set('ready'); ok();
              if (!net.mac) request(s, 'com.webos.service.connectionmanager/getinfo').then(function (c) {
                var pl = c && c.payload, mac = pl && ((pl.wiredInfo && pl.wiredInfo.macAddress) || (pl.wifiInfo && pl.wifiInfo.macAddress));
                if (mac) { net.mac = mac; d.save(); }
              });
            });
          }
          s.onopen = function () {
            s.send(JSON.stringify({ id: 'hello', type: 'hello', payload: {} }));
            next(sys, 1500); /* older webOS does not answer hello */
            giveUp = setTimeout(function () { if (!settled) { why = 'timeout'; k = order.length; s.close(); } }, 60000);
          };
          s.onmessage = function (m) {
            var o; try { o = JSON.parse(m); } catch (e) { return; }
            if (o.id && waits[o.id]) { var w = waits[o.id]; delete waits[o.id]; w(o); return; }
            if (settled) return;
            if (step === 'hello' && o.type === 'hello') { sys(); return; }
            if (step === 'sys' && o.id === 'get_sys_info') { var pl = o.payload || {}; if (pl.modelName && !net.model) { net.model = pl.modelName; d.save(); } register(); return; }
            if (step === 'reg' || step === 'prompt') {
              if (o.type === 'registered') { registered(o.payload && o.payload['client-key']); return; }
              if (o.type === 'response' && o.payload && o.payload.pairingType === 'PROMPT') { step = 'prompt'; d.set('pairing'); return; }
              if (o.type === 'error' && step === 'reg' && signed) { signed = false; register(); return; }
              if (o.type === 'error') { why = net.key ? 'off' : 'denied'; k = order.length; s.close(); }
            }
          };
          s.onclose = function () { clearTimeout(stepTimer); clearTimeout(giveUp); if (!settled) attempt(); else { d.pending = null; } };
        }
        attempt();
      });
      return d.pending;
    };
    d.press = function (name) {
      if (/^app:/.test(name)) { d.request('system.launcher/launch', { id: name.slice(4) }); return true; }
      if (name === 'POWER') { d.request('system/turnOff'); return true; }
      if (ptr && ptr.send('type:button\nname:' + name + '\n\n')) return true;
      var k = null; for (var x in LGKEYS) if (LGKEYS[x] === name) k = x;
      if (k && LGSSAP[k]) { d.request(LGSSAP[k]); return true; }
      if (name === 'MUTE') { d.request('audio/getStatus').then(function (o) { var mu = o && o.payload && o.payload.mute; d.request('audio/setMute', { mute: !mu }); }); return true; }
      return false;
    };
    d.send = function (k) {
      var key = LGKEYS[k] || (d.extra[k] && d.extra[k][1]);
      if (!key) return Promise.resolve(false);
      return d.connect().then(function () { return d.press(key); });
    };
    d.close = function () { if (ptr) { var p = ptr; ptr = null; p.close(); } if (main) { var s = main; main = null; s.close(); } d.set('idle'); };
    d.info = function () { return Promise.resolve(null); };
    return d;
  }

  /* ---------------- Roku (also TCL, Hisense, Sharp… Roku TVs) ---------------- */
  var ROKU = {
    power: 'Power', vol_up: 'VolumeUp', vol_dn: 'VolumeDown', mute: 'VolumeMute', ch_up: 'ChannelUp', ch_dn: 'ChannelDown', input: 'InputTuner',
    up: 'Up', down: 'Down', left: 'Left', right: 'Right', ok: 'Select', back: 'Back', home: 'Home', info: 'Info', playpause: 'Play',
    ff: 'Fwd', rew: 'Rev', last: 'InstantReplay'
  };
  function roku(net, save) {
    var d = base(net, save);
    d.map = ROKU;
    d.extra = { netflix: ['Netflix', 'launch/12'], youtube: ['YouTube', 'launch/837'], search: ['Search', 'Search'], hdmi1: ['HDMI 1', 'InputHDMI1'], hdmi2: ['HDMI 2', 'InputHDMI2'] };
    d.connect = function () {
      if (d.state === 'ready') return Promise.resolve();
      if (d.pending) return d.pending;
      d.set('connecting');
      d.pending = d.info().then(function (i) {
        d.pending = null;
        if (!i) { d.set('off'); throw new Error('off'); }
        d.set('ready');
      });
      return d.pending;
    };
    d.press = function (key) {
      var path = /^launch\//.test(key) ? key : 'keypress/' + key;
      return http('POST', 'http://' + net.ip + ':8060/' + path).then(function (r) {
        if (r.status >= 200 && r.status < 300) return true;
        if (r.status === 0) d.set('off');
        return false;
      });
    };
    d.send = function (k) {
      var key = ROKU[k] || (d.extra[k] && d.extra[k][1]);
      if (!key) return Promise.resolve(false);
      return d.press(key);
    };
    d.close = function () { d.set('idle'); };
    d.info = function () {
      return http('GET', 'http://' + net.ip + ':8060/query/device-info').then(function (r) {
        if (r.status !== 200) return null;
        function tag(t) { var m = new RegExp('<' + t + '>([^<]*)</' + t + '>').exec(r.body); return m ? m[1] : ''; }
        var mac = tag('wifi-mac') || tag('ethernet-mac');
        if (mac && mac !== net.mac) { net.mac = mac; d.save(); }
        return { name: tag('friendly-device-name') || tag('user-device-name'), model: tag('model-name'), mac: mac, vendor: tag('vendor-name') };
      });
    };
    return d;
  }

  var TYPES = { samsung: samsung, lg: lg, roku: roku };
  var cache = {};
  window.TVNET = {
    types: { samsung: 'Samsung', lg: 'LG', roku: 'Roku' },
    /* one live driver per saved remote */
    get: function (r, save) {
      var d = cache[r.id];
      if (d && d.net === r.net && d.kind === r.net.type) return d;
      if (d) d.close();
      d = TYPES[r.net.type](r.net, save);
      d.kind = r.net.type;
      cache[r.id] = d;
      return d;
    },
    drop: function (id) { if (cache[id]) { cache[id].close(); delete cache[id]; } },
    /* the keys this kind of TV offers: canonical names, then extras [id, label] */
    keys: function (type) { var d = TYPES[type]({ ip: '0.0.0.0' }); return { map: d.map, extra: d.extra }; },
    wake: function (mac) { if (mac && A && A.wol) try { A.wol(mac); return true; } catch (e) {} return false; },
    /* asks a TV at this address what it is */
    probe: function (type, ip) { return TYPES[type]({ ip: ip }).info(); },
    available: function () { return !!(A && A.wsOpen); }
  };
})();
