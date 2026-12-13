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

  /** A new message, Ping or note: pops up on screen. Skipped while Buddy is open, which shows it itself. */
  static String message(Context c, JSONObject d) {
    String kind = d.optString("kind", "");
    // the test notification from Buddy's settings is always shown, so the user sees that it works
    if (MainActivity.foreground && !"test".equals(kind)) return "app-open";
    String chat = d.optString("chat", "");
    String title = d.optString("title", "Buddy");
    String body = d.optString("body", "");
    boolean ping = "ping".equals(kind);
    String hash = chat.isEmpty() ? null : "#chat=" + Uri.encode(chat);
    String tag = chat.isEmpty() ? d.optString("tag", "buddy") : chat;
    PendingIntent open = PendingIntent.getActivity(c, tag.hashCode(), appIntent(c, hash, null, null), PI);
    Notification.Builder b = builder(c, CH_MSG).setContentTitle(title).setContentText(body)
        .setStyle(new Notification.BigTextStyle().bigText(body)).setAutoCancel(true).setContentIntent(open)
        .setCategory(Notification.CATEGORY_MESSAGE).setWhen(System.currentTimeMillis()).setShowWhen(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC);
    if (Build.VERSION.SDK_INT < 26) b.setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL);
    Notification n = b.build();
    if (ping) n.flags |= Notification.FLAG_INSISTENT;
    c.getSystemService(NotificationManager.class).notify(tag, 1, n);
    c.getSharedPreferences("buddy", Context.MODE_PRIVATE).edit().putLong("shown_" + kind, System.currentTimeMillis()).apply();
    return "shown";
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
        .putExtra("id", id).putExtra("name", name).putExtra("video", video).putExtra("hash", hash);
    PendingIntent fullPi = PendingIntent.getActivity(c, 7, full, PI);
    PendingIntent answer = PendingIntent.getActivity(c, 8, appIntent(c, hash, "answer", id), PI);
    PendingIntent decline = PendingIntent.getBroadcast(c, 9,
        new Intent(c, CallReceiver.class).setAction(CallReceiver.DECLINE).putExtra("id", id), PI);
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
