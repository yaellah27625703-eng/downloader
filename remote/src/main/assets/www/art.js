/* Vadila Remote — colourful device illustrations (original artwork, 64×64). */
var ART = (function () {
  'use strict';
  var C = {
    tv: ['#5B9BFF', '#2756D6'], ac: ['#3ED3F0', '#0A8FB5'], rcv: ['#FFA45C', '#E4571B'], box: ['#B39BFF', '#7046E8'],
    fan: ['#3FDDA4', '#0B9A6A'], proj: ['#8E97FF', '#4B47DD'], sound: ['#FF7EBE', '#D42A7E'], amp: ['#FFCB47', '#DB8A06'],
    disc: ['#FF7B7B', '#D7303B'], light: ['#FFE15C', '#E9A800'], heat: ['#FF9A4D', '#E2372C'], air: ['#7FD8FF', '#1588CF'],
    cam: ['#A4B3C8', '#4F5F78'], car: ['#3FE0C9', '#0B9488'], game: ['#EE86FF', '#A324C2'], misc: ['#8796AE', '#3C4A61'],
    db: ['#9C8CFF', '#5A45E2'], file: ['#6FC8FF', '#3570E8'], remote: ['#9C8CFF', '#5A45E2']
  };
  var D = {
    tv: '<rect x="9" y="14" width="46" height="31" rx="4.5" fill="#fff"/><rect x="12.5" y="17.5" width="39" height="24" rx="2" fill="#16203a"/>' +
      '<path d="M12.5 17.5h39v8L12.5 37z" fill="#fff" opacity=".13"/><circle cx="32" cy="43.3" r=".9" fill="#94a3b8"/>' +
      '<path d="M28 45h8l1.5 4h-11z" fill="#dbe6ff"/><rect x="20" y="48.5" width="24" height="3.2" rx="1.6" fill="#fff"/>',
    ac: '<rect x="7" y="14" width="50" height="22" rx="6.5" fill="#fff"/><rect x="7" y="29" width="50" height="7" rx="3.5" fill="#d5f3fb"/>' +
      '<rect x="12" y="19.5" width="15" height="2.6" rx="1.3" fill="#c3e9f4"/><circle cx="49" cy="21" r="1.7" fill="#22c55e"/>' +
      '<path d="M18.5 41c0 4.2-3 5.4-3 9.5M32 41v10M45.5 41c0 4.2 3 5.4 3 9.5" stroke="#fff" stroke-width="2.8" stroke-linecap="round" fill="none"/>',
    rcv: '<path d="M16.5 30.5c-3.5-8.6.4-17.8 8.6-21.8l12 20.6c-7.4 4.3-17 5.3-20.6 1.2z" fill="#fff"/>' +
      '<path d="M26.5 20.5l9.5-5.5" stroke="#fff" stroke-width="2.2" stroke-linecap="round"/><circle cx="37.3" cy="14.3" r="2.6" fill="#fff"/>' +
      '<path d="M44 12a6 6 0 0 1 3.5 5.5M47.5 8.5a11 11 0 0 1 5.5 9" stroke="#fff" stroke-width="2.2" stroke-linecap="round" fill="none" opacity=".8"/>' +
      '<rect x="23" y="31" width="3.2" height="7" fill="#ffe1cf"/><rect x="9" y="38" width="46" height="14" rx="3.5" fill="#fff"/>' +
      '<rect x="13.5" y="42.5" width="15" height="5" rx="1.2" fill="#1f2937"/><path d="M16 45h2M19.5 45h2M23 45h2" stroke="#4ade80" stroke-width="1.6" stroke-linecap="round"/>' +
      '<circle cx="45" cy="45" r="2.2" fill="#f97316"/><circle cx="50" cy="45" r="1.4" fill="#fdba74"/>',
    box: '<path d="M10 30l20-7 20 7-20 7z" fill="#efe9ff"/><path d="M10 30v9l20 7v-9z" fill="#fff"/><path d="M50 30v9l-20 7v-9z" fill="#ddd2ff"/>' +
      '<circle cx="16" cy="37.5" r="1.4" fill="#22c55e"/>' +
      '<rect x="45" y="12" width="11" height="34" rx="5.5" fill="#fff"/><circle cx="50.5" cy="19.5" r="3" fill="#7046e8"/><circle cx="50.5" cy="28" r="1.4" fill="#b39bff"/><circle cx="50.5" cy="33" r="1.4" fill="#b39bff"/><circle cx="50.5" cy="38" r="1.4" fill="#b39bff"/>',
    fan: '<circle cx="31" cy="25" r="16.5" fill="#fff" opacity=".22"/><circle cx="31" cy="25" r="16.5" fill="none" stroke="#fff" stroke-width="2.6"/>' +
      '<g fill="#fff"><ellipse cx="31" cy="16.5" rx="5" ry="8.5"/><ellipse cx="31" cy="16.5" rx="5" ry="8.5" transform="rotate(120 31 25)"/><ellipse cx="31" cy="16.5" rx="5" ry="8.5" transform="rotate(240 31 25)"/></g>' +
      '<circle cx="31" cy="25" r="3.4" fill="#0b9a6a"/><circle cx="31" cy="25" r="1.3" fill="#a7f3d0"/>' +
      '<rect x="29.5" y="41.5" width="3" height="8" fill="#fff"/><ellipse cx="31" cy="51" rx="11.5" ry="3.3" fill="#fff"/>',
    proj: '<path d="M52 31l8-9v28l-8-9z" fill="#fff" opacity=".35"/><rect x="6" y="26" width="47" height="20" rx="6" fill="#fff"/>' +
      '<circle cx="41" cy="36" r="7.3" fill="#1e1b4b"/><circle cx="41" cy="36" r="4.3" fill="#8e97ff"/><circle cx="39.5" cy="34.5" r="1.4" fill="#fff"/>' +
      '<rect x="12" y="31" width="15" height="2.2" rx="1.1" fill="#d7dbff"/><rect x="12" y="35" width="15" height="2.2" rx="1.1" fill="#d7dbff"/><rect x="12" y="39" width="10" height="2.2" rx="1.1" fill="#d7dbff"/>' +
      '<rect x="11" y="46" width="5" height="3" rx="1" fill="#fff"/><rect x="43" y="46" width="5" height="3" rx="1" fill="#fff"/>',
    sound: '<rect x="18" y="8" width="28" height="48" rx="6.5" fill="#fff"/><circle cx="32" cy="20.5" r="5.5" fill="#7a1747"/><circle cx="32" cy="20.5" r="2.3" fill="#ff7ebe"/>' +
      '<circle cx="32" cy="39.5" r="10" fill="#7a1747"/><circle cx="32" cy="39.5" r="5.3" fill="#d42a7e"/><circle cx="32" cy="39.5" r="1.8" fill="#ffd1e6"/>' +
      '<path d="M8 30a8 8 0 0 0 0 10M11.5 32.5a4 4 0 0 0 0 5M56 30a8 8 0 0 1 0 10M52.5 32.5a4 4 0 0 1 0 5" stroke="#fff" stroke-width="2" stroke-linecap="round" fill="none" opacity=".75"/>',
    amp: '<rect x="6" y="21" width="52" height="24" rx="4.5" fill="#fff"/><rect x="11" y="26" width="22" height="9.5" rx="1.8" fill="#1c1917"/>' +
      '<path d="M14.5 33v-3M18 33v-5M21.5 33v-2M25 33v-4.5M28.5 33v-3" stroke="#4ade80" stroke-width="1.8" stroke-linecap="round"/>' +
      '<circle cx="46" cy="33" r="7.3" fill="#7c2d12"/><circle cx="46" cy="33" r="5" fill="#ffcb47"/><path d="M46 28.6v3.6" stroke="#7c2d12" stroke-width="1.8" stroke-linecap="round"/>' +
      '<circle cx="13" cy="40.5" r="1.6" fill="#db8a06"/><circle cx="18" cy="40.5" r="1.6" fill="#fcd34d"/><circle cx="23" cy="40.5" r="1.6" fill="#fcd34d"/>' +
      '<rect x="10" y="45" width="6" height="3" rx="1" fill="#fff"/><rect x="48" y="45" width="6" height="3" rx="1" fill="#fff"/>',
    disc: '<defs><linearGradient id="dsk" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#e0e7ff"/><stop offset=".5" stop-color="#fbcfe8"/><stop offset="1" stop-color="#fef3c7"/></linearGradient></defs>' +
      '<circle cx="32" cy="23" r="14" fill="url(#dsk)"/><circle cx="32" cy="23" r="14" fill="none" stroke="#fff" stroke-width="1.5"/><circle cx="32" cy="23" r="4.5" fill="#d7303b"/><circle cx="32" cy="23" r="1.8" fill="#fff"/>' +
      '<path d="M24 14.5a11 11 0 0 1 9-3.4" stroke="#fff" stroke-width="2" stroke-linecap="round" fill="none"/>' +
      '<rect x="7" y="38" width="50" height="14" rx="3.5" fill="#fff"/><rect x="12" y="43.5" width="22" height="3" rx="1.5" fill="#ffd3d3"/><circle cx="47" cy="45" r="2.2" fill="#d7303b"/><circle cx="52" cy="45" r="1.4" fill="#ffb4b4"/>',
    light: '<circle cx="32" cy="27" r="19" fill="#fff" opacity=".22"/>' +
      '<path d="M32 10.5a13.5 13.5 0 0 0-8.3 24.1c1.6 1.3 2.6 3.1 2.6 5.2V41h11.4v-1.2c0-2.1 1-3.9 2.6-5.2A13.5 13.5 0 0 0 32 10.5z" fill="#fff"/>' +
      '<path d="M27.5 33.5l2.3-6.5 2.2 4.2 2.2-4.2 2.3 6.5" stroke="#e9a800" stroke-width="1.9" fill="none" stroke-linecap="round" stroke-linejoin="round"/>' +
      '<rect x="26.3" y="42.3" width="11.4" height="3" rx="1.3" fill="#fff6c2"/><rect x="27.3" y="46.3" width="9.4" height="3" rx="1.3" fill="#fff6c2"/><rect x="29.5" y="50.3" width="5" height="2.6" rx="1.3" fill="#fff6c2"/>' +
      '<path d="M9 26h4M51 26h4M14 12l3 3M50 12l-3 3" stroke="#fff" stroke-width="2.4" stroke-linecap="round"/>',
    heat: '<path d="M32 8c2.2 8.5 13.5 12.5 13.5 26a13.5 13.5 0 0 1-27 0c0-6.3 3.1-10.6 6.4-13.6 0 5.2 2.4 8.4 5.1 8.4-1.1-7.3-1.9-13.3 2-20.8z" fill="#fff"/>' +
      '<path d="M32.4 30.5c1.7 3.2 6.3 4.7 6.3 9.4a6.6 6.6 0 0 1-13.2 0c0-3.3 2-5.4 3.7-6.6.2 2.7 1.3 3.8 2.7 3.8-.6-3-.9-4.7.5-6.6z" fill="#ff7a3d"/>' +
      '<rect x="14" y="51" width="36" height="4" rx="2" fill="#fff" opacity=".85"/>',
    air: '<rect x="19" y="9" width="27" height="46" rx="9" fill="#fff"/><circle cx="32.5" cy="20" r="5" fill="#1588cf"/><circle cx="32.5" cy="20" r="2.2" fill="#a8e4ff"/>' +
      '<path d="M26 30h13M26 35h13M26 40h13M26 45h13" stroke="#c5ebff" stroke-width="2.2" stroke-linecap="round"/>' +
      '<path d="M5 22h8a3 3 0 1 0-3-3M5 29h10M52 36h7M50 43h6a2.5 2.5 0 1 1-2.5 2.5" stroke="#fff" stroke-width="2.2" stroke-linecap="round" fill="none" opacity=".8"/>',
    cam: '<path d="M22 21l3.5-6h13l3.5 6z" fill="#fff"/><rect x="7" y="20" width="50" height="31" rx="6.5" fill="#fff"/>' +
      '<circle cx="32" cy="35.5" r="10.5" fill="#1e293b"/><circle cx="32" cy="35.5" r="6.5" fill="#4f5f78"/><circle cx="32" cy="35.5" r="3" fill="#0f172a"/><circle cx="29.3" cy="32.8" r="2" fill="#fff" opacity=".85"/>' +
      '<rect x="46" y="24.5" width="6.5" height="3.6" rx="1.2" fill="#cbd5e1"/><circle cx="13.5" cy="26" r="1.7" fill="#ef4444"/>',
    car: '<path d="M10 34l5.2-12.4c.9-2.2 2.6-3.6 4.9-3.6h23.8c2.3 0 4 1.4 4.9 3.6L54 34v12a2 2 0 0 1-2 2h-5a2 2 0 0 1-2-2v-2H19v2a2 2 0 0 1-2 2h-5a2 2 0 0 1-2-2z" fill="#fff"/>' +
      '<path d="M17.5 32l3.4-8.4c.4-1 1.2-1.6 2.3-1.6h17.6c1.1 0 1.9.6 2.3 1.6l3.4 8.4z" fill="#a3f3e6"/><path d="M22 31l4-7h5l-5 7z" fill="#fff" opacity=".6"/>' +
      '<circle cx="18" cy="39" r="3.2" fill="#ffd84d"/><circle cx="46" cy="39" r="3.2" fill="#ffd84d"/><rect x="25" y="37.5" width="14" height="3.2" rx="1.6" fill="#c4f5ec"/>',
    game: '<path d="M20 21h24c7.5 0 11.3 6.3 12.3 14.5.8 7.2-1.4 12.5-5.4 12.5-3.2 0-5.2-3.2-7.2-6.4H20.3c-2 3.2-4 6.4-7.2 6.4-4 0-6.2-5.3-5.4-12.5C8.7 27.3 12.5 21 20 21z" fill="#fff"/>' +
      '<path d="M17 30.2h4.2V26h4.2v4.2h4.2v4.2h-4.2v4.2h-4.2v-4.2H17z" fill="#a324c2"/>' +
      '<circle cx="43.5" cy="28.5" r="2.5" fill="#22c55e"/><circle cx="48.5" cy="33.5" r="2.5" fill="#ef4444"/><circle cx="38.5" cy="33.5" r="2.5" fill="#3b82f6"/><circle cx="43.5" cy="38.5" r="2.5" fill="#eab308"/>',
    misc: '<rect x="11" y="11" width="18" height="18" rx="5.5" fill="#fff"/><rect x="35" y="11" width="18" height="18" rx="9" fill="#ffd166"/>' +
      '<rect x="11" y="35" width="18" height="18" rx="5.5" fill="#7ee0c0"/><rect x="35" y="35" width="18" height="18" rx="5.5" fill="#fff" opacity=".8"/>',
    db: '<ellipse cx="32" cy="15" rx="16.5" ry="6" fill="#fff"/>' +
      '<path d="M15.5 15v10c0 3.3 7.4 6 16.5 6s16.5-2.7 16.5-6V15c0 3.3-7.4 6-16.5 6S15.5 18.3 15.5 15z" fill="#efeaff"/>' +
      '<path d="M15.5 28v10c0 3.3 7.4 6 16.5 6s16.5-2.7 16.5-6V28c0 3.3-7.4 6-16.5 6S15.5 31.3 15.5 28z" fill="#ddd3ff"/>' +
      '<path d="M15.5 41v7c0 3.3 7.4 6 16.5 6s16.5-2.7 16.5-6v-7c0 3.3-7.4 6-16.5 6S15.5 44.3 15.5 41z" fill="#c8b9ff"/>' +
      '<circle cx="42" cy="27.5" r="1.6" fill="#5a45e2"/><circle cx="42" cy="40.5" r="1.6" fill="#5a45e2"/><circle cx="42" cy="51" r="1.6" fill="#5a45e2"/>',
    file: '<path d="M16 8h21l11 11v35a3 3 0 0 1-3 3H16a3 3 0 0 1-3-3V11a3 3 0 0 1 3-3z" fill="#fff"/><path d="M37 8v8a3 3 0 0 0 3 3h8z" fill="#cfe2ff"/>' +
      '<path d="M30.5 27v16M24 37l6.5 6.5L37 37" stroke="#3570e8" stroke-width="3" stroke-linecap="round" stroke-linejoin="round" fill="none"/><rect x="20" y="48" width="21" height="2.6" rx="1.3" fill="#cfe2ff"/>',
    remote: '<path d="M22 13a14 14 0 0 1 20 0M26.5 17.5a7.5 7.5 0 0 1 11 0" stroke="#fff" stroke-width="2.8" stroke-linecap="round" fill="none"/>' +
      '<rect x="21" y="22" width="22" height="36" rx="6" fill="#fff"/><circle cx="32" cy="29" r="3" fill="#ff5a5f"/>' +
      '<circle cx="32" cy="40" r="5.5" fill="#5a45e2"/><circle cx="32" cy="40" r="2.3" fill="#fff"/>' +
      '<rect x="25" y="49" width="3.5" height="3.5" rx="1" fill="#b4a8ff"/><rect x="30.25" y="49" width="3.5" height="3.5" rx="1" fill="#b4a8ff"/><rect x="35.5" y="49" width="3.5" height="3.5" rx="1" fill="#b4a8ff"/>'
  };
  function svg(key, size) {
    if (!D[key]) key = 'misc';
    var c = C[key], id = 'ab_' + key;
    return '<svg class="ill" viewBox="0 0 64 64" width="' + size + '" height="' + size + '" style="width:' + size + 'px;height:' + size + 'px" aria-hidden="true">' +
      '<defs><linearGradient id="' + id + '" x1="0" y1="0" x2=".9" y2="1"><stop offset="0" stop-color="' + c[0] + '"/><stop offset="1" stop-color="' + c[1] + '"/></linearGradient></defs>' +
      '<clipPath id="cp_' + key + '"><rect width="64" height="64" rx="18"/></clipPath>' +
      '<rect width="64" height="64" rx="18" fill="url(#' + id + ')"/><circle cx="56" cy="4" r="22" fill="#fff" opacity=".1" clip-path="url(#cp_' + key + ')"/>' + D[key] + '</svg>';
  }
  var AV = [['#5B9BFF', '#2756D6'], ['#3FDDA4', '#0B9A6A'], ['#FFA45C', '#E4571B'], ['#B39BFF', '#7046E8'], ['#FF7EBE', '#D42A7E'], ['#3ED3F0', '#0A8FB5'], ['#FFCB47', '#DB8A06'], ['#FF7B7B', '#D7303B']];
  /* round letter badge for a brand (no logos: trademarks belong to their owners) */
  function avatar(name, size) {
    var s = String(name || '?'), h = 0;
    for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) >>> 0;
    var c = AV[h % AV.length], L = s.replace(/[^A-Za-z0-9؀-ۿ]/g, '').charAt(0).toUpperCase() || '#';
    return '<span class="av" style="width:' + size + 'px;height:' + size + 'px;font-size:' + Math.round(size * 0.44) + 'px;background:linear-gradient(135deg,' + c[0] + ',' + c[1] + ')">' + L + '</span>';
  }
  return { svg: svg, avatar: avatar, keys: Object.keys(D) };
})();
