// Buddy for iPhone: gives the web app (unchanged) the same bridge the Android app has (window.BuddyAndroid),
// backed by iOS. Runs before the page's own code. buddy-native.js (shared with Android) then runs after the page loads.
(function () {
  if (window.BuddyAndroid) return;
  var KEY = '__buddy_bridge__';
  // window.prompt with this key never shows anything: the app answers it at once (this is how a call can return a value)
  function call(m, a) { try { return window.prompt(KEY, JSON.stringify({ m: m, a: a })) } catch (e) { return null } }
  function args(x) { return Array.prototype.slice.call(x) }
  var STR = ['info', 'fcmToken', 'fcmError', 'biometricStatus', 'bioSeal', 'bioSealed', 'bioSealStatus', 'saveStart', 'saveChunk', 'saveEnd'];
  var BOOL = ['notificationsOn', 'shownSince'];
  var VOID = ['notify', 'incomingCall', 'callState', 'fcmRetry', 'explainNotifications', 'biometric', 'bioClear', 'bioUnseal',
    'share', 'askNotifications', 'setStatusBar', 'openSettings', 'toast'];
  var B = {};
  STR.forEach(function (n) { B[n] = function () { var r = call(n, args(arguments)); return r == null ? '' : String(r) } });
  BOOL.forEach(function (n) { B[n] = function () { return call(n, args(arguments)) === 'true' } });
  VOID.forEach(function (n) { B[n] = function () { call(n, args(arguments)) } });
  try { Object.defineProperty(window, 'BuddyAndroid', { value: B, configurable: false, writable: false }) } catch (e) { window.BuddyAndroid = B }
  window.BuddyIOS = 1;
  try { document.documentElement.classList.add('buddy-native', 'buddy-ios') } catch (e) { }

  // Phone notifications (the page's Notification API), the same way as the Android app
  function lsGet(k) { try { return localStorage.getItem(k) } catch (e) { return null } }
  function lsSet(k, v) { try { localStorage.setItem(k, v) } catch (e) { } }
  function J(o) { try { return JSON.stringify(o) } catch (e) { return '{}' } }
  try {
    var N = function (title, o) {
      o = o || {}; var d = o.data || {};
      B.notify(J({ title: title, body: o.body || '', kind: d.kind || 'note', chat: d.chat || '', tag: o.tag || '' }));
    };
    Object.defineProperty(N, 'permission', { get: function () { return B.notificationsOn() ? 'granted' : (lsGet('bn_notif_asked') ? 'denied' : 'default') } });
    N.requestPermission = function (cb) {
      return new Promise(function (res) {
        if (B.notificationsOn()) { if (cb) try { cb('granted') } catch (e) { } res('granted'); return }
        lsSet('bn_notif_asked', '1');
        B.askNotifications();
        var n = 0, t = setInterval(function () {
          var on = B.notificationsOn();
          if (on || ++n > 180) { clearInterval(t); var r = on ? 'granted' : 'denied'; if (cb) try { cb(r) } catch (e) { } res(r) }
        }, 500);
      });
    };
    Object.defineProperty(window, 'Notification', { value: N, configurable: true, writable: true });
  } catch (e) { }

  // Apps' web views on iPhone have no service worker. Give the page a stand-in, so its push, test-notification and
  // update code keeps working; buddy-native.js connects the stand-in to the phone's own notifications.
  try {
    var Reg = function () { this.installing = null; this.waiting = null; this.active = null; this.scope = location.origin + '/buddy-app/' };
    Reg.prototype.update = function () { return Promise.resolve() };
    Reg.prototype.unregister = function () { return Promise.resolve(true) };
    Reg.prototype.showNotification = function (t, o) { N(t, o); return Promise.resolve() };
    Reg.prototype.getNotifications = function () { return Promise.resolve([]) };
    Reg.prototype.addEventListener = function () { };
    Reg.prototype.removeEventListener = function () { };
    Object.defineProperty(window, 'ServiceWorkerRegistration', { value: Reg, configurable: true, writable: true });
    if (!('PushManager' in window)) window.PushManager = function () { };
    var reg = new Reg();
    var sw = {
      controller: null, ready: Promise.resolve(reg),
      register: function () { return Promise.resolve(reg) },
      getRegistration: function () { return Promise.resolve(reg) },
      getRegistrations: function () { return Promise.resolve([reg]) },
      addEventListener: function () { }, removeEventListener: function () { }, startMessages: function () { }
    };
    try { Object.defineProperty(Navigator.prototype, 'serviceWorker', { configurable: true, get: function () { return sw } }) } catch (e) { }
    try { Object.defineProperty(navigator, 'serviceWorker', { configurable: true, get: function () { return sw } }) } catch (e) { }
  } catch (e) { }
})();
