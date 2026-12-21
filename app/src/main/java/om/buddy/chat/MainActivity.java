package om.buddy.chat;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.PermissionRequest;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Buddy's web app running inside the app itself (its own WebView, not Chrome). */
public class MainActivity extends Activity {
  static final String HOST = "imranov12-blip.github.io";
  static final String BASE = "https://" + HOST + "/buddy-app/";
  static final int RQ_FILE = 1, RQ_MEDIA = 2, RQ_GEO = 3, RQ_NOTIF = 4, RQ_SCREEN = 5, RQ_CONTACT = 6;
  static volatile MainActivity current;
  static volatile boolean foreground;

  FrameLayout root;
  WebView web;
  boolean loaded;
  String shim;
  ValueCallback<Uri[]> fileCb;
  PermissionRequest pendingPerm;
  GeolocationPermissions.Callback geoCb;
  String geoOrigin;
  View customView;
  WebChromeClient.CustomViewCallback customCb;
  String pendingAction, pendingCall;
  Bridge bridge;
  EarBridge ear;
  /** 2.0.19: Buddy's own call screen is showing over the lock screen (opened by an incoming call) */
  boolean lockCall;
  /** 2.0.20: Buddy's camera is open in the page, so the volume buttons work as its shutter */
  volatile boolean volCapture;
  /** 2.0.21: what another app shared to Buddy, for the page to pick up */
  ShareIn share;
  final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
  /** 2.0.23: Buddy never shows the phone's own "Webpage not available" page. If the app can't load, Buddy opens its saved
   *  copy; if there is none, it shows its own screen and tries again by itself (and as soon as the network comes back). */
  OfflineView offline;
  String lastUrl = BASE;
  boolean mainError, triedCache, retryPending;
  int retryN;
  android.net.ConnectivityManager.NetworkCallback netCb;

  @Override protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    current = this;
    restoreBar();
    Notifier.channels(this);
    root = new FrameLayout(this);
    web = new WebView(this);
    root.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    setContentView(root);

    WebSettings s = web.getSettings();
    s.setJavaScriptEnabled(true);
    s.setDomStorageEnabled(true);
    s.setDatabaseEnabled(true);
    s.setMediaPlaybackRequiresUserGesture(false);
    // 2.0.25: two-finger zoom on Buddy's screens (the page allows up to 4x); no on-screen zoom buttons
    s.setSupportZoom(true);
    s.setBuiltInZoomControls(true);
    s.setDisplayZoomControls(false);
    s.setAllowFileAccess(false);
    s.setAllowContentAccess(false);
    s.setSupportMultipleWindows(false);
    s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
    s.setUserAgentString(s.getUserAgentString() + " BuddyNative/" + BuildConfig.VERSION_NAME);
    CookieManager.getInstance().setAcceptCookie(true);
    CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
    bridge = new Bridge(this);
    web.addJavascriptInterface(bridge, "BuddyAndroid");
    web.addJavascriptInterface(new VolumeBridge(this), "BuddyNativeVolume");
    ear = new EarBridge(this);
    web.addJavascriptInterface(ear, "BuddyEar");
    share = new ShareIn(this);
    web.addJavascriptInterface(share, "BuddyShare");
    web.setWebViewClient(new Client());
    web.setWebChromeClient(new Chrome());
    web.setDownloadListener((url, ua, cd, mime, len) -> download(url, ua, cd, mime));

