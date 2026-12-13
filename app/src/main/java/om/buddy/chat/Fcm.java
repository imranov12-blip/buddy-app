package om.buddy.chat;

import android.content.Context;

/** Firebase push token. Works only once a Firebase project is configured (google-services.json). */
final class Fcm {
  static void init(MainActivity a) {
    try {
      if (com.google.firebase.FirebaseApp.getApps(a).isEmpty()) { err(a, "firebase-not-started"); return; }
      com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken().addOnCompleteListener(t -> {
        if (t.isSuccessful() && t.getResult() != null) { save(a, t.getResult()); err(a, ""); a.pushToken(); }
        else err(a, "token: " + (t.getException() == null ? "empty" : String.valueOf(t.getException().getMessage())));
      });
    } catch (Throwable e) { err(a, "init: " + e); }
  }

  static void err(Context c, String e) {
    if (e != null && e.length() > 200) e = e.substring(0, 200);
    c.getSharedPreferences("buddy", Context.MODE_PRIVATE).edit().putString("fcm_err", e).apply();
  }

  static String lastError(Context c) {
    return c.getSharedPreferences("buddy", Context.MODE_PRIVATE).getString("fcm_err", "");
  }

  static void save(Context c, String token) {
    c.getSharedPreferences("buddy", Context.MODE_PRIVATE).edit().putString("fcm", token).apply();
  }

  static String token(Context c) {
    return c.getSharedPreferences("buddy", Context.MODE_PRIVATE).getString("fcm", "");
  }
}
