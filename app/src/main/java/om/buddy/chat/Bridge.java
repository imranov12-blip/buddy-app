package om.buddy.chat;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Map;

/** What the web page can ask of the phone: notifications, the call screen, saving files. Available as window.BuddyAndroid. */
final class Bridge {
  final MainActivity a;
  final Context app;
  final Handler main = new Handler(Looper.getMainLooper());
  volatile String lastState = "none";

  Bridge(MainActivity a) { this.a = a; this.app = a.getApplicationContext(); }

  @JavascriptInterface public String info() {
    try {
      return new JSONObject().put("native", true).put("version", BuildConfig.VERSION_NAME).put("sdk", Build.VERSION.SDK_INT)
          .put("fcm", Fcm.token(app)).put("notifications", Notifier.enabled(app)).put("fullScreen", Notifier.canFullScreen(app)).put("overlay", Notifier.canOverlay(app)).toString();
    } catch (Exception e) { return "{}"; }
  }

  // 2.0.24: messages fetched while Buddy was closed (see Inbox)
  @JavascriptInterface public void pickContact(String req) { main.post(() -> a.pickContact(req == null ? "" : req)); }
  @JavascriptInterface public String inboxPeek() { return Inbox.peek(app); }
  @JavascriptInterface public void inboxAck(String idsJson) { Inbox.ack(app, idsJson); }
  @JavascriptInterface public void inboxClear() { Inbox.clear(app); }

  @JavascriptInterface public void notify(String json) {
    try { Notifier.message(app, new JSONObject(json)); } catch (Exception e) { }
  }

  @JavascriptInterface public void incomingCall(String json) {
    try { Notifier.incomingCall(app, new JSONObject(json)); } catch (Exception e) { }
  }

  /** "none", "incoming", or "active-voice|name" / "active-video|name". */
  @JavascriptInterface public void callState(String s) {
    if (s == null) return;
    String kind = s.split("\\|", 2)[0];
    String name = s.contains("|") ? s.substring(s.indexOf('|') + 1) : "";
    if (kind.equals(lastState)) return;
    String before = lastState;
    lastState = kind;
    main.post(() -> {
      // 2.0.19: Buddy's own call screen is on the screen (in the app, or over the lock screen): its ring replaces the ringtone
      if (kind.equals("incoming") && MainActivity.foreground) Notifier.cancelCall(app);
      if (kind.startsWith("active")) {
        Notifier.cancelCall(app);
        if (!before.startsWith("active")) CallService.start(app, kind.endsWith("video"), name);
      } else if (kind.equals("none")) {
        Notifier.cancelCall(app);
        CallService.stop(app);
        if (a.lockCall) a.setLockCall(false);
      }
    });
  }

  @JavascriptInterface public String fcmToken() { return Fcm.token(app); }
  @JavascriptInterface public void xiaomiHelp() { main.post(a::showXiaomi); }
  @JavascriptInterface public String fcmError() { return Fcm.lastError(app); }
  @JavascriptInterface public void fcmRetry() { main.post(() -> Fcm.init(a)); }
  /** Says in a dialog why notifications could not be turned on (reason: perm, token or server). */
  @JavascriptInterface public void explainNotifications(String reason, String detail) { main.post(() -> a.explainNotifications(reason, detail)); }

  /** App lock: the phone's fingerprint check. The answer comes back as window.__buddyBio(reqId, ok, code). */
  @JavascriptInterface public void biometric(String reqId, String title) { main.post(() -> Bio.ask(a, reqId == null ? "" : reqId, title)); }
  /** ok | none | not_enrolled */
  @JavascriptInterface public String biometricStatus() { try { return Bio.status(a); } catch (Exception e) { return "none"; } }

  /** Fingerprint login: lock the sign-in token on this phone (no prompt). ok | none | not_enrolled | invalidated | error:... */
  @JavascriptInterface public String bioSeal(String secret) { try { return BioLogin.seal(app, secret); } catch (Exception e) { return "error"; } }
  /** yes | no */
  @JavascriptInterface public String bioSealed() { try { return BioLogin.sealed(app); } catch (Exception e) { return "no"; } }
  @JavascriptInterface public void bioClear() { try { BioLogin.clear(app); } catch (Exception ignored) {} }
  /** Asks for a strong fingerprint check, then window.__buddyBioSecret(reqId, ok, code, secret). */
  @JavascriptInterface public void bioUnseal(String reqId, String title) { main.post(() -> BioLogin.unseal(a, reqId == null ? "" : reqId, title)); }
  /** ok | none | not_enrolled (strong fingerprint) */
  @JavascriptInterface public String bioSealStatus() { try { return BioLogin.status(app); } catch (Exception e) { return "none"; } }