    handleIntent(getIntent(), true);
    askNotifications();
    Fcm.init(this);
  }

  // ---------- opening from notifications and the call screen ----------
  void handleIntent(Intent i, boolean cold) {
    // 2.0.21: shared from another app: keep it and tell the page (on a cold start the page asks for it once it is ready)
    if (share != null && share.take(i)) {
      if (cold) load(BASE);
      else js("window.BuddyShareIn&&BuddyShareIn()");
      return;
    }
    String hash = i == null ? null : i.getStringExtra("hash");
    String act = i == null ? null : i.getStringExtra("call_action");
    if (i != null && i.getBooleanExtra("lock_call", false)) {
      // used once: a later return to Buddy (recent apps) must not show it over the lock screen again
      i.removeExtra("lock_call");
      setLockCall(true);
    }
    if (act != null) {
      pendingAction = act;
      pendingCall = i.getStringExtra("call_id");
      Notifier.cancelCall(this);
    }
    if (cold) load(BASE + (hash != null ? hash : ""));
    else {
      if (hash != null) openHash(hash);
      runPendingCall();
    }
  }

  @Override protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    setIntent(i);
    handleIntent(i, false);
  }

  /** 2.0.19: an incoming call opens Buddy's own call screen over the lock screen and turns the screen on, so it can be
   *  answered without unlocking. When the call is over (or never shows), Buddy goes back behind the lock screen. */
  void setLockCall(boolean on) {
    runOnUiThread(() -> {
      if (on == lockCall && !on) return;
      lockCall = on;
      try {
        if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(on); setTurnScreenOn(on); }
        else if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | android.view.WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        if (on) getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
      } catch (Exception e) { }
      ui.removeCallbacks(lockCheck);
      if (on) ui.postDelayed(lockCheck, 50000);
    });
  }

  /** 50 s after the call screen opened over the lock screen: if no call was answered, leave the lock screen alone again */
  final Runnable lockCheck = () -> {
    String st = bridge == null ? "none" : bridge.lastState;
    if (lockCall && !st.startsWith("active")) setLockCall(false);
  };

  void openHash(String hash) {
    js("location.hash=" + JSONObject.quote(hash));
  }

  void callAction(String act, String id) {
    pendingAction = act;
    pendingCall = id;
    runOnUiThread(this::runPendingCall);
  }

  void runPendingCall() {
    if (pendingAction == null || !loaded) return;
    js("window.__buddyNativeCall&&__buddyNativeCall(" + JSONObject.quote(pendingAction) + "," + JSONObject.quote(pendingCall == null ? "" : pendingCall) + ")");
    pendingAction = null;
  }

  void pushToken() {
    String t = Fcm.token(this);
    if (t.isEmpty()) return;
    js("window.BuddyNativeFcm=" + JSONObject.quote(t) + ";dispatchEvent(new CustomEvent('buddy-native-fcm',{detail:window.BuddyNativeFcm}))");
  }

  void js(String code) {
    runOnUiThread(() -> { if (web != null) web.evaluateJavascript(code, null); });
  }

  // ---------- lifecycle: the page keeps running in the background so calls and messages continue ----------
  @Override protected void onResume() {
    super.onResume();
    foreground = true;
    current = this;
    Notifier.clearMessages(this);
    // the call screen is showing in Buddy itself: its own ring takes over from the phone's ringtone
    if (bridge != null && "incoming".equals(bridge.lastState)) Notifier.cancelCall(this);
    new Thread(() -> NLog.flush(this)).start();
    // 2.0.20: the camera state was cleared on pause; the page sends it again on its next check
    js("try{VOLK.on=null}catch(e){}");
  }

  // 2.0.20: while the camera is open, volume up/down press and release go to the page's shutter and the volume stays as it is
  @Override public boolean dispatchKeyEvent(KeyEvent e) {
    int k = e.getKeyCode();
    if (volCapture && web != null && customView == null && (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN)) {
      String dir = k == KeyEvent.KEYCODE_VOLUME_UP ? "up" : "down";
      if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) js("window.BuddyVolKey&&BuddyVolKey('" + dir + "','down')");
      else if (e.getAction() == KeyEvent.ACTION_UP) js("window.BuddyVolKey&&BuddyVolKey('" + dir + "','up')");
      return true;
    }
    return super.dispatchKeyEvent(e);
  }

  @Override protected void onPause() {
    volCapture = false;
    foreground = false;
    CookieManager.getInstance().flush();
    super.onPause();
  }

  @Override public void onBackPressed() {
    if (customView != null) { hideCustom(); return; }
    if (web.canGoBack()) web.goBack();
    else moveTaskToBack(true);
  }

  @Override protected void onDestroy() {
    ui.removeCallbacksAndMessages(null);
    listenNet(false);
    if (current == this) current = null;
    if (ear != null) ear.end();
    CallService.stop(this);
    ScreenShareService.end(this);
    if (web != null) { root.removeView(web); web.destroy(); web = null; }
    super.onDestroy();
  }

  // ---------- status bar ----------
  /** The web app reports its own bar colour (light or dark mode); the bar follows it, and the last one is used at the next start. */
  void setBar(String hex, boolean dark) {
    final int c;
    try { c = android.graphics.Color.parseColor(hex); } catch (Exception e) { return; }
    getSharedPreferences("buddy", MODE_PRIVATE).edit().putString("bar", hex).putBoolean("bar_dark", dark).apply();
    runOnUiThread(() -> applyBar(c, dark));
  }

  void restoreBar() {
    SharedPreferences p = getSharedPreferences("buddy", MODE_PRIVATE);
    boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    String hex = p.getString("bar", null);
    boolean dark = hex != null ? p.getBoolean("bar_dark", false) : night;
    if (hex == null) hex = dark ? "#0A111C" : "#F5F8FC";
    try { applyBar(android.graphics.Color.parseColor(hex), dark); } catch (Exception e) { }
  }

  void applyBar(int color, boolean dark) {
    try {
      android.view.Window w = getWindow();
      w.setStatusBarColor(color);
      if (Build.VERSION.SDK_INT >= 30) {
        android.view.WindowInsetsController ic = w.getInsetsController();
        if (ic != null) ic.setSystemBarsAppearance(dark ? 0 : android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
      } else {
        View d = w.getDecorView();
        int f = d.getSystemUiVisibility();
        f = dark ? f & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR : f | View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        d.setSystemUiVisibility(f);
      }
    } catch (Exception e) { }
  }

  // ---------- permissions ----------
  long notifAskedAt = 0;
  boolean notifFromUser = false;
  void askNotifications() { askNotifications(false); }
  /** fromUser: the person pressed the switch in Buddy's settings */
  void askNotifications(boolean fromUser) {
    if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
      notifAskedAt = System.currentTimeMillis(); notifFromUser = fromUser;
      requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, RQ_NOTIF);
    } else if (fromUser && !Notifier.enabled(this)) openSettings("notifications");
    else askFullScreen();
  }

  void askFullScreen() {
    boolean shown = askXiaomi();
    if (!Notifier.canFullScreen(this) && Build.VERSION.SDK_INT >= 34) {
      SharedPreferences p = getSharedPreferences("buddy", MODE_PRIVATE);
      if (!p.getBoolean("asked_fsi", false)) {
        p.edit().putBoolean("asked_fsi", true).apply();
        new AlertDialog.Builder(this).setTitle("المكالمات على شاشة القفل")
            .setMessage("لتظهر المكالمة الواردة بملء الشاشة حتى والهاتف مقفل، فعّل الإذن لـ Buddy في الصفحة التالية.")
            .setPositiveButton("فتح الإعدادات", (d, w) -> openSettings("fullscreen"))
            .setNegativeButton("لاحقًا", null).show();
        shown = true;
      }
    }
  }

  void explainNotifications(String reason, String detail) {
    if (isFinishing()) return;
    String v = BuildConfig.VERSION_NAME, msg;
    boolean perm = "perm".equals(reason);
    if (perm) msg = "إشعارات Buddy تجريبي مقفلة في إعدادات الهاتف. اضغط «فتح الإعدادات» وشغّل «السماح بالإشعارات»، ثم ارجع واضغط «تفعيل».";
    else if ("token".equals(reason)) msg = "الإذن مفعّل، لكن الهاتف لم يحصل بعد على رمز الإشعارات من Google. تأكد من الاتصال بالإنترنت ثم اضغط «تفعيل» مرة أخرى.";
    else msg = "الإذن مفعّل، لكن الخادم لم يحفظ تسجيل هذا الهاتف. اضغط «تفعيل» مرة أخرى بعد قليل.";
    msg += "\n\nللدعم: " + v + " · " + reason + (detail == null || detail.isEmpty() ? "" : " · " + detail);
    AlertDialog.Builder d = new AlertDialog.Builder(this).setTitle("الإشعارات").setMessage(msg);
    if (perm) d.setPositiveButton("فتح الإعدادات", (x, w) -> openSettings("notifications")).setNegativeButton("لاحقًا", null);
    else d.setPositiveButton("حسنًا", null);
    d.show();
  }

  /** Xiaomi, Redmi and POCO phones stop closed apps from receiving calls until Autostart and the lock-screen permission are on. Asked once. */
  boolean askXiaomi() {
    String m = (Build.MANUFACTURER + " " + Build.BRAND).toLowerCase();
    if (!(m.contains("xiaomi") || m.contains("redmi") || m.contains("poco"))) return false;
    SharedPreferences p = getSharedPreferences("buddy", MODE_PRIVATE);
    if (p.getBoolean("asked_xiaomi", false)) return false;
    p.edit().putBoolean("asked_xiaomi", true).apply();
    showXiaomi();
    return true;
  }

  void showXiaomi() {
    new AlertDialog.Builder(this).setTitle("لتصلك المكالمات و Buddy مغلق")
        .setMessage("في هواتف Xiaomi وRedmi وPOCO:\n1. شغّل «التشغيل التلقائي» لـ Buddy تجريبي.\n2. في «أذونات أخرى» شغّل «العرض على شاشة القفل» و«عرض النوافذ المنبثقة أثناء العمل في الخلفية».\n3. في البطارية اختر «بلا قيود».")
        .setPositiveButton("التشغيل التلقائي", (d, w) -> openXiaomi("autostart"))
        .setNeutralButton("أذونات أخرى", (d, w) -> openXiaomi("perms"))
        .setNegativeButton("لاحقًا", null).show();
  }

  void openXiaomi(String what) {
    Intent i = "autostart".equals(what)
        ? new Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        : new Intent("miui.intent.action.APP_PERM_EDITOR").setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity").putExtra("extra_pkgname", getPackageName());
    try { startActivity(i); } catch (Exception e) { openSettings("app"); }
  }

  void openSettings(String what) {
    Intent i;
    if ("overlay".equals(what) && Build.VERSION.SDK_INT >= 23)
      i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()));
    else if ("fullscreen".equals(what) && Build.VERSION.SDK_INT >= 34)
      i = new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:" + getPackageName()));
    else if ("notifications".equals(what) && Build.VERSION.SDK_INT >= 26)
      i = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName());
    else i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
    try { startActivity(i); } catch (Exception e) {
      try { startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))); } catch (Exception x) { }
    }
  }

  boolean has(String p) { return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED; }

  @Override public void onRequestPermissionsResult(int rq, String[] perms, int[] res) {
    if (rq == RQ_NOTIF) {
      boolean granted = res.length > 0 && res[0] == PackageManager.PERMISSION_GRANTED;
      // Android answers at once, with no question on screen, after the person said no before: open Buddy's notification page instead
      if (!granted && notifFromUser && System.currentTimeMillis() - notifAskedAt < 700) openSettings("notifications");
      else askFullScreen();
      notifFromUser = false;
    }
    if (rq == RQ_MEDIA && pendingPerm != null) {
      List<String> ok = new ArrayList<>();
      for (String r : pendingPerm.getResources()) {
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r) && has(Manifest.permission.CAMERA)) ok.add(r);
        else if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r) && has(Manifest.permission.RECORD_AUDIO)) ok.add(r);
      }
      if (ok.isEmpty()) pendingPerm.deny(); else pendingPerm.grant(ok.toArray(new String[0]));
      pendingPerm = null;
    }
    if (rq == RQ_GEO && geoCb != null) {
      geoCb.invoke(geoOrigin, has(Manifest.permission.ACCESS_COARSE_LOCATION) || has(Manifest.permission.ACCESS_FINE_LOCATION), false);
      geoCb = null;
    }
  }

  // ---------- screen sharing in a video call: Android asks the person first ----------
  // 2.0.26: the web page's contact picker does not exist inside the app, so the phone's own contact picker is opened instead.
  // Picking one contact gives access to that contact only; no permission to read all contacts is needed.
  String contactReq;
  void pickContact(String req) {
    contactReq = req;
    try {
      Intent i = new Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
      startActivityForResult(i, RQ_CONTACT);
    } catch (Exception e) { contactReq = null; contactDone(req, "error", null, null); }
  }
  void contactDone(String req, String st, String name, String phone) {
    try {
      JSONObject o = new JSONObject();
      o.put("st", st);
      if (name != null) o.put("name", name);
      if (phone != null) o.put("phone", phone);
      js("window.BuddyContactIn&&BuddyContactIn(" + JSONObject.quote(req == null ? "" : req) + "," + o.toString() + ")");
    } catch (Exception ignored) {}
  }

  String screenReq;
  boolean screenAudio;
  void screenStart(String req) { screenStart(req, false); }
  void screenStart(String req, boolean audio) {
    screenAudio = audio;
    if (Build.VERSION.SDK_INT < 29) { ScreenShareService.event(req, "error", "android too old", 0, 0, null); return; }
    try {
      android.media.projection.MediaProjectionManager m = getSystemService(android.media.projection.MediaProjectionManager.class);
      screenReq = req;
      startActivityForResult(m.createScreenCaptureIntent(), RQ_SCREEN);
    } catch (Exception e) { screenReq = null; ScreenShareService.event(req, "error", "prompt", 0, 0, null); }
  }

  @Override protected void onActivityResult(int rq, int code, Intent data) {
    super.onActivityResult(rq, code, data);
    if (rq == RQ_CONTACT) {
      String req = contactReq; contactReq = null;
      if (code != RESULT_OK || data == null || data.getData() == null) { contactDone(req, "cancel", null, null); return; }
      String name = null, phone = null;
      try (android.database.Cursor c = getContentResolver().query(data.getData(), new String[]{
          android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
          android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER}, null, null, null)) {
        if (c != null && c.moveToFirst()) { name = c.getString(0); phone = c.getString(1); }
      } catch (Exception e) { contactDone(req, "error", null, null); return; }
      if (phone == null && name == null) { contactDone(req, "error", null, null); return; }
      contactDone(req, "ok", name, phone);
      return;
    }
    if (rq == RQ_SCREEN) {
      String req = screenReq; screenReq = null;
      if (req == null) return;
      if (code != RESULT_OK || data == null) { ScreenShareService.event(req, "denied", null, 0, 0, null); return; }
      try { ScreenShareService.begin(this, req, code, data, screenAudio); }
      catch (Exception e) { ScreenShareService.event(req, "error", "start", 0, 0, null); }
      return;
    }
    if (rq != RQ_FILE || fileCb == null) return;
    Uri[] result = null;
    if (code == RESULT_OK && data != null) {
      ClipData clip = data.getClipData();
      if (clip != null && clip.getItemCount() > 0) {
        result = new Uri[clip.getItemCount()];
        for (int k = 0; k < result.length; k++) result[k] = clip.getItemAt(k).getUri();
      } else if (data.getData() != null) result = new Uri[]{data.getData()};
    }
    fileCb.onReceiveValue(result);
    fileCb = null;
  }

  // ---------- downloads of ordinary links (photos and videos from chats go through the bridge) ----------
  void download(String url, String ua, String cd, String mime) {
    if (url == null || !url.startsWith("http")) return;
    try {
      DownloadManager.Request r = new DownloadManager.Request(Uri.parse(url));
      r.setMimeType(mime);
      r.addRequestHeader("User-Agent", ua);
      String cookie = CookieManager.getInstance().getCookie(url);
      if (cookie != null) r.addRequestHeader("Cookie", cookie);
      r.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
      r.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, URLUtil.guessFileName(url, cd, mime));
      getSystemService(DownloadManager.class).enqueue(r);
      Toast.makeText(this, "جارٍ التنزيل…", Toast.LENGTH_SHORT).show();
    } catch (Exception e) {
      Toast.makeText(this, "تعذّر التنزيل", Toast.LENGTH_SHORT).show();
    }
  }

  void hideCustom() {
    if (customView == null) return;
    root.removeView(customView);
    customView = null;
    web.setVisibility(View.VISIBLE);
    if (customCb != null) customCb.onCustomViewHidden();
    customCb = null;
  }

  String shim() {
    if (shim != null) return shim;
    try (InputStream in = getAssets().open("buddy-native.js")) {
      ByteArrayOutputStream o = new ByteArrayOutputStream();
      byte[] b = new byte[8192];
      int n;
      while ((n = in.read(b)) > 0) o.write(b, 0, n);
      shim = o.toString("UTF-8");
    } catch (Exception e) { shim = ""; }
    return shim;
  }

  /** Whether the page now shown is Buddy's own (not a sign-in page of another site). Main thread only. */
  boolean onOurPage() {
    try {
      Uri u = web == null || web.getUrl() == null ? null : Uri.parse(web.getUrl());
      return u != null && "https".equals(u.getScheme()) && HOST.equals(u.getHost()) && u.getPath() != null && u.getPath().startsWith("/buddy-app");
    } catch (Exception e) { return false; }
  }

  static boolean ours(Uri u) {
    if (u == null) return false;
    String s = u.getScheme(), h = u.getHost();
    if ("blob".equals(s) || "data".equals(s) || "about".equals(s)) return true;
    if (!"https".equals(s) || h == null) return false;
    return (HOST.equals(h) && u.getPath() != null && u.getPath().startsWith("/buddy-app")) || h.endsWith(".supabase.co");
  }

  // ---------- 2.0.23: opening without internet ----------
  /** every start of the app goes through here: with no network, use the saved copy straight away */
  void load(String url) {
    lastUrl = url;
    triedCache = false;
    if (web == null) return;
    if (!online()) { web.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK); triedCache = true; }
    web.loadUrl(url);
  }

  boolean online() {
    try {
      android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
      android.net.Network n = cm.getActiveNetwork();
      if (n == null) return false;
      android.net.NetworkCapabilities nc = cm.getNetworkCapabilities(n);
      return nc != null && nc.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
    } catch (Exception e) { return true; }
  }

  boolean darkUi() {
    SharedPreferences p = getSharedPreferences("buddy", MODE_PRIVATE);
    boolean night = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    return p.getString("bar", null) != null ? p.getBoolean("bar_dark", false) : night;
  }

  /** the main page failed: cover the web view at once, then try the saved copy, then Buddy's own offline screen */
  void mainFailed() {
    mainError = true;
    if (offline == null) {
      offline = new OfflineView(this, darkUi(), () -> retryNow(true));
      root.addView(offline, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }
    listenNet(true);
    ui.removeCallbacks(retryRun);
    if (!triedCache) {
      triedCache = true;
      offline.connecting();
      retryPending = true;
      ui.post(() -> {
        retryPending = false;
        if (web == null) return;
        web.getSettings().setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
        web.loadUrl(lastUrl);
      });
      return;
    }
    offline.offline(online());
    // tries again by itself: 3 s, 6 s, 12 s, then every 20 s
    long wait = retryN < 3 ? 3000L << retryN : 20000L;
    retryN++;
    ui.postDelayed(retryRun, wait);
  }

  final Runnable retryRun = () -> retryNow(false);

  void retryNow(boolean tapped) {
    ui.removeCallbacks(retryRun);
    if (web == null || offline == null || retryPending) return;
    if (tapped) { offline.connecting(); retryN = 0; }
    web.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
    web.loadUrl(lastUrl);
  }

  /** the page opened: remove Buddy's offline screen and go back to normal loading */
  void mainOk() {
    retryN = 0;
    if (web != null) web.getSettings().setCacheMode(WebSettings.LOAD_DEFAULT);
    ui.removeCallbacks(retryRun);
    listenNet(false);
    if (offline != null) { root.removeView(offline); offline = null; }
  }

  /** while the offline screen shows: open Buddy as soon as the phone is back online */
  void listenNet(boolean on) {
    try {
      android.net.ConnectivityManager cm = (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
      if (on && netCb == null) {
        netCb = new android.net.ConnectivityManager.NetworkCallback() {
          @Override public void onAvailable(android.net.Network n) {
            ui.post(() -> { if (offline != null) ui.postDelayed(() -> { if (offline != null) retryNow(false); }, 700); });
          }
        };
        cm.registerDefaultNetworkCallback(netCb);
      } else if (!on && netCb != null) {
        cm.unregisterNetworkCallback(netCb);
        netCb = null;
      }
    } catch (Exception e) { netCb = null; }
  }

  class Client extends WebViewClient {
    @Override public void onPageStarted(WebView v, String url, Bitmap icon) {
      if (url != null && url.startsWith("https://" + HOST + "/")) mainError = false;
    }

    @Override public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
      if (r.isForMainFrame() && ours(r.getUrl())) mainFailed();
    }

    @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse res) {
      // the site itself is down (its server error page would show instead of Buddy)
      if (r.isForMainFrame() && ours(r.getUrl()) && res != null && res.getStatusCode() >= 500) mainFailed();
    }

    @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
      Uri u = r.getUrl();
      if (ours(u)) return false;
      try { startActivity(new Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
      catch (ActivityNotFoundException e) { Toast.makeText(MainActivity.this, "لا يوجد تطبيق لفتح الرابط", Toast.LENGTH_SHORT).show(); }
      return true;
    }

    @Override public void onPageFinished(WebView v, String url) {
      if (mainError || retryPending) return;
      // only Buddy's own page counts as opened (the phone's error page has no Buddy security header)
      v.evaluateJavascript("!!document.querySelector('meta[http-equiv=\"Content-Security-Policy\"]')", res -> {
        if (web != v || mainError || retryPending) return;
        if (!"true".equals(res)) { mainFailed(); return; }
        mainOk();
        loaded = true;
        v.evaluateJavascript(shim(), null);
        runPendingCall();
        pushToken();
      });
    }

    @Override public boolean onRenderProcessGone(WebView v, RenderProcessGoneDetail d) {
      if (web == v) { root.removeView(v); v.destroy(); web = null; }
      recreate();
      return true;
    }
  }

  class Chrome extends WebChromeClient {
    @Override public void onPermissionRequest(PermissionRequest r) {
      runOnUiThread(() -> {
        Uri o = r.getOrigin();
        if (o == null || !HOST.equals(o.getHost())) { r.deny(); return; }
        List<String> need = new ArrayList<>();
        for (String res : r.getResources()) {
          if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(res) && !has(Manifest.permission.CAMERA)) need.add(Manifest.permission.CAMERA);
          if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(res) && !has(Manifest.permission.RECORD_AUDIO)) need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (need.isEmpty()) { r.grant(r.getResources()); return; }
        if (pendingPerm != null) pendingPerm.deny();
        pendingPerm = r;
        requestPermissions(need.toArray(new String[0]), RQ_MEDIA);
      });
    }

    @Override public void onGeolocationPermissionsShowPrompt(String origin, GeolocationPermissions.Callback cb) {
      if (has(Manifest.permission.ACCESS_FINE_LOCATION) || has(Manifest.permission.ACCESS_COARSE_LOCATION)) { cb.invoke(origin, true, false); return; }
      geoCb = cb;
      geoOrigin = origin;
      requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION}, RQ_GEO);
    }

    @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
      if (fileCb != null) fileCb.onReceiveValue(null);
      fileCb = cb;
      Intent i = p.createIntent();
      if (p.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
      try { startActivityForResult(Intent.createChooser(i, null), RQ_FILE); }
      catch (Exception e) { fileCb = null; return false; }
      return true;
    }

    @Override public void onShowCustomView(View view, CustomViewCallback cb) {
      if (customView != null) { cb.onCustomViewHidden(); return; }
      customView = view;
      customCb = cb;
      root.addView(view, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
      web.setVisibility(View.GONE);
    }

    @Override public void onHideCustomView() { hideCustom(); }

    @Override public Bitmap getDefaultVideoPoster() { return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888); }
  }
}
