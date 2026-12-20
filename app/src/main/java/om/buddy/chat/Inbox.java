package om.buddy.chat;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

/** 2.0.24: like WhatsApp, a message that arrives while Buddy is closed is fetched from Buddy's server and kept on the phone
 *  at once, so its chat shows it the moment Buddy opens, before Buddy reaches the server. The page takes the kept messages
 *  through window.BuddyAndroid.inboxPeek() and confirms each with inboxAck() once it has saved it. */
final class Inbox {
  static final String URL_NMSG = "https://vrbdtccuggxenctsowwg.supabase.co/functions/v1/nmsg";
  static final String P = "buddy_inbox";
  static final int MAX = 300;
  static final long KEEP_MS = 3L * 24 * 3600 * 1000;

  /** Called on Firebase's worker thread right after a message push: one short request, nothing kept if it fails. */
  static void fetch(Context c, String id, String chat) {
    if (id == null || chat == null) return;
    Context app = c.getApplicationContext();
    String tok = Fcm.token(app);
    if (tok.isEmpty()) return;
    HttpURLConnection h = null;
    try {
      JSONObject body = new JSONObject().put("tok", tok).put("ids", new JSONArray().put(id));
      h = (HttpURLConnection) new URL(URL_NMSG).openConnection();
      h.setRequestMethod("POST");
      h.setConnectTimeout(4000);
      h.setReadTimeout(6000);
      h.setDoOutput(true);
      h.setRequestProperty("Content-Type", "application/json");
      try (OutputStream o = h.getOutputStream()) { o.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
      if (h.getResponseCode() != 200) return;
      ByteArrayOutputStream b = new ByteArrayOutputStream();
      try (InputStream in = h.getInputStream()) { byte[] buf = new byte[8192]; int n; while ((n = in.read(buf)) > 0) { b.write(buf, 0, n); if (b.size() > 200000) return; } }
      JSONArray msgs = new JSONObject(b.toString("UTF-8")).optJSONArray("msgs");
      if (msgs == null || msgs.length() == 0) return;
      add(app, msgs);
      MainActivity a = MainActivity.current;
      if (a != null) a.js("window.BuddyInboxIn&&BuddyInboxIn()");
    } catch (Exception e) {
    } finally { if (h != null) h.disconnect(); }
  }

  static synchronized void add(Context app, JSONArray msgs) {
    try {
      SharedPreferences p = app.getSharedPreferences(P, Context.MODE_PRIVATE);
      JSONArray a = new JSONArray(p.getString("q", "[]"));
      Set<String> have = new HashSet<>();
      long now = System.currentTimeMillis();
      JSONArray keep = new JSONArray();
      for (int i = 0; i < a.length(); i++) {
        JSONObject e = a.optJSONObject(i);
        if (e == null || now - e.optLong("at") > KEEP_MS) continue;
        JSONObject m = e.optJSONObject("m");
        if (m == null || !have.add(m.optString("id"))) continue;
        keep.put(e);
      }
      for (int i = 0; i < msgs.length(); i++) {
        JSONObject m = msgs.optJSONObject(i);
        if (m == null || m.optString("id").isEmpty() || !have.add(m.optString("id"))) continue;
        keep.put(new JSONObject().put("at", now).put("m", m));
      }
      while (keep.length() > MAX) keep.remove(0);
      p.edit().putString("q", keep.toString()).apply();
    } catch (Exception e) { }
  }

  /** the kept messages, oldest first, as a JSON array of message rows */
  static synchronized String peek(Context app) {
    try {
      JSONArray a = new JSONArray(app.getSharedPreferences(P, Context.MODE_PRIVATE).getString("q", "[]"));
      JSONArray out = new JSONArray();
      for (int i = 0; i < a.length(); i++) { JSONObject e = a.optJSONObject(i); if (e != null && e.optJSONObject("m") != null) out.put(e.getJSONObject("m")); }
      return out.toString();
    } catch (Exception e) { return "[]"; }
  }

  /** the page saved these messages: remove them from the phone's list */
  static synchronized void ack(Context app, String idsJson) {
    try {
      JSONArray ids = new JSONArray(idsJson);
      Set<String> rm = new HashSet<>();
      for (int i = 0; i < ids.length(); i++) rm.add(ids.optString(i));
      SharedPreferences p = app.getSharedPreferences(P, Context.MODE_PRIVATE);
      JSONArray a = new JSONArray(p.getString("q", "[]")), keep = new JSONArray();
      for (int i = 0; i < a.length(); i++) {
        JSONObject e = a.optJSONObject(i);
        JSONObject m = e == null ? null : e.optJSONObject("m");
        if (m != null && !rm.contains(m.optString("id"))) keep.put(e);
      }
      p.edit().putString("q", keep.toString()).apply();
    } catch (Exception e) { }
  }

  /** signed out on the page: nothing of the old account stays on the phone */
  static synchronized void clear(Context app) { app.getSharedPreferences(P, Context.MODE_PRIVATE).edit().remove("q").apply(); }
}
