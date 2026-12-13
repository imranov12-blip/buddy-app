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
    if (DECLINE.equals(i.getAction())) decline(c, i.getStringExtra("id"));
    else if (CLEAR.equals(i.getAction())) Notifier.clearChat(c, i.getStringExtra("tag"));
  }

  static void decline(Context c, String id) {
    Notifier.cancelCall(c);
    MainActivity a = MainActivity.current;
    if (a != null && id != null) a.callAction("decline", id);
  }
}
