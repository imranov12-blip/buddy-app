package om.buddy.chat;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyPermanentlyInvalidatedException;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONObject;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;
import javax.crypto.spec.SecretKeySpec;

/** Fingerprint login (web app 1.0.117 and later).
 *  The page hands over its sign-in refresh token; it is locked with a key kept in the phone's Android Keystore. Locking needs no
 *  fingerprint (the key's public half), but opening it again needs a strong fingerprint check every time (the private half never leaves
 *  the phone's secure hardware). Adding a new fingerprint to the phone makes the key unusable, so the password is needed once.
 *  Only the locked copy is kept, in this app's private storage; the token goes back to the page only after a fingerprint check,
 *  as window.__buddyBioSecret(reqId, ok, code, secret), code = ok | cancel | lockout | none | invalidated | empty | error. */
final class BioLogin {
  static final String ALIAS = "buddy_biologin";
  static final String PREFS = "buddy_bio";
  static final OAEPParameterSpec OAEP = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT);

  static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

  /** ok | none | not_enrolled, for a strong fingerprint check */
  static String status(Context c) {
    if (Build.VERSION.SDK_INT < 28) return "none";
    if (Build.VERSION.SDK_INT >= 29) {
      BiometricManager bm = c.getSystemService(BiometricManager.class);
      if (bm == null) return "none";
      int r = Build.VERSION.SDK_INT >= 30 ? bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) : bm.canAuthenticate();
      if (r == BiometricManager.BIOMETRIC_SUCCESS) return "ok";
      if (r == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED) return "not_enrolled";
      return "none";
    }
    return c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_FINGERPRINT) ? "ok" : "none";
  }

  static KeyStore ks() throws Exception { KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null); return k; }

  static void makeKey() throws Exception {
    KeyGenParameterSpec.Builder b = new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
        .setKeySize(2048)
        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
        .setUserAuthenticationRequired(true)
        .setInvalidatedByBiometricEnrollment(true);
    if (Build.VERSION.SDK_INT >= 30) b.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG);
    KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore");
    g.initialize(b.build());
    g.generateKeyPair();
  }

  /** null = usable; otherwise why not */
  static String check(KeyStore k) {
    try {
      PrivateKey p = (PrivateKey) k.getKey(ALIAS, null);
      if (p == null) return "empty";
      Cipher c = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
      c.init(Cipher.DECRYPT_MODE, p, OAEP);
      return null;
    } catch (KeyPermanentlyInvalidatedException e) { return "invalidated"; }
    catch (Exception e) { return "error"; }
  }

  static void invalidate(Context c) {
    try { ks().deleteEntry(ALIAS); } catch (Exception ignored) {}
    prefs(c).edit().remove("blob").putBoolean("inval", true).apply();
  }

  /** Locks the secret (no prompt). ok | none | not_enrolled | invalidated | error:<reason> */
  static synchronized String seal(Context c, String secret) {
    if (secret == null || secret.isEmpty() || secret.length() > 4000) return "error:size";
    if (Build.VERSION.SDK_INT < 28) return "none";
    SharedPreferences sp = prefs(c);
    if (sp.getBoolean("inval", false)) return "invalidated";
    try {
      KeyStore k = ks();
      if (!k.containsAlias(ALIAS)) {
        String st = status(c);
        if (!"ok".equals(st)) return st;
        makeKey();
      } else {
        String why = check(k);
        if ("invalidated".equals(why)) { invalidate(c); return "invalidated"; }
      }
      PublicKey ksPub = k.getCertificate(ALIAS).getPublicKey();
      PublicKey pub = KeyFactory.getInstance(ksPub.getAlgorithm()).generatePublic(new X509EncodedKeySpec(ksPub.getEncoded()));
      byte[] aes = new byte[32], iv = new byte[12];
      SecureRandom r = new SecureRandom(); r.nextBytes(aes); r.nextBytes(iv);
      Cipher rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
      rsa.init(Cipher.ENCRYPT_MODE, pub, OAEP);
      byte[] wrapped = rsa.doFinal(aes);
      Cipher g = Cipher.getInstance("AES/GCM/NoPadding");
      g.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(aes, "AES"), new GCMParameterSpec(128, iv));
      byte[] ct = g.doFinal(secret.getBytes(StandardCharsets.UTF_8));
      java.util.Arrays.fill(aes, (byte) 0);
      ByteBuffer bb = ByteBuffer.allocate(2 + wrapped.length + iv.length + ct.length);
      bb.putShort((short) wrapped.length).put(wrapped).put(iv).put(ct);
      sp.edit().putString("blob", Base64.encodeToString(bb.array(), Base64.NO_WRAP)).apply();
      return "ok";
    } catch (java.security.InvalidAlgorithmParameterException e) {
      return "not_enrolled"; // no fingerprint saved, or no screen lock
    } catch (Exception e) {
      return "error:" + e.getClass().getSimpleName();
    }
  }

  /** yes | no: whether a locked sign-in is kept (an unusable one counts, so the page can explain it) */
  static String sealed(Context c) {
    SharedPreferences sp = prefs(c);
    return sp.contains("blob") || sp.getBoolean("inval", false) ? "yes" : "no";
  }

  static synchronized void clear(Context c) {
    try { ks().deleteEntry(ALIAS); } catch (Exception ignored) {}
    prefs(c).edit().clear().apply();
  }

  static void done(MainActivity a, String reqId, boolean ok, String code, String secret) {
    // the token goes back only to Buddy's own page
    if (secret != null && !a.onOurPage()) { secret = null; ok = false; code = "error"; }
    a.js("window.__buddyBioSecret&&__buddyBioSecret(" + JSONObject.quote(reqId) + "," + ok + "," + JSONObject.quote(code) + ","
        + (secret == null ? "null" : JSONObject.quote(secret)) + ")");
  }

  /** Must run on the main thread. */
  static void unseal(MainActivity a, String reqId, String title) {
    if (Build.VERSION.SDK_INT < 28) { done(a, reqId, false, "none", null); return; }
    SharedPreferences sp = prefs(a);
    if (sp.getBoolean("inval", false)) { done(a, reqId, false, "invalidated", null); return; }
    final byte[] blob;
    try {
      String s = sp.getString("blob", null);
      if (s == null) { done(a, reqId, false, "empty", null); return; }
      blob = Base64.decode(s, Base64.NO_WRAP);
    } catch (Exception e) { done(a, reqId, false, "empty", null); return; }
    final Cipher rsa;
    try {
      KeyStore k = ks();
      PrivateKey p = (PrivateKey) k.getKey(ALIAS, null);
      if (p == null) { sp.edit().remove("blob").apply(); done(a, reqId, false, "empty", null); return; }
      rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
      rsa.init(Cipher.DECRYPT_MODE, p, OAEP);
    } catch (KeyPermanentlyInvalidatedException e) {
      invalidate(a); done(a, reqId, false, "invalidated", null); return;
    } catch (Exception e) { done(a, reqId, false, "error", null); return; }
    try {
      BiometricPrompt.Builder b = new BiometricPrompt.Builder(a)
          .setTitle(title == null || title.trim().isEmpty() ? "الدخول إلى Buddy" : title)
          .setSubtitle("استخدم بصمتك");
      if (Build.VERSION.SDK_INT >= 30) b.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG);
      if (Build.VERSION.SDK_INT >= 29) b.setConfirmationRequired(false);
      b.setNegativeButton("استخدم كلمة المرور", a.getMainExecutor(), (d, w) -> done(a, reqId, false, "cancel", null));
      b.build().authenticate(new BiometricPrompt.CryptoObject(rsa), new CancellationSignal(), a.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
        @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
          try {
            Cipher c = r.getCryptoObject() != null && r.getCryptoObject().getCipher() != null ? r.getCryptoObject().getCipher() : rsa;
            ByteBuffer bb = ByteBuffer.wrap(blob);
            int n = bb.getShort() & 0xffff;
            byte[] wrapped = new byte[n]; bb.get(wrapped);
            byte[] iv = new byte[12]; bb.get(iv);
            byte[] ct = new byte[bb.remaining()]; bb.get(ct);
            byte[] aes = c.doFinal(wrapped);
            Cipher g = Cipher.getInstance("AES/GCM/NoPadding");
            g.init(Cipher.DECRYPT_MODE, new SecretKeySpec(aes, "AES"), new GCMParameterSpec(128, iv));
            String secret = new String(g.doFinal(ct), StandardCharsets.UTF_8);
            java.util.Arrays.fill(aes, (byte) 0);
            done(a, reqId, true, "ok", secret);
          } catch (Exception e) { done(a, reqId, false, "error", null); }
        }
        @Override public void onAuthenticationError(int err, CharSequence msg) {
          String code;
          switch (err) {
            case BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT: case BiometricPrompt.BIOMETRIC_ERROR_LOCKOUT_PERMANENT: code = "lockout"; break;
            case BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED: case BiometricPrompt.BIOMETRIC_ERROR_CANCELED: code = "cancel"; break;
            case BiometricPrompt.BIOMETRIC_ERROR_HW_NOT_PRESENT: case BiometricPrompt.BIOMETRIC_ERROR_HW_UNAVAILABLE:
            case BiometricPrompt.BIOMETRIC_ERROR_NO_BIOMETRICS: code = "none"; break;
            default: code = err == 13 ? "cancel" : "error"; // 13 = the negative button on some phones
          }
          done(a, reqId, false, code, null);
        }
        // a finger that does not match: the prompt itself says so and lets the user try again
      });
    } catch (Exception e) { done(a, reqId, false, "error", null); }
  }
}
