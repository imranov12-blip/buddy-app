package om.buddy.chat;

import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import org.json.JSONObject;

/** The phone's fingerprint (or face) check for Buddy's app lock. The PIN itself stays in the web app.
 *  Results go back to the page as window.__buddyBio(reqId, ok, code), code = ok | cancel | lockout | none | error. */
final class Bio {
  /** ok | none (no sensor or Android too old) | not_enrolled (sensor but no fingerprint saved) */
  static String status(MainActivity a) {
    if (Build.VERSION.SDK_INT < 28) return "none";
    if (Build.VERSION.SDK_INT >= 29) {
      BiometricManager bm = a.getSystemService(BiometricManager.class);
      if (bm == null) return "none";
      int r = Build.VERSION.SDK_INT >= 30 ? bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) : bm.canAuthenticate();
      if (r == BiometricManager.BIOMETRIC_SUCCESS) return "ok";
      if (r == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) return "not_enrolled";
      return "none";
    }
    return a.getPackageManager().hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ? "ok" : "none";
  }

  static void done(MainActivity a, String reqId, boolean ok, String code) {
    a.js("window.__buddyBio&&__buddyBio(" + JSONObject.quote(reqId) + "," + ok + "," + JSONObject.quote(code) + ")");
  }

  /** Must run on the main thread. */
  static void ask(MainActivity a, String reqId, String title) {
    if (Build.VERSION.SDK_INT < 28) { done(a, reqId, false, "none"); return; }
    try {
      BiometricPrompt.Builder b = new BiometricPrompt.Builder(a)
          .setTitle(title == null || title.trim().isEmpty() ? "فتح Buddy" : title)
          .setSubtitle("استخدم بصمتك");
      if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK);
      if (Build.VERSION.SDK_INT >= 29) b.setConfirmationRequired(false);
      b.setNegativeButton("استخدم رمز القفل", a.getMainExecutor(), (d, w) -> done(a, reqId, false, "cancel"));
      b.build().authenticate(new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) { done(a, reqId, true, "ok"); }
        @Override public void onAuthenticationError(int err, CharSequence msg) {
          String code;
          switch (err) {
            case BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT: case BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT: code = "lockout"; break;
            case BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED: case BiometricPrompt.BIOMETRIC_ERROR_CANCELED: code = "cancel"; break;
            case BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT: case BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE:
            case BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS: code = "none"; break;
            default: code = err == 13 ? "cancel" : "error"; // 13 = the negative button on some phones
          }
          done(a, reqId, false, code);
        }
        // a finger that does not match: the prompt itself says so and lets the user try again
      });
    } catch (Exception e) { done(a, reqId, false, "error"); }
  }
}
