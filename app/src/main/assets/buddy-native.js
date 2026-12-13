// Buddy native Android: connects the web app (unchanged) to the phone's own notifications, call screen and gallery.
(function () {
  if (window.__buddyNative) return; window.__buddyNative = 1;
  var B = window.BuddyAndroid; if (!B) return;
  document.documentElement.classList.add('buddy-native');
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

  // 5. Firebase: tell Buddy's server where to send notifications for this phone (also when the app is closed)
  var savedFor = null;
  function saveToken() {
    try {
      var tok = window.BuddyNativeFcm || B.fcmToken(); if (!tok) return;
      window.BuddyNativeFcm = tok;
      if (typeof CLOUD === 'undefined' || !CLOUD.on || !CLOUD.sb) return;
      var who = myId(); if (!who || savedFor === tok + who) return;
      CLOUD.sb.rpc('save_push_subscription', { p_endpoint: 'fcm:' + tok, p_p256dh: 'fcm', p_auth: 'fcm', p_ua: 'BuddyNative' })
        .then(function (r) { if (r && !r.error) savedFor = tok + who });
    } catch (e) { }
  }
  addEventListener('buddy-native-fcm', saveToken);
  setInterval(saveToken, 15000); setTimeout(saveToken, 3000);
})();
