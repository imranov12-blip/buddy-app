// Buddy service worker
// · network-first for the app's own files (updates arrive immediately, app still opens offline)
// · push notifications for messages, Ping and calls when the app is closed or in the background
const CACHE = 'buddy-v1.0.61';
const CORE = ['./', './index.html', './manifest.webmanifest', './icon-192.png', './icon-512.png', './notif-icon.png', './badge.png'];
self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(CORE.map(u => new Request(u, { cache: 'reload' })))).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE && k !== 'buddy-vid').map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
// videos saved on the phone, served with byte ranges (iPhone will not play them from blob: links)
async function serveVid(req) {
  const c = await caches.open('buddy-vid');
  const hit = await c.match(req.url);
  if (!hit) return new Response('', { status: 404 });
  const blob = await hit.blob();
  const type = hit.headers.get('Content-Type') || 'video/mp4';
  const size = blob.size;
  const m = /bytes=(\d*)-(\d*)/.exec(req.headers.get('Range') || '');
  if (!m) return new Response(blob, { status: 200, headers: { 'Content-Type': type, 'Content-Length': String(size), 'Accept-Ranges': 'bytes' } });
  let start = m[1] === '' ? Math.max(0, size - Number(m[2] || 0)) : Number(m[1]);
  let end = m[1] !== '' && m[2] !== '' ? Math.min(Number(m[2]), size - 1) : size - 1;
  if (start >= size || start > end) return new Response('', { status: 416, headers: { 'Content-Range': `bytes */${size}` } });
  return new Response(blob.slice(start, end + 1, type), { status: 206, headers: {
    'Content-Type': type, 'Content-Length': String(end - start + 1), 'Content-Range': `bytes ${start}-${end}/${size}`, 'Accept-Ranges': 'bytes' } });
}
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method === 'GET' && req.url.includes('/__vid/')) { e.respondWith(serveVid(req)); return; }
  if (req.method !== 'GET' || new URL(req.url).origin !== location.origin) return;
  if (req.url.includes('/android/')) return; // Android app file and its version: always straight from the site
  if (req.url.includes('version.json') || /[?&](v|t)=\d{10,}/.test(req.url)) return; // update checks: straight from the site, never stored
  // ask the site every time (cache: 'no-cache'): the site lets phones keep a file for 10 minutes, which made a new version arrive late;
  // an unchanged file still comes back as a tiny 'not modified' answer
  e.respondWith(
    fetch(req, { cache: 'no-cache' }).then(res => {
      if (res.ok) { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
      return res;
    }).catch(() => caches.match(req).then(r => r || caches.match('./index.html')))
  );
});

const IOS = /iphone|ipad|ipod/i.test(self.navigator.userAgent || '');
const VIB = { def: [200, 80, 200], short: [90], long: [400, 120, 400, 120, 600], off: [] };
self.addEventListener('push', e => {
  let d = {};
  try { d = e.data ? e.data.json() : {}; } catch (x) { d = { title: 'Buddy', body: e.data && e.data.text() }; }
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const focused = wins.some(w => w.visibilityState === 'visible' && w.focused);
    // the open app already shows it; iPhone requires every push to show a notification
    // wake any open copy of the app so it fetches the new message at once
    wins.forEach(w => { try { w.postMessage({ buddyPush: d }); } catch (x) {} });
    if (focused && !IOS && d.kind !== 'call' && d.kind !== 'test') return;
    const urgent = d.kind === 'ping' || d.kind === 'call';
    const tag = d.kind === 'call' ? 'call-' + (d.call || '') : (d.chat || 'buddy');
    // like WhatsApp: one notification per chat. New messages are added to it (newest first, up to 6 lines),
    // the title shows the chat and how many messages are waiting, and the picture is the sender's or the group's photo.
    let lines = [String(d.body || '')], n = 1;
    if (d.kind !== 'call') {
      try {
        const old = (await self.registration.getNotifications({ tag }))[0];
        const od = old && old.data;
        if (od && od.lines && Date.now() - (od.ts || 0) < 6 * 3600e3) { lines = lines.concat(od.lines).slice(0, 6); n = (od.n || 1) + 1; }
      } catch (x) {}
    }
    const count = n === 2 ? ' (رسالتان)' : n > 2 && n <= 10 ? ` (${n} رسائل)` : n > 10 ? ` (${n} رسالة)` : '';
    const opts = {
      body: lines.join('\n'),
      icon: d.icon || 'notif-icon.png',
      badge: 'badge.png',
      timestamp: d.ts || Date.now(),
      dir: 'auto',
      lang: 'ar',
      tag,
      renotify: true,
      requireInteraction: urgent,
      // a button makes Android show the expand arrow (like WhatsApp), so the whole text can be opened or folded
      actions: d.kind === 'call' ? [] : [{ action: 'reply', title: '↩️ رد' }],
      // the user's own choices from Buddy's notification settings: vibration pattern, and silent (no sound, no vibration) for quiet hours or sound off
      vibrate: (VIB[d.vib] || (d.kind === 'ping' ? [400, 120, 400, 120, 700] : d.kind === 'call' ? [800, 300, 800, 300, 800] : [200, 80, 200])),
      silent: !!d.silent,
      data: { ...d, lines, n, ts: Date.now() },
    };
    // a silent notification may not carry a vibration pattern (the browser refuses it)
    if (opts.silent) delete opts.vibrate;
    await self.registration.showNotification((d.title || 'Buddy') + count, opts);
    // number on the app icon, where the phone supports it: messages waiting in Buddy's notifications
    if (d.badge !== false && d.kind !== 'call' && d.kind !== 'test' && self.navigator.setAppBadge) {
      try { const all = await self.registration.getNotifications(); const t = all.reduce((a, x) => a + ((x.data && x.data.kind !== 'call' && x.data.kind !== 'test' && x.data.n) || 0), 0); if (t) await self.navigator.setAppBadge(t); } catch (x) {}
    }
  })());
});

// the push service replaced our subscription: make a new one at once; the app saves it to the server next time it opens
self.addEventListener('pushsubscriptionchange', e => {
  const key = e.oldSubscription && e.oldSubscription.options && e.oldSubscription.options.applicationServerKey;
  if (!key) return;
  e.waitUntil(self.registration.pushManager.subscribe({ userVisibleOnly: true, applicationServerKey: key }).catch(() => {}));
});

self.addEventListener('notificationclick', e => {
  e.notification.close();
  const d = e.notification.data || {};
  const reply = e.action === 'reply';
  const hash = d.chat ? (reply ? '#reply=' : '#chat=') + encodeURIComponent(d.chat) : d.kind === 'call' && d.from ? '#call=' + encodeURIComponent(d.from) : '';
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const w of wins) {
      if ('focus' in w) { w.postMessage({ buddyOpen: { ...d, reply } }); return w.focus(); }
    }
    return self.clients.openWindow('./' + hash);
  })());
});
