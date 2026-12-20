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
        NLog.push(this, "call_end", "ok", d.get("ts"));
        return;
      }
      // 2.0.19: the chat was read on some device: its notification on this phone goes (no notification of its own)
      if ("read".equals(d.get("kind"))) {
        long up = 0;
        try { if (d.get("ts") != null) up = Long.parseLong(d.get("ts")); } catch (Exception e) { }
        String r = Notifier.readChat(this, d.get("chat"), up);
        NLog.push(this, "read", r, d.get("ts"), null, d.get("chat"));
        return;
      }
      if ("call".equals(d.get("kind"))) {
        String body = d.get("body") == null ? "" : d.get("body");
        o.put("id", d.get("call"));
        o.put("name", d.get("title"));
        o.put("video", body.contains("فيديو") || body.contains("🎥") || "video".equals(d.get("media")));
        if (d.get("ts") != null) o.put("ts", Long.parseLong(d.get("ts")));
        boolean rang = Notifier.incomingCall(this, o);
        NLog.push(this, "call", rang ? "ringing" : "app-open", d.get("ts"));
        if (!rang) {
          MainActivity a = MainActivity.current;
          if (a != null) a.openHash("#call=" + from + "~" + d.get("call") + "~" + o.optLong("ts", System.currentTimeMillis()) + "~" + (o.optBoolean("video") ? 1 : 0));
        }
      } else {
        String r;
        try { r = Notifier.message(this, o); } catch (Exception e) { r = "error: " + e; }
        // 2.0.24: keep the message itself on the phone, so the chat shows it the moment Buddy opens
        try { Inbox.fetch(this, d.get("id"), d.get("chat")); } catch (Exception e) { }
        NLog.push(this, d.get("kind") == null ? "message" : d.get("kind"), r, d.get("ts"), d.get("id"), d.get("chat"));
      }
    } catch (Exception e) { NLog.push(this, "unknown", "error: " + e, null); }
  }
}
