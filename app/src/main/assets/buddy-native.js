// Buddy native Android: connects the web app (unchanged) to the phone's own notifications, call screen and gallery.
(function () {
  if (window.__buddyNative) return; window.__buddyNative = 1;
  var B = window.BuddyAndroid; if (!B) return;
  document.documentElement.classList.add('buddy-native');
  // Buddy's banner at the top shows its whole text (up to 4 lines) instead of cutting it off after one line
  try {
    var st = document.createElement('style');
    st.textContent = 'html.buddy-native #toast span{white-space:normal;text-overflow:clip;display:-webkit-box;-webkit-line-clamp:4;-webkit-box-orient:vertical;line-height:1.45}';
    (document.head || document.documentElement).appendChild(st);
  } catch (e) { }
  function J(o) { try { return JSON.stringify(o) } catch (e) { return '{}' } }
  function hidden() { return document.visibilityState !== 'visible' }
  var PREVIEW = { image: '📷 صورة', video: '🎬 فيديو', audio: '🎤 رسالة صوتية', doc: '📄 مستند', sticker: '✨ ملصق', snap: '👻 سناب', poll: '📊 استطلاع', contact: '👤 جهة اتصال', location: '📍 موقع', reel: '🎞️ ريل', ping: '🔔 PING!!! يريد انتباهك', nudge: '🔔 ينبّهك على رسالة' };

  // 1. notifications the page shows itself (Ping, test notification) go to the phone's notifications
  try {
    if (window.ServiceWorkerRegistration) ServiceWorkerRegistration.prototype.showNotification = function (t, o) {
      o = o || {}; var d = o.data || {};
      B.notify(J({ title: t, body: o.body || '', kind: d.kind || (o.tag === 'ping' ? 'ping' : 'note'), chat: d.chat || '', tag: o.tag || '' }));
      return Promise.resolve();
    };
  } catch (e) { }

  // 2. new messages that arrive while Buddy is in the background
  function myId() { try { return me().id } catch (e) { return null } }
  function wrapCloud() {
    try {
      if (typeof CLOUD === 'undefined' || !CLOUD.onChange) return false;
      if (CLOUD.onChange.__bn) return true;
      var oc = CLOUD.onChange;
      var w = function (pl) {
        try {
          if (hidden() && pl && pl.eventType === 'INSERT' && pl.table === 'messages') {
            var r = pl.new || {};
            if (r.sender_id && r.sender_id !== myId() && r.type !== 'sys' && r.type !== 'call') {
              var c = null, t = 'Buddy';
              try { c = chatById(r.chat_id); if (c) t = chatName(c) || t } catch (e) { }
              if (!c || c.type !== 'channel') {
                var body = (r.type === 'text' || r.type === 'card') ? (r.body || '') : (PREVIEW[r.type] || 'رسالة جديدة');
                B.notify(J({ kind: (r.type === 'ping' || r.type === 'nudge') ? 'ping' : 'message', title: t, body: body, chat: r.chat_id, id: r.id }));
              }
            }
          }
        } catch (e) { }
        return oc.apply(this, arguments);
      };
      w.__bn = 1; CLOUD.onChange = w; return true;
    } catch (e) { return false }
  }
  var tries = 0; (function wc() { if (!wrapCloud() && ++tries < 60) setTimeout(wc, 500) })();

  // 3. calls: the phone's full-screen call screen when Buddy is in the background, and keeping the mic on during a call
  var lastId = null, lastState = null;
  function callName() { var e = document.getElementById('cName'); return (e && e.textContent) || 'Buddy' }
  function checkCall() {
    try {
      if (typeof CALL === 'undefined') return;
      var st = CALL.st, id = st ? String(st.id) : null, state = st ? st.state : null;
      if (id === lastId && state === lastState) return;
      if (st && state === 'incoming' && st.dir === 'in' && !st.bot)
        B.incomingCall(J({ id: id, name: callName(), video: st.kind === 'video', from: String(st.peer || ''), ts: Date.now() }));
      B.callState(!st ? 'none' : state === 'incoming' ? 'incoming' : (st.kind === 'video' ? 'active-video' : 'active-voice') + '|' + callName());
      lastId = id; lastState = state;
    } catch (e) { }
  }
  setInterval(checkCall, 700);
  try { if (typeof ring === 'function' && !ring.__bn) { var _r = ring; ring = function () { var x = _r.apply(this, arguments); setTimeout(checkCall, 0); return x }; ring.__bn = 1 } } catch (e) { }
  try { if (typeof endCall === 'function' && !endCall.__bn) { var _e = endCall; endCall = function () { var x = _e.apply(this, arguments); setTimeout(checkCall, 0); return x }; endCall.__bn = 1 } } catch (e) { }
  // the caller hung up before this phone answered (sent by the server as soon as the caller ends the call)
  window.__buddyNativeCallEnd = function (from) {
    try {
      var st = typeof CALL !== 'undefined' && CALL.st;
      if (st && st.state === 'incoming' && String(st.peer || '') === String(from)) endCall('missed', true);
    } catch (e) { }
  };
  // buttons on the phone's call screen
  window.__buddyNativeCall = function (act, id) {
    var n = 0;
    (function go() {
      try {
        var st = typeof CALL !== 'undefined' && CALL.st;
        if (st && st.state === 'incoming' && (!id || String(st.id) === String(id))) {
          if (act === 'answer') acceptCall(false); else endCall('declined');
          return;
        }
      } catch (e) { }
      if (act === 'answer' && ++n < 60) setTimeout(go, 500);
    })();
  };

  // 4. saving photos, videos and files straight to the phone's gallery / downloads
  function b64(buf) { var u = new Uint8Array(buf), s = '', k = 0x8000; for (var i = 0; i < u.length; i += k) s += String.fromCharCode.apply(null, u.subarray(i, i + k)); return btoa(s) }
  async function nativeSave(name, blob) {
    var t = B.saveStart(String(name || 'buddy'), blob.type || '');
    if (!t || t.indexOf('err') === 0) throw new Error(t);
    var CH = 393216;
    for (var i = 0; i < blob.size; i += CH) { var r = B.saveChunk(t, b64(await blob.slice(i, i + CH).arrayBuffer())); if (r !== 'ok') throw new Error(r) }
    var e = B.saveEnd(t); if (e !== 'ok') throw new Error(e);
  }
  window.BuddyNativeSave = nativeSave;
  function fail(e) { try { toastMsg('تعذّر الحفظ في الهاتف') } catch (x) { B.toast('تعذّر الحفظ في الهاتف') } }
  try { if (typeof saveFile === 'function' && !saveFile.__bn) { var sf = function (name, blob) { return nativeSave(name, blob).catch(fail) }; sf.__bn = 1; saveFile = sf } } catch (e) { }
  var ac = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    var h = this.href || '';
    if (this.hasAttribute('download') && /^(blob|data):/.test(h)) {
      var n = this.getAttribute('download') || 'buddy';
      fetch(h).then(function (r) { return r.blob() }).then(function (b) { return nativeSave(n, b) }).catch(fail);
      return;
    }
    return ac.apply(this, arguments);
  };

  // 5. Firebase: the web page's "notifications" switch, permission and test button work with the phone's own notifications,
  //    and Buddy's server is told where to send notifications for this phone (also when the app is closed).
  // 2.0.7: "fcm2" tells the server this app understands the call_end message (older apps would show it as an empty notification)
  // 2.0.19: "fcm3" also understands the "read" message (the chat was read on another device: its notification goes)
  var EP = 'https://native.buddy.invalid/fcm3/';
  function on() { try { return !!B.notificationsOn() } catch (e) { return false } }
  function lsGet(k) { try { return localStorage.getItem(k) } catch (e) { return null } }
  function lsSet(k, v) { try { localStorage.setItem(k, v) } catch (e) { } }
  try {
    if (!('Notification' in window)) {
      var N = function (title, o) {
        o = o || {}; var d = o.data || {};
        try { B.notify(J({ title: title, body: o.body || '', kind: d.kind || 'note', chat: d.chat || '', tag: o.tag || '' })) } catch (e) { }
      };
      Object.defineProperty(N, 'permission', { get: function () { return on() ? 'granted' : (lsGet('bn_notif_asked') ? 'denied' : 'default') } });
      N.requestPermission = function (cb) {
        return new Promise(function (res) {
          if (on()) { res('granted'); return }
          lsSet('bn_notif_asked', '1');
          // the app asks Android, or opens Buddy's notification page when Android no longer shows the question
          try { B.askNotifications() } catch (e) { }
          var n = 0, t = setInterval(function () {
            if (on() || ++n > 180) { clearInterval(t); var r = on() ? 'granted' : 'denied'; if (cb) try { cb(r) } catch (e) { } res(r) }
          }, 500);
        });
      };
      window.Notification = N;
    }
    if (!('PushManager' in window)) window.PushManager = function () { };
    // the web app's own push code asks the service worker for a push subscription; give it this phone's Firebase address instead
    var lastTap = 0; document.addEventListener('click', function () { lastTap = Date.now() }, true);
    if (window.ServiceWorkerRegistration) {
      var mkSub = function (tok) {
        var ep = EP + tok;
        return { endpoint: ep, options: { applicationServerKey: null }, expirationTime: null,
          toJSON: function () { return { endpoint: ep, keys: { p256dh: 'fcm', auth: 'fcm' } } },
          unsubscribe: function () { lsSet('bn_unsub', tok); return Promise.resolve(true) } };
      };
      var PM = {
        getSubscription: function () {
          var t = window.BuddyNativeFcm || (function () { try { return B.fcmToken() } catch (e) { return '' } })();
          return Promise.resolve(t && lsGet('bn_unsub') !== t ? mkSub(t) : null);
        },
        subscribe: function () {
          return token().then(function (t) {
            if (!t) { var fe = ''; try { fe = B.fcmError() } catch (e) { } why(Date.now() - lastTap < 20000, 'token', fe); throw new Error('no Firebase token ' + fe) }
            window.BuddyNativeFcm = t; lsSet('bn_unsub', ''); return mkSub(t);
          });
        },
        permissionState: function () { return Promise.resolve(on() ? 'granted' : 'denied') }
      };
      try { Object.defineProperty(ServiceWorkerRegistration.prototype, 'pushManager', { configurable: true, get: function () { return PM } }) } catch (e) { }
    }
    // the settings page's test checks that the phone showed the notification
    // (each look waits up to 3 seconds, so a test that takes a little longer to arrive still counts)
    if (window.ServiceWorkerRegistration) ServiceWorkerRegistration.prototype.getNotifications = function () {
      var since = Date.now() - 30000;
      return new Promise(function (res) {
        var n = 0; (function look() {
          var ok = false; try { ok = B.shownSince('test', since) } catch (e) { }
          if (ok) res([{ data: { kind: 'test' }, close: function () { } }]); else if (++n > 6) res([]); else setTimeout(look, 500);
        })();
      });
    };
  } catch (e) { }

  function token() {
    return new Promise(function (res) {
      var n = 0; (function look() {
        var t = window.BuddyNativeFcm || (function () { try { return B.fcmToken() } catch (e) { return '' } })();
        if (n === 0 && !t) try { B.fcmRetry() } catch (e) { }
        if (t || ++n > 30) res(t || ''); else setTimeout(look, 500);
      })();
    });
  }
  function why(ask, reason, detail) { if (ask) try { B.explainNotifications(reason, String(detail || '').slice(0, 160)) } catch (e) { } }
  var nativeSub = async function (ask) {
    try {
      if (!this.on || !this.sb) return 'unsupported';
      if (!on()) {
        if (!ask) { lsSet('buddy_push', '0'); return 'no' }
        var r = await Notification.requestPermission(); if (r !== 'granted') { why(ask, 'perm'); return 'denied' }
      }
      var tok = await token(); if (!tok) { var fe = ''; try { fe = B.fcmError() } catch (e) { } why(ask, 'token', fe); return 'err' }
      window.BuddyNativeFcm = tok;
      var ep = EP + tok, saved = lsGet('buddy_push_ep') === ep && lsGet('buddy_push') === '1';
      if (saved && !ask) {
        var h = await this.sb.rpc('has_push_subscription', { p_endpoint: ep });
        if (!h.error && h.data === true) return 'ok';
      }
      var v = ''; try { v = JSON.parse(B.info()).version || '' } catch (e) { }
      var s = await this.sb.rpc('save_push_subscription', { p_endpoint: ep, p_p256dh: 'fcm', p_auth: 'fcm', p_ua: 'BuddyNative ' + v });
      if (s.error || s.data === false) { why(ask, 'server', s.error ? (s.error.message || s.error.code) : 'false'); return 'err' }
      lsSet('buddy_push', '1'); lsSet('buddy_push_ep', ep);
      return 'ok';
    } catch (e) { why(ask, 'server', e && e.message); return 'err' }
  };
  var lastTok = null, lastTry = 0;
  function hookCloud() {
    try {
      if (typeof CLOUD === 'undefined' || !CLOUD.sb || !CLOUD.on) return;
      if (CLOUD.pushSub !== nativeSub) CLOUD.pushSub = nativeSub;
      var t = window.BuddyNativeFcm || B.fcmToken();
      // register this phone on its own once the user is signed in and Android allows notifications
      if (t && on() && (t !== lastTok || (lsGet('buddy_push') !== '1' && Date.now() - lastTry > 30000))) { lastTok = t; lastTry = Date.now(); CLOUD.pushSub(false) }
    } catch (e) { }
  }
  addEventListener('buddy-native-fcm', function () { lastTok = null; hookCloud() });
  setInterval(hookCloud, 5000); setTimeout(hookCloud, 1500);
})();
