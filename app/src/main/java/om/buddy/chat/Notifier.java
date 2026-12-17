package om.buddy.chat;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Build;
import org.json.JSONObject;
import java.util.Arrays;

/** The phone's own notifications: messages (pop-up) and incoming calls (pop-up, or Buddy's call screen over the lock screen). */
final class Notifier {
  static final String CH_MSG = "msgs_v2", CH_CALL = "calls_v1", CH_ONGOING = "ongoing_v1";
  static final int CALL_ID = 4242;
  static String ringingCall, ringingFrom;

  static void channels(Context c) {
    if (Build.VERSION.SDK_INT < 26) return;
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    NotificationChannel m = new NotificationChannel(CH_MSG, "الرسائل", NotificationManager.IMPORTANCE_HIGH);
    m.enableVibration(true);
    m.setVibrationPattern(new long[]{0, 200, 80, 200});
    m.setShowBadge(true);
    // shown on the lock screen too (Xiaomi hides a channel's notifications there unless it says so); replaces msgs_v1
    m.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
    nm.deleteNotificationChannel("msgs_v1");
    NotificationChannel k = new NotificationChannel(CH_CALL, "المكالمات الواردة", NotificationManager.IMPORTANCE_HIGH);
    k.setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE), new AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
    k.enableVibration(true);
    k.setVibrationPattern(new long[]{0, 800, 600, 800, 600});
    k.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
    NotificationChannel o = new NotificationChannel(CH_ONGOING, "المكالمة الجارية", NotificationManager.IMPORTANCE_LOW);
    nm.createNotificationChannels(Arrays.asList(m, k, o));
  }

  static Notification.Builder builder(Context c, String ch) {
    Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(c, ch) : new Notification.Builder(c);
    return b.setSmallIcon(R.drawable.ic_notif).setColor(0xFF1C7BC0);
  }

  static final int PI = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;

  static Intent appIntent(Context c, String hash, String action, String callId) {
    Intent i = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    if (hash != null) i.putExtra("hash", hash);
    if (action != null) i.putExtra("call_action", action);
    if (callId != null) i.putExtra("call_id", callId);
    return i;
  }

  static boolean canFullScreen(Context c) {
    if (Build.VERSION.SDK_INT < 34) return true;
    return c.getSystemService(NotificationManager.class).canUseFullScreenIntent();
  }

  static boolean enabled(Context c) {
    return c.getSystemService(NotificationManager.class).areNotificationsEnabled();
  }

  /** A new message, Ping or note: pops up on screen. Skipped while Buddy is open, which shows it itself.
   *  Like WhatsApp, one notification per chat lists every message that came while the app was closed (up to 8),
   *  until the chat is read (on this phone or any other device), opened, or the notification is swiped away.
   *  2.0.19: the same message pushed twice is listed once, and a push for a message already read elsewhere is dropped. */
  static String message(Context c, JSONObject d) {
    String kind = d.optString("kind", "");
    // the test notification from Buddy's settings is always shown, so the user sees that it works
    if (MainActivity.foreground && !"test".equals(kind)) return "app-open";
    String chat = d.optString("chat", "");
    String title = d.optString("title", "Buddy");
    String body = d.optString("body", "");
    String who = d.optString("who", "");
    String mid = d.optString("id", "");
    boolean group = "true".equals(d.optString("group", ""));
    boolean ping = "ping".equals(kind);
    long when = System.currentTimeMillis();
    try { if (d.has("ts")) when = Long.parseLong(d.optString("ts")); } catch (Exception e) { }
    String tag = chat.isEmpty() ? d.optString("tag", "buddy") : chat;
    android.content.SharedPreferences sp = c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE);
    android.content.SharedPreferences rd = c.getSharedPreferences("buddy_read", Context.MODE_PRIVATE);
    // read on another device after this push was sent (the push came late, for example after the phone was offline)
    if (!chat.isEmpty() && !"test".equals(kind) && d.has("ts") && when <= rd.getLong(chat, 0)) return "already-read";
    // the sender of this message, and the text without the "name: " a group notification starts with
    String sender = group && !who.isEmpty() ? who : title;
    String text = group && !who.isEmpty() && body.startsWith(who + ": ") ? body.substring(who.length() + 2) : body;
    // earlier messages of this chat still waiting in the notification
    org.json.JSONArray hist;
    try { hist = new org.json.JSONArray(sp.getString(tag, "[]")); } catch (Exception e) { hist = new org.json.JSONArray(); }
    if (!mid.isEmpty()) for (int i = 0; i < hist.length(); i++) {
      JSONObject h = hist.optJSONObject(i);
      if (h != null && mid.equals(h.optString("i"))) return "duplicate";
    }
    try { hist.put(new JSONObject().put("s", sender).put("t", text).put("w", when).put("i", mid)); } catch (Exception e) { }
    while (hist.length() > 8) hist.remove(0);
    JSONObject meta = new JSONObject();
    try { meta.put("title", title).put("group", group).put("chat", chat).put("body", body); } catch (Exception e) { }
    sp.edit().putString(tag, hist.toString()).putString("m:" + tag, meta.toString()).apply();
    render(c, tag, hist, meta, ping, false);
    c.getSharedPreferences("buddy", Context.MODE_PRIVATE).edit().putLong("shown_" + kind, System.currentTimeMillis()).apply();
    return "shown";
  }

  /** Draws (or redraws) a chat's notification from the messages listed for it. quiet: no sound or pop-up (a redraw). */
  static void render(Context c, String tag, org.json.JSONArray hist, JSONObject meta, boolean ping, boolean quiet) {
    String title = meta.optString("title", "Buddy"), chat = meta.optString("chat", "");
    boolean group = meta.optBoolean("group", false);
    String hash = chat.isEmpty() ? null : "#chat=" + Uri.encode(chat);
    PendingIntent open = PendingIntent.getActivity(c, tag.hashCode(), appIntent(c, hash, null, null), PI);
    Intent clr = new Intent(c, CallReceiver.class).setAction(CallReceiver.CLEAR).putExtra("tag", tag);
    PendingIntent cleared = PendingIntent.getBroadcast(c, ("clr" + tag).hashCode(), clr, PI);
    Notification.MessagingStyle st = Build.VERSION.SDK_INT >= 28
        ? new Notification.MessagingStyle(new Person.Builder().setName("أنت").build()) : new Notification.MessagingStyle("أنت");
    if (group) { st.setConversationTitle(title); if (Build.VERSION.SDK_INT >= 28) st.setGroupConversation(true); }
    long when = System.currentTimeMillis();
    String last = meta.optString("body", "");
    for (int i = 0; i < hist.length(); i++) {
      JSONObject h = hist.optJSONObject(i);
      if (h == null) continue;
      String hs = h.optString("s", title);
      when = h.optLong("w", when);
      last = h.optString("t", last);
      if (Build.VERSION.SDK_INT >= 28) st.addMessage(new Notification.MessagingStyle.Message(h.optString("t"), h.optLong("w"), new Person.Builder().setName(hs).build()));
      else st.addMessage(h.optString("t"), h.optLong("w"), hs);
    }
    int n0 = hist.length();
    Notification.Builder b = builder(c, CH_MSG).setContentTitle(title).setContentText(n0 > 1 ? n0 + " رسائل جديدة" : last)
        .setStyle(st).setAutoCancel(true).setContentIntent(open).setDeleteIntent(cleared).setNumber(n0)
        .setCategory(Notification.CATEGORY_MESSAGE).setWhen(when).setShowWhen(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC).setOnlyAlertOnce(quiet);
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(quiet ? 0 : Notification.DEFAULT_ALL);
    Notification n = b.build();
    if (ping && !quiet) n.flags |= Notification.FLAG_INSISTENT;
    c.getSystemService(NotificationManager.class).notify(tag, 1, n);
  }

  /** 2.0.19: the chat was read on some device (this phone or another), up to the server time upTo.
   *  Its notification goes, except messages pushed after that time, and pushes that arrive late for earlier messages are dropped. */
  static String readChat(Context c, String chat, long upTo) {
    if (chat == null || chat.isEmpty()) return "no-chat";
    if (upTo <= 0) upTo = System.currentTimeMillis();
    android.content.SharedPreferences rd = c.getSharedPreferences("buddy_read", Context.MODE_PRIVATE);
    if (upTo > rd.getLong(chat, 0)) {
      android.content.SharedPreferences.Editor e = rd.edit().putLong(chat, upTo);
      // keep the list short: forget chats read more than 3 days ago
      long old = System.currentTimeMillis() - 3L * 86400000L;
      for (java.util.Map.Entry<String, ?> x : rd.getAll().entrySet())
        if (x.getValue() instanceof Long && (Long) x.getValue() < old && !x.getKey().equals(chat)) e.remove(x.getKey());
      e.apply();
    }
    android.content.SharedPreferences sp = c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE);
    String raw = sp.getString(chat, null);
    if (raw == null) return "none";
    org.json.JSONArray hist, keep = new org.json.JSONArray();
    try { hist = new org.json.JSONArray(raw); } catch (Exception x) { hist = new org.json.JSONArray(); }
    for (int i = 0; i < hist.length(); i++) {
      JSONObject h = hist.optJSONObject(i);
      if (h != null && h.optLong("w", 0) > upTo) keep.put(h);
    }
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (keep.length() == 0) {
      nm.cancel(chat, 1);
      sp.edit().remove(chat).remove("m:" + chat).apply();
      return "cleared";
    }
    if (keep.length() == hist.length()) return "newer";
    JSONObject meta;
    try { meta = new JSONObject(sp.getString("m:" + chat, "{}")); } catch (Exception x) { meta = new JSONObject(); }
    sp.edit().putString(chat, keep.toString()).apply();
    render(c, chat, keep, meta, false, true);
    return "trimmed";
  }

  /** Forgets the messages listed in a chat's notification (swiped away). */
  static void clearChat(Context c, String tag) {
    if (tag != null) c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE).edit().remove(tag).remove("m:" + tag).apply();
  }

  /** Buddy was opened: it shows the messages itself, so the message notifications and their lists go. */
  static void clearMessages(Context c) {
    android.content.SharedPreferences sp = c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE);
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    for (String tag : sp.getAll().keySet()) if (!tag.startsWith("m:")) nm.cancel(tag, 1);
    sp.edit().clear().apply();
  }

  /** An incoming call. 2.0.19, as Imran asked: phone unlocked and in use, outside Buddy: a pop-up notification only
   *  (Answer / Decline). Screen off or locked: Buddy's own call screen opens over the lock screen (MainActivity with
   *  #call=..., the web app's screen), and the call can be answered there without unlocking. Inside Buddy: no notification,
   *  Buddy shows its own screen. The separate native call screen of 2.0.18 is gone. Rings until answered, declined or 45 s. */
  static boolean incomingCall(Context c, JSONObject d) {
    if (MainActivity.foreground) return false;
    String id = d.optString("id", "");
    if (id.isEmpty()) return false;
    String name = d.optString("name", "Buddy");
    if (name.isEmpty()) name = "Buddy";
    boolean video = d.optBoolean("video", false);
    String from = d.optString("from", "");
    long ts = d.optLong("ts", System.currentTimeMillis());
    String hash = from.matches("[0-9a-f-]{36}") && id.matches("[0-9A-Za-z_-]{1,40}")
        ? "#call=" + from + "~" + id + "~" + ts + "~" + (video ? 1 : 0) : null;
    ringingCall = id; ringingFrom = from;

    Intent screen = appIntent(c, hash, null, id).putExtra("lock_call", true).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION);
    PendingIntent fullPi = PendingIntent.getActivity(c, 7, screen, PI);
    PendingIntent answer = PendingIntent.getActivity(c, 8, appIntent(c, hash, "answer", id).putExtra("lock_call", true), PI);
    PendingIntent decline = PendingIntent.getBroadcast(c, 9,
        new Intent(c, CallReceiver.class).setAction(CallReceiver.DECLINE).putExtra("id", id).putExtra("from", from), PI);
    String what = video ? "مكالمة فيديو واردة" : "مكالمة صوتية واردة";
    Notification.Builder b = builder(c, CH_CALL).setContentTitle(name).setContentText(what)
        .setCategory(Notification.CATEGORY_CALL).setOngoing(true).setAutoCancel(false)
        .setFullScreenIntent(fullPi, true).setContentIntent(fullPi).setVisibility(Notification.VISIBILITY_PUBLIC);
    if (Build.VERSION.SDK_INT >= 26) b.setTimeoutAfter(45000);
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_MAX).setDefaults(Notification.DEFAULT_ALL);
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    if (Build.VERSION.SDK_INT >= 31) {
      try {
        Person p = new Person.Builder().setName(name).setImportant(true).build();
        b.setStyle(Notification.CallStyle.forIncomingCall(p, decline, answer));
        Notification n = b.build();
        n.flags |= Notification.FLAG_INSISTENT;
        nm.notify(CALL_ID, n);
        return true;
      } catch (Exception e) { b.setStyle(null); }
    }
    Icon ic = Icon.createWithResource(c, R.drawable.ic_notif);
    b.addAction(new Notification.Action.Builder(ic, "رفض", decline).build());
    b.addAction(new Notification.Action.Builder(ic, "ردّ", answer).build());
    Notification n = b.build();
    n.flags |= Notification.FLAG_INSISTENT;
    nm.notify(CALL_ID, n);
    return true;
  }

  /** 2.0.19: incoming calls no longer open a screen over other apps, so this permission is not asked for any more. */
  static boolean canOverlay(Context c) { return true; }

  /** The caller hung up before the call was answered: stop ringing if this is their call. */
  static void callEnded(Context c, String from) {
    if (ringingCall != null && from != null && from.equals(ringingFrom)) cancelCall(c);
  }

  static void cancelCall(Context c) {
    ringingCall = null; ringingFrom = null;
    c.getSystemService(NotificationManager.class).cancel(CALL_ID);
  }
}
