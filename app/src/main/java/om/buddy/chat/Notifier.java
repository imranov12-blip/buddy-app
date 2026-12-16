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

/** The phone's own notifications: messages (pop-up) and incoming calls (full screen, rings until answered). */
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
   *  until the chat is opened or the notification is swiped away. */
  static String message(Context c, JSONObject d) {
    String kind = d.optString("kind", "");
    // the test notification from Buddy's settings is always shown, so the user sees that it works
    if (MainActivity.foreground && !"test".equals(kind)) return "app-open";
    String chat = d.optString("chat", "");
    String title = d.optString("title", "Buddy");
    String body = d.optString("body", "");
    String who = d.optString("who", "");
    boolean group = "true".equals(d.optString("group", ""));
    boolean ping = "ping".equals(kind);
    long when = System.currentTimeMillis();
    try { if (d.has("ts")) when = Long.parseLong(d.optString("ts")); } catch (Exception e) { }
    String hash = chat.isEmpty() ? null : "#chat=" + Uri.encode(chat);
    String tag = chat.isEmpty() ? d.optString("tag", "buddy") : chat;
    PendingIntent open = PendingIntent.getActivity(c, tag.hashCode(), appIntent(c, hash, null, null), PI);
    Intent clr = new Intent(c, CallReceiver.class).setAction(CallReceiver.CLEAR).putExtra("tag", tag);
    PendingIntent cleared = PendingIntent.getBroadcast(c, ("clr" + tag).hashCode(), clr, PI);
    // the sender of this message, and the text without the "name: " a group notification starts with
    String sender = group && !who.isEmpty() ? who : title;
    String text = group && !who.isEmpty() && body.startsWith(who + ": ") ? body.substring(who.length() + 2) : body;
    // earlier messages of this chat still waiting in the notification
    android.content.SharedPreferences sp = c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE);
    org.json.JSONArray hist;
    try { hist = new org.json.JSONArray(sp.getString(tag, "[]")); } catch (Exception e) { hist = new org.json.JSONArray(); }
    try { hist.put(new JSONObject().put("s", sender).put("t", text).put("w", when)); } catch (Exception e) { }
    while (hist.length() > 8) hist.remove(0);
    sp.edit().putString(tag, hist.toString()).apply();
    Notification.MessagingStyle st = Build.VERSION.SDK_INT >= 28
        ? new Notification.MessagingStyle(new Person.Builder().setName("أنت").build()) : new Notification.MessagingStyle("أنت");
    if (group) { st.setConversationTitle(title); if (Build.VERSION.SDK_INT >= 28) st.setGroupConversation(true); }
    for (int i = 0; i < hist.length(); i++) {
      JSONObject h = hist.optJSONObject(i);
      if (h == null) continue;
      String hs = h.optString("s", title);
      if (Build.VERSION.SDK_INT >= 28) st.addMessage(new Notification.MessagingStyle.Message(h.optString("t"), h.optLong("w"), new Person.Builder().setName(hs).build()));
      else st.addMessage(h.optString("t"), h.optLong("w"), hs);
    }
    int n0 = hist.length();
    Notification.Builder b = builder(c, CH_MSG).setContentTitle(title).setContentText(n0 > 1 ? n0 + " رسائل جديدة" : body)
        .setStyle(st).setAutoCancel(true).setContentIntent(open).setDeleteIntent(cleared).setNumber(n0)
        .setCategory(Notification.CATEGORY_MESSAGE).setWhen(when).setShowWhen(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC);
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
    Notification n = b.build();
    if (ping) n.flags |= Notification.FLAG_INSISTENT;
    c.getSystemService(NotificationManager.class).notify(tag, 1, n);
    c.getSharedPreferences("buddy", Context.MODE_PRIVATE).edit().putLong("shown_" + kind, System.currentTimeMillis()).apply();
    return "shown";
  }

  /** Forgets the messages listed in a chat's notification (swiped away). */
  static void clearChat(Context c, String tag) {
    if (tag != null) c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE).edit().remove(tag).apply();
  }

  /** Buddy was opened: it shows the messages itself, so the message notifications and their lists go. */
  static void clearMessages(Context c) {
    android.content.SharedPreferences sp = c.getSharedPreferences("buddy_notif", Context.MODE_PRIVATE);
    NotificationManager nm = c.getSystemService(NotificationManager.class);
    for (String tag : sp.getAll().keySet()) nm.cancel(tag, 1);
    sp.edit().clear().apply();
  }

  /** An incoming call: full screen over the lock screen, ringing until answered, declined or 45 seconds pass. */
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

    Intent full = new Intent(c, CallActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        .putExtra("id", id).putExtra("name", name).putExtra("video", video).putExtra("hash", hash).putExtra("from", from);
    PendingIntent fullPi = PendingIntent.getActivity(c, 7, full, PI);
    PendingIntent answer = PendingIntent.getActivity(c, 8, appIntent(c, hash, "answer", id), PI);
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
        popUp(c, full);
        return true;
      } catch (Exception e) { b.setStyle(null); }
    }
    Icon ic = Icon.createWithResource(c, R.drawable.ic_notif);
    b.addAction(new Notification.Action.Builder(ic, "رفض", decline).build());
    b.addAction(new Notification.Action.Builder(ic, "ردّ", answer).build());
    Notification n = b.build();
    n.flags |= Notification.FLAG_INSISTENT;
    nm.notify(CALL_ID, n);
    popUp(c, full);
    return true;
  }

  /** Phone unlocked and in use: Android shows a call only as a banner. With the
   *  "display over other apps" permission Buddy may open its call screen itself. */
  static void popUp(Context c, Intent full) {
    try {
      if (Build.VERSION.SDK_INT < 23 || !android.provider.Settings.canDrawOverlays(c)) return;
      android.os.PowerManager pm = c.getSystemService(android.os.PowerManager.class);
      android.app.KeyguardManager km = c.getSystemService(android.app.KeyguardManager.class);
      if (pm == null || !pm.isInteractive() || (km != null && km.isKeyguardLocked())) return;
      c.startActivity(full);
    } catch (Exception e) { }
  }

  static boolean canOverlay(Context c) {
    return Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(c);
  }

  /** The caller hung up before the call was answered: stop ringing if this is their call. */
  static void callEnded(Context c, String from) {
    if (ringingCall != null && from != null && from.equals(ringingFrom)) cancelCall(c);
  }

  static void cancelCall(Context c) {
    ringingCall = null; ringingFrom = null;
    c.getSystemService(NotificationManager.class).cancel(CALL_ID);
    CallActivity.close();
  }
}
