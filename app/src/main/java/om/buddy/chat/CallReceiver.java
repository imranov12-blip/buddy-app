package om.buddy.chat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** "Decline" on the call notification. */
public class CallReceiver extends BroadcastReceiver {
  static final String DECLINE = "om.buddy.chat.DECLINE";
  /** a message notification was swiped away */
  static final String CLEAR = "om.buddy.chat.CLEAR_CHAT";

  @Override public void onReceive(Context c, Intent i) {
    if (DECLINE.equals(i.getAction())) {
      // the network call must finish before Android may stop this app again
      PendingResult pr = goAsync();
      String id = i.getStringExtra("id"), from = i.getStringExtra("from");
      new Thread(() -> { try { decline(c, id, from); } finally { pr.finish(); } }).start();
    }
    else if (CLEAR.equals(i.getAction())) Notifier.clearChat(c, i.getStringExtra("tag"));
  }

  /** Declined on this phone: stop the ring here and tell the caller at once, through the server
   *  (works while Buddy is closed). Runs the network part on the calling thread when it isn't the main one. */
  static void decline(Context c, String id, String from) {
    if (from == null || from.isEmpty()) from = Notifier.ringingFrom;
    Notifier.cancelCall(c);
    MainActivity a = MainActivity.current;
    if (a != null && id != null) a.callAction("decline", id);
    if (id == null || from == null) return;
    final String f = from;
    if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) new Thread(() -> NLog.decline(c, id, f)).start();
    else NLog.decline(c, id, f);
  }
}
