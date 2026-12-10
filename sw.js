// Buddy service worker
// · network-first for the app's own files (updates arrive immediately, app still opens offline)
// · push notifications for messages, Ping and calls when the app is closed or in the background
const CACHE = 'buddy-v1.0.36';
const CORE = ['./', './index.html', './manifest.webmanifest', './icon-192.png', './icon-512.png', './notif-icon.png', './badge.png'];
self.addEventListener('install', e => {
  e.waitUntil(caches.open(CACHE).then(c => c.addAll(CORE)).then(() => self.skipWaiting()));
});
self.addEventListener('activate', e => {
  e.waitUntil(caches.keys().then(ks => Promise.all(ks.filter(k => k !== CACHE).map(k => caches.delete(k)))).then(() => self.clients.claim()));
});
self.addEventListener('fetch', e => {
  const req = e.request;
  if (req.method !== 'GET' || new URL(req.url).origin !== location.origin) return;
  e.respondWith(
    fetch(req).then(res => {
      if (res.ok) { const copy = res.clone(); caches.open(CACHE).then(c => c.put(req, copy)); }
      return res;
    }).catch(() => caches.match(req).then(r => r || caches.match('./index.html')))
  );
});

const IOS = /iphone|ipad|ipod/i.test(self.navigator.userAgent || '');
self.addEventListener('push', e => {
  let d = {};
  try { d = e.data ? e.data.json() : {}; } catch (x) { d = { title: 'Buddy', body: e.data && e.data.text() }; }
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    const focused = wins.some(w => w.visibilityState === 'visible' && w.focused);
    // the open app already shows it; iPhone requires every push to show a notification
    // wake any open copy of the app so it fetches the new message at once
    wins.forEach(w => { try { w.postMessage({ buddyPush: d }); } catch (x) {} });
    if (focused && !IOS && d.kind !== 'call') return;
    const urgent = d.kind === 'ping' || d.kind === 'call';
    await self.registration.showNotification(d.title || 'Buddy', {
      body: d.body || '',
      icon: 'notif-icon.png',
      badge: 'badge.png',
      tag: d.kind === 'call' ? 'call-' + (d.call || '') : (d.chat || 'buddy'),
      renotify: true,
      requireInteraction: urgent,
      vibrate: d.kind === 'ping' ? [400, 120, 400, 120, 700] : d.kind === 'call' ? [800, 300, 800, 300, 800] : [200, 80, 200],
      silent: false,
      data: d,
    });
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
  const hash = d.chat ? '#chat=' + encodeURIComponent(d.chat) : d.kind === 'call' && d.from ? '#call=' + encodeURIComponent(d.from) : '';
  e.waitUntil((async () => {
    const wins = await self.clients.matchAll({ type: 'window', includeUncontrolled: true });
    for (const w of wins) {
      if ('focus' in w) { w.postMessage({ buddyOpen: d }); return w.focus(); }
    }
    return self.clients.openWindow('./' + hash);
  })());
});
