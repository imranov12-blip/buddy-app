package om.buddy.chat;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import org.json.JSONObject;
import java.util.Map;

/** Messages and calls pushed by Buddy's server while the app is closed (same fields as the web push). */
public class FcmService extends FirebaseMessagingService {
  @Override public void onNewToken(String token) {
    Fcm.save(this, token);
    MainActivity a = MainActivity.current;
    if (a != null) a.pushToken();
  }

  @Override public void onMessageReceived(RemoteMessage m) {
    Map<String, String> d = m.getData();
    try {
      JSONObject o = new JSONObject();
      for (Map.Entry<String, String> e : d.entrySet()) o.put(e.getKey(), e.getValue());
      // Firebase does not allow a data key named "from", so the server sends the caller as "sender"
      String from = d.get("sender") != null ? d.get("sender") : d.get("from");
      if (from != null) o.put("from", from);
      if ("call_end".equals(d.get("kind"))) {
        Notifier.callEnded(this, from);
        MainActivity a = MainActivity.current;
        if (a != null && from != null) a.js("window.__buddyNativeCallEnd&&__buddyNativeCallEnd(" + JSONObject.quote(from) + ")");
        return;
      }
      if ("call".equals(d.get("kind"))) {
        String body = d.get("body") == null ? "" : d.get("body");
        o.put("id", d.get("call"));
        o.put("name", d.get("title"));
        o.put("video", body.contains("فيديو") || body.contains("🎥") || "video".equals(d.get("media")));
        if (d.get("ts") != null) o.put("ts", Long.parseLong(d.get("ts")));
        if (!Notifier.incomingCall(this, o)) {
          MainActivity a = MainActivity.current;
          if (a != null) a.openHash("#call=" + from + "~" + d.get("call") + "~" + o.optLong("ts", System.currentTimeMillis()) + "~" + (o.optBoolean("video") ? 1 : 0));
        }
      } else Notifier.message(this, o);
    } catch (Exception e) { }
  }
}
