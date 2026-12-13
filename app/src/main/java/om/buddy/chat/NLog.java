package om.buddy.chat;

import android.app.KeyguardManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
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
      new Thread(() -> {
        try {
          HttpURLConnection h = (HttpURLConnection) new URL(URL_PUSH).openConnection();
          h.setRequestMethod("POST");
          h.setConnectTimeout(8000);
          h.setReadTimeout(8000);
          h.setDoOutput(true);
          h.setRequestProperty("Content-Type", "application/json");
          try (OutputStream o = h.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
          h.getResponseCode();
          h.disconnect();
        } catch (Exception e) { }
      }).start();
    } catch (Exception e) { }
  }
}
