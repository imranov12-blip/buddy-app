// Buddy service worker
// · the app opens at once from the phone's saved copy, and the newest copy is fetched quietly for the next start
// · stickers and animated profile pictures are separate files, kept on the phone once downloaded
// · push notifications for messages, Ping and calls when the app is closed or in the background
const CACHE = 'buddy-v1.0.241';
const STK_CACHE = 'buddy-stk';
const CORE = ['./', './index.html', './manifest.webmanifest', './icon-192.png', './icon-512.png', './notif-icon.png', './badge.png', './login-bg.webp'];
const STK = ["stk/g1.webp", "stk/g2.webp", "stk/g3.webp", "stk/g4.webp", "stk/g5.webp", "stk/g6.webp", "stk/g7.webp", "stk/g8.webp", "stk/g9.webp", "stk/g10.webp", "stk/g11.webp", "stk/g12.webp", "stk/g13.webp", "stk/g14.webp", "stk/g15.webp", "stk/g16.webp", "stk/a1.webp", "stk/a2.webp", "stk/a3.webp", "stk/a4.webp", "stk/a5.webp", "stk/a6.webp", "stk/a7.webp", "stk/a8.webp"];
self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(CORE.map(u => new Request(u, { cache: 'reload' }))))
    .then(() => caches.open(STK_CACHE).then(c => Promise.all(STK.map(u => c.match(u).then(h => h || c.add(u).catch(() => {}))))))
    .then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE && k !== 'buddy-vid' && k !== STK_CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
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
  const url = new URL(req.url);
  // stickers, animated profile pictures and the RNNoise call files never change under the same name: the phone's copy first
  if (url.pathname.includes('/stk/') || url.pathname.includes('/vendor/rnnoise-') || url.pathname.includes('/ar/1/')) {
    e.respondWith(caches.open(STK_CACHE).then(c => c.match(req).then(hit => hit || fetch(req).then(res => { if (res.ok) c.put(req, res.clone()); return res; }))));
    return;
  }
  // the app itself: open at once from the saved copy, and fetch the newest copy in the background for the next start
  const appUrl = new URL('./index.html', self.registration.scope).href;
  const home = new URL(self.registration.scope).pathname;
  const isApp = url.pathname === home || url.pathname === home + 'index.html';
  if (isApp) {
    const fresh = fetch(appUrl, { cache: 'no-cache' }).then(res => {
      if (!res.ok) return res;
      const copy = res.clone();
      return caches.open(CACHE).then(c => c.put(appUrl, copy)).then(() => res, () => res);
    });
    e.waitUntil(fresh.catch(() => {}));
    e.respondWith(caches.open(CACHE).then(c => c.match(appUrl)).then(hit => hit || caches.match(appUrl)).then(hit => hit || fresh)
      .catch(() => caches.match(appUrl)));
    return;
  }
  // other files of the app: the site first (a tiny 'not modified' answer when unchanged), the saved copy when offline
  e.respondWith(
    fetch(req, { cache: 'no-cache' }).then(res => {
      if (res.ok) { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
      return res;
    }).catch(() => caches.match(req).then(r => r || caches.match('./index.html')))
  );
});

const IOS = /iphone|ipad|ipod/i.test(self.navigator.userAgent || '');
const VIB = { def: [200, 80, 200], short: [90], long: [400, 120, 400, 120, 600], off: [] };
// public project address and public (anon) key, the same ones the app page uses
const SB_URL = 'https://vrbdtccuggxenctsowwg.supabase.co', SB_KEY = 'eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9.eyJpc3MiOiJzdXBhYmFzZSIsInJlZiI6InZyYmR0Y2N1Z2d4ZW5jdHNvd3dnIiwicm9sZSI6ImFub24iLCJpYXQiOjE3OTY4NDIyMzMsImV4cCI6MjExMjQxODIzM30.LG6IKVM8CoXvb0m-cOBgxl7MY6ixOyqtq6CKP_3I_yI';
self.addEventListener('push', e => {
  let d = {};
  try { d = e.data ? e.data.json() : {}; } catch (x) { d = { title: 'Buddy', body: e.data && e.data.text() }; }
  // the message reached this phone: mark it delivered at once, so the sender sees the grey Buddy receipt even while the app is closed
  if (d && d.id && (d.kind === 'message' || d.kind === 'ping')) e.waitUntil((async () => {
    try {
      const s = await self.registration.pushManager.getSubscription();
      if (s) await fetch(SB_URL + '/rest/v1/rpc/push_delivered', { method: 'POST', headers: { apikey: SB_KEY, Authorization: 'Bearer ' + SB_KEY, 'Content-Type': 'application/json' }, body: JSON.stringify({ p_endpoint: s.endpoint, p_ids: [String(d.id)] }) });
    } catch (x) {}
  })());
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const focused = wins.some(w => w.visibilityState === 'visible' && w.focused);
    // the open app already shows it; iPhone requires every push to show a notification
    // wake any open copy of the app so it fetches the new message at once
    wins.forEach(w => { try { w.postMessage({ buddyPush: d }); } catch (x) {} });
    // 1.0.99: an open app shows the incoming call screen itself from this push, so no notification on top of it
    if (focused && !IOS && d.kind !== 'test') return;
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
  const hash = d.chat ? (reply ? '#reply=' : '#chat=') + encodeURIComponent(d.chat) : d.kind === 'call' && d.from ? '#call=' + [d.from, d.call || '', d.ts || Date.now(), /فيديو|🎥/.test(String(d.body || '')) ? 1 : 0].map(x => encodeURIComponent(String(x))).join('~') : '';
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const w of wins) {
      if ('focus' in w) { w.postMessage({ buddyOpen: { ...d, reply } }); return w.focus(); }
    }
    return self.clients.openWindow('./' + hash);
  })());
});