  /** Opens the phone's share sheet (WhatsApp, Telegram, messages, mail...) with this text, for example a Buds link. */
  @JavascriptInterface public void share(String text, String title) {
    if (text == null || text.trim().isEmpty() || text.length() > 20000) return;
    main.post(() -> {
      try {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, text);
        if (title != null && !title.trim().isEmpty()) i.putExtra(android.content.Intent.EXTRA_SUBJECT, title.length() > 200 ? title.substring(0, 200) : title);
        a.startActivity(android.content.Intent.createChooser(i, "مشاركة عبر"));
      } catch (Exception e) {
        Toast.makeText(app, "تعذّر فتح المشاركة", Toast.LENGTH_SHORT).show();
      }
    });
  }

  /** Screen sharing in a video call: Android asks the person, then pictures go to window.__buddyScreen(reqId, event, data, w, h). */
  @JavascriptInterface public void screenStart(String reqId) { main.post(() -> a.screenStart(reqId == null ? "" : reqId)); }
  /** withAudio: also send what plays on the phone (a video's sound) as window.__buddyScreenAudio(reqId, ev, pcmBase64, 48000, 1). */
  @JavascriptInterface public void screenStart(String reqId, boolean withAudio) { main.post(() -> a.screenStart(reqId == null ? "" : reqId, withAudio)); }
  @JavascriptInterface public void screenStop() { ScreenShareService.end(app); }
  /** true while someone in the call talks: lowers other apps' sound on this phone; false lets it back up. */
  @JavascriptInterface public void screenDuck(boolean on) { ScreenShareService.duck(app, on); }

  @JavascriptInterface public boolean notificationsOn() { return Notifier.enabled(app); }

  /** Asks Android for permission to show notifications (Android 13 and later). */
  @JavascriptInterface public void askNotifications() { main.post(() -> a.askNotifications(true)); }
  /** Opens the "display over other apps" explanation, so calls open full screen while the phone is in use. */
  /** From web 1.0.154: the colour of the app's top bar ("#RRGGBB") and whether it is the dark mode. */
  @JavascriptInterface public void setStatusBar(String color, boolean dark) {
    if (color == null || !color.matches("#[0-9A-Fa-f]{6}")) return;
    a.setBar(color, dark);
  }
  /** 2.0.19: not needed any more (calls no longer open over other apps); kept so older web versions don't fail */
  @JavascriptInterface public void askOverlay() { }

  /** Whether the phone showed a notification of this kind at or after this time (milliseconds). */
  @JavascriptInterface public boolean shownSince(String kind, double since) {
    return app.getSharedPreferences("buddy", Context.MODE_PRIVATE).getLong("shown_" + kind, 0) >= (long) since;
  }

  @JavascriptInterface public void openSettings(String what) { main.post(() -> a.openSettings(what)); }

  @JavascriptInterface public void toast(String s) { main.post(() -> Toast.makeText(app, s, Toast.LENGTH_SHORT).show()); }

  // ---------- saving photos, videos and files to the phone, in pieces ----------
  static final class Save { OutputStream out; Uri uri; File file; String mime; }
  final Map<String, Save> saves = new HashMap<>();
  int seq;

  @JavascriptInterface public synchronized String saveStart(String name, String mime) {
    try {
      name = name == null || name.trim().isEmpty() ? "buddy" : name.replaceAll("[\\\\/:*?\"<>|\\n\\r]", "_");
      if (mime == null || mime.isEmpty()) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(name.replace(' ', '_'));
        mime = ext == null ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase());
        if (mime == null) mime = "application/octet-stream";
      }
      Save s = new Save();
      s.mime = mime;
      String dir = mime.startsWith("image/") ? Environment.DIRECTORY_PICTURES : mime.startsWith("video/") ? Environment.DIRECTORY_MOVIES
          : mime.startsWith("audio/") ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_DOWNLOADS;
      if (Build.VERSION.SDK_INT >= 29) {
        Uri coll = mime.startsWith("image/") ? MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            : mime.startsWith("video/") ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            : mime.startsWith("audio/") ? MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            : MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, dir + "/Buddy");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        ContentResolver cr = app.getContentResolver();
        s.uri = cr.insert(coll, v);
        if (s.uri == null) return "err:insert";
        s.out = cr.openOutputStream(s.uri);
      } else {
        File d = new File(Environment.getExternalStoragePublicDirectory(dir), "Buddy");
        if (!d.exists() && !d.mkdirs()) return "err:folder";
        s.file = new File(d, name);
        s.out = new FileOutputStream(s.file);
      }
      String t = "s" + (++seq);
      saves.put(t, s);
      return t;
    } catch (Exception e) { return "err:" + e.getClass().getSimpleName(); }
  }

  @JavascriptInterface public synchronized String saveChunk(String t, String b64) {
    Save s = saves.get(t);
    if (s == null) return "err:token";
    try { s.out.write(Base64.decode(b64, Base64.DEFAULT)); return "ok"; }
    catch (Exception e) { abort(t); return "err:write"; }
  }

  @JavascriptInterface public synchronized String saveEnd(String t) {
    Save s = saves.remove(t);
    if (s == null) return "err:token";
    try {
      s.out.close();
      if (s.uri != null) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_PENDING, 0);
        app.getContentResolver().update(s.uri, v, null, null);
      } else if (s.file != null) {
        MediaScannerConnection.scanFile(app, new String[]{s.file.getAbsolutePath()}, new String[]{s.mime}, null);
      }
      boolean media = s.mime.startsWith("image/") || s.mime.startsWith("video/");
      toast(media ? "تم الحفظ في معرض الصور" : "تم الحفظ في الهاتف");
      return "ok";
    } catch (Exception e) { return "err:close"; }
  }

  // ---------- 2.0.22: sharing a photo, video or file from a chat to another app, in pieces ----------
  static final class Out { OutputStream out; File file; String mime; }
  final Map<String, Out> outs = new HashMap<>();

  @JavascriptInterface public synchronized String shareStart(String name, String mime) {
    try {
      ShareOut.tidy(app);
      name = name == null || name.trim().isEmpty() ? "buddy" : name.replaceAll("[\\\\/:*?\"<>|\\n\\r]", "_");
      if (name.length() > 120) name = name.substring(name.length() - 120);
      Out o = new Out();
      o.mime = mime == null || mime.isEmpty() ? ShareOut.mime(name) : mime;
      o.file = new File(ShareOut.dir(app), System.currentTimeMillis() + "_" + name);
      o.out = new FileOutputStream(o.file);
      String t = "o" + (++seq);
      outs.put(t, o);
      return t;
    } catch (Exception e) { return "err:" + e.getClass().getSimpleName(); }
  }

  @JavascriptInterface public synchronized String shareChunk(String t, String b64) {
    Out o = outs.get(t);
    if (o == null) return "err:token";
    try { o.out.write(Base64.decode(b64, Base64.DEFAULT)); return "ok"; }
    catch (Exception e) { outs.remove(t); try { o.out.close(); } catch (Exception x) { } o.file.delete(); return "err:write"; }
  }

  @JavascriptInterface public synchronized String shareEnd(String t, String text) {
    Out o = outs.remove(t);
    if (o == null) return "err:token";
    try { o.out.close(); } catch (Exception e) { o.file.delete(); return "err:close"; }
    final Uri u = ShareOut.uri(app, o.file);
    final String mime = o.mime;
    main.post(() -> {
      try {
        android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND).setType(mime)
            .putExtra(android.content.Intent.EXTRA_STREAM, u)
            .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (text != null && !text.trim().isEmpty() && text.length() < 4000) i.putExtra(android.content.Intent.EXTRA_TEXT, text);
        i.setClipData(android.content.ClipData.newRawUri("", u));
        android.content.Intent ch = android.content.Intent.createChooser(i, "مشاركة عبر");
        ch.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(ch);
      } catch (Exception e) {
        Toast.makeText(app, "تعذّر فتح المشاركة", Toast.LENGTH_SHORT).show();
      }
    });
    return "ok";
  }

  void abort(String t) {
    Save s = saves.remove(t);
    if (s == null) return;
    try { s.out.close(); } catch (Exception e) { }
    if (s.uri != null) app.getContentResolver().delete(s.uri, null, null);
    if (s.file != null) s.file.delete();
  }
}
