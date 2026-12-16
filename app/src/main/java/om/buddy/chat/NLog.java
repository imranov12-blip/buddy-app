package om.buddy.chat;

import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;
import org.json.JSONArray;
import android.os.Build;
import android.os.PowerManager;
import org.json.JSONObject;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** A short note to Buddy's server when a push reaches the phone: what kind, how late, and whether a notification was shown.
 *  No message text is sent. The server accepts it only for a phone token it already knows. */
final class NLog {
  static final String URL_PUSH = "https://vrbdtccuggxenctsowwg.supabase.co/functions/v1/push";

  static void push(Context c, String kind, String result, String sentTs) { push(c, kind, result, sentTs, null, null); }

  /** msgId and chat: a message that reached this phone, so the server can mark it delivered for the sender. */
  static void push(Context c, String kind, String result, String sentTs, String msgId, String chat) {
    try {
      Context app = c.getApplicationContext();
      String tok = Fcm.token(app);
      if (tok.isEmpty()) return;
      JSONObject d = new JSONObject().put("push", kind).put("result", result).put("ver", BuildConfig.VERSION_NAME)
          .put("fg", MainActivity.foreground).put("notifOn", Notifier.enabled(app));
      try { if (sentTs != null) d.put("lateMs", System.currentTimeMillis() - Long.parseLong(sentTs)); } catch (Exception e) { }
      NotificationManager nm = app.getSystemService(NotificationManager.class);
      if (Build.VERSION.SDK_INT >= 26) {
        NotificationChannel ch = nm.getNotificationChannel("call".equals(kind) || "call_end".equals(kind) ? Notifier.CH_CALL : Notifier.CH_MSG);
        if (ch != null) d.put("chImp", ch.getImportance()).put("chLock", ch.getLockscreenVisibility());
        else d.put("chImp", "none");
      }
      d.put("dnd", nm.getCurrentInterruptionFilter());
      PowerManager pm = app.getSystemService(PowerManager.class);
      d.put("screenOn", pm.isInteractive()).put("idle", Build.VERSION.SDK_INT >= 23 && pm.isDeviceIdleMode());
      KeyguardManager km = app.getSystemService(KeyguardManager.class);
      d.put("locked", km.isKeyguardLocked());
      JSONObject body = new JSONObject().put("type", "nlog").put("tok", tok).put("detail", d);
      if (msgId != null && chat != null) body.put("msg", msgId).put("chat", chat);
      // Firebase runs this on its own worker thread and keeps the phone awake (with network, even in Doze) for a few seconds:
      // send it right here, waiting for the answer, instead of on a loose thread the phone may freeze once the push is handled.
      if (Looper.myLooper() == Looper.getMainLooper()) new Thread(() -> deliver(app, body)).start();
      else deliver(app, body);
    } catch (Exception e) { }
  }

  /** The person declined a call on this phone: the server tells the caller's app, which stops ringing.
   *  Not on the main thread. Up to three tries within about 6 seconds; nothing is kept for later (a late decline is useless). */
  static void decline(Context c, String callId, String to) {
    try {
      Context app = c.getApplicationContext();
      String tok = Fcm.token(app);
      if (tok.isEmpty() || callId == null || to == null) return;
      JSONObject body = new JSONObject().put("type", "decline").put("tok", tok).put("call", callId).put("to", to).put("ver", BuildConfig.VERSION_NAME);
      for (int i = 0; i < 3; i++) {
        if (post(body) == null) return;
        try { Thread.sleep(1000L); } catch (InterruptedException e) { return; }
      }
    } catch (Exception e) { }
  }

  static final String Q = "buddy_nlog";

  /** Tries to send, twice within about 20 seconds at most; if it still fails, keeps it and sends it later (next push or app open). */
  static void deliver(Context app, JSONObject body) {
    String err = null;
    for (int i = 0; i < 2; i++) {
      err = post(body);
      if (err == null) { flush(app); return; }
      if (i == 1) break;
      try { Thread.sleep(2000L); } catch (InterruptedException e) { break; }
    }
    keep(app, body, err);
  }

  /** null when the server took it */
  static String post(JSONObject body) {
    HttpURLConnection h = null;
    try {
      h = (HttpURLConnection) new URL(URL_PUSH).openConnection();
      h.setRequestMethod("POST");
      h.setConnectTimeout(4000);
      h.setReadTimeout(5000);
      h.setDoOutput(true);
      h.setRequestProperty("Content-Type", "application/json");
      try (OutputStream o = h.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
      int c = h.getResponseCode();
      // 403 = this phone is not saved for a user (yet): no use retrying
      return c >= 200 && c < 300 || c == 403 || c == 400 ? null : "http " + c;
    } catch (Exception e) {
      return e.getClass().getSimpleName();
    } finally { if (h != null) h.disconnect(); }
  }

  static synchronized void keep(Context app, JSONObject body, String err) {
    try {
      SharedPreferences p = app.getSharedPreferences(Q, Context.MODE_PRIVATE);
      JSONArray a = new JSONArray(p.getString("q", "[]"));
      JSONObject det = body.optJSONObject("detail");
      if (det != null) det.put("fail", err).put("failAt", System.currentTimeMillis());
      a.put(body);
      while (a.length() > 30) a.remove(0);
      p.edit().putString("q", a.toString()).apply();
    } catch (Exception e) { }
  }

  /** Sends what could not be sent earlier. Not on the main thread. */
  static void flush(Context c) {
    Context app = c.getApplicationContext();
    JSONArray a;
    synchronized (NLog.class) {
      SharedPreferences p = app.getSharedPreferences(Q, Context.MODE_PRIVATE);
      try { a = new JSONArray(p.getString("q", "[]")); } catch (Exception e) { a = new JSONArray(); }
      if (a.length() == 0) return;
      p.edit().remove("q").apply();
    }
    for (int i = 0; i < a.length(); i++) {
      JSONObject b = a.optJSONObject(i);
      if (b == null) continue;
      try { JSONObject det = b.optJSONObject("detail"); if (det != null) det.put("sentLate", System.currentTimeMillis()); } catch (Exception e) { }
      String err = post(b);
      if (err != null) { for (int j = i; j < a.length(); j++) { JSONObject r = a.optJSONObject(j); if (r != null) keep(app, r, err); } return; }
    }
  }
}
