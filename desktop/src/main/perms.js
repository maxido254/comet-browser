'use strict';
// What a site is allowed to do (camera, microphone, location, notifications, clipboard).
// Choices are remembered per site, per profile: { 'https://site.com': { camera: 'allow', geolocation: 'block' } }.
// A missing entry means "ask me".

const LABELS = { camera: 'Camera', microphone: 'Microphone', geolocation: 'Location', notifications: 'Notifications', 'clipboard-read': 'Clipboard' };
const ASKS = { camera: 'use your camera', microphone: 'use your microphone', geolocation: 'see your location', notifications: 'show notifications', 'clipboard-read': 'see text you copied' };
const ALWAYS = new Set(['fullscreen', 'pointerLock', 'clipboard-sanitized-write']);

// Electron names ("media", "geolocation"...) become ours. For "media" the details say camera, microphone or both.
function namesFor(perm, details) {
  if (perm === 'media') {
    const t = (details && (details.mediaTypes || (details.mediaType ? [details.mediaType] : []))) || [];
    const out = [];
    if (t.includes('video')) out.push('camera');
    if (t.includes('audio')) out.push('microphone');
    return out.length ? out : ['camera', 'microphone'];
  }
  return LABELS[perm] ? [perm] : null;
}

const get = (map, origin, name) => ((map && map[origin]) || {})[name] || 'ask';
function set(map, origin, name, state) {
  if (!origin || !LABELS[name]) return;
  if (state === 'allow' || state === 'block') { (map[origin] = map[origin] || {})[name] = state; return; }
  if (map[origin]) { delete map[origin][name]; if (!Object.keys(map[origin]).length) delete map[origin]; }
}
function reset(map, origin) { delete map[origin]; }
// Every remembered choice: [{origin, name, label, state}]
function list(map) {
  const out = [];
  for (const origin of Object.keys(map || {})) for (const name of Object.keys(map[origin])) if (LABELS[name]) out.push({ origin, name, label: LABELS[name], state: map[origin][name] });
  return out;
}
// "block" wins; "allow" needs every one of the names to be allowed; otherwise ask.
function decide(map, origin, names) {
  const s = names.map((n) => get(map, origin, n));
  if (s.includes('block')) return 'block';
  if (s.every((x) => x === 'allow')) return 'allow';
  return 'ask';
}
const question = (names) => {
  if (names.includes('camera') && names.includes('microphone')) return 'use your camera and microphone';
  return names.map((n) => ASKS[n]).join(' and ');
};

module.exports = { LABELS, ASKS, ALWAYS, namesFor, get, set, reset, list, decide, question };
