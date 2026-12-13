package om.buddy.chat;

import android.content.Context;

/** Firebase push token. Works only once a Firebase project is configured (google-services.json). */
final class Fcm {
  static void init(MainActivity a) {
    try {
      if (com.google.firebase.FirebaseApp.getApps(a).isEmpty()) return;
      com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken().addOnCompleteListener(t -> {
        if (t.isSuccessful() && t.getResult() != null) { save(a, t.getResult()); a.pushToken(); }
      });
    } catch (Throwable e) { }
  }

  static void save(Context c, String token) {
    c.getSharedPreferences("buddy", Context.MODE_PRIVATE).edit().putString("fcm", token).apply();
  }

  static String token(Context c) {
    return c.getSharedPreferences("buddy", Context.MODE_PRIVATE).getString("fcm", "");
  }
}
