package om.buddy.chat;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** "Decline" on the call notification. */
public class CallReceiver extends BroadcastReceiver {
  static final String DECLINE = "om.buddy.chat.DECLINE";

  @Override public void onReceive(Context c, Intent i) {
    if (DECLINE.equals(i.getAction())) decline(c, i.getStringExtra("id"));
  }

  static void decline(Context c, String id) {
    Notifier.cancelCall(c);
    MainActivity a = MainActivity.current;
    if (a != null && id != null) a.callAction("decline", id);
  }
}
