package om.buddy.chat;

import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.PowerManager;
import android.webkit.JavascriptInterface;

/** 2.0.27: hold the phone to your ear while a voice note plays, as on WhatsApp.
 *  The web page says when a voice note starts and stops (window.BuddyEar.start/stop). While one plays, the
 *  proximity sensor is watched. Near the ear: the screen turns off, so the cheek presses nothing, and the sound
 *  moves to the earpiece. Away from the ear: the screen comes back and the sound returns to the speaker.
 *  Nothing changes during a call, or when headphones or Bluetooth audio are connected. */
final class EarBridge implements SensorEventListener {
  final MainActivity a;
  final SensorManager sm;
  final Sensor prox;
  final AudioManager am;
  final PowerManager pm;
  PowerManager.WakeLock lock;
  boolean on, near, oldSpk;
  int oldMode = -2;

  EarBridge(MainActivity a) {
    this.a = a;
    sm = (SensorManager) a.getSystemService(MainActivity.SENSOR_SERVICE);
    prox = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_PROXIMITY);
    am = (AudioManager) a.getSystemService(MainActivity.AUDIO_SERVICE);
    pm = (PowerManager) a.getSystemService(MainActivity.POWER_SERVICE);
  }

  @JavascriptInterface public boolean ok() { return prox != null && am != null; }
  @JavascriptInterface public void start() { a.runOnUiThread(this::begin); }
  @JavascriptInterface public void stop() { a.runOnUiThread(this::end); }

  void begin() {
    if (on || prox == null || am == null || inCall()) return;
    on = true;
    try { sm.registerListener(this, prox, SensorManager.SENSOR_DELAY_NORMAL); } catch (Exception e) { on = false; }
  }

  void end() {
    if (!on) return;
    on = false;
    try { sm.unregisterListener(this); } catch (Exception ignored) { }
    setNear(false);
  }

  boolean inCall() {
    String s = a.bridge != null ? a.bridge.lastState : "none";
    return s != null && !s.equals("none");
  }

  boolean headset() {
    try {
      if (Build.VERSION.SDK_INT < 23) return am.isWiredHeadsetOn() || am.isBluetoothA2dpOn();
      for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
        int t = d.getType();
        if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            || t == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || t == AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            || (Build.VERSION.SDK_INT >= 26 && t == AudioDeviceInfo.TYPE_USB_HEADSET)
            || (Build.VERSION.SDK_INT >= 31 && t == AudioDeviceInfo.TYPE_BLE_HEADSET)) return true;
      }
    } catch (Exception ignored) { }
    return false;
  }

  @Override public void onSensorChanged(SensorEvent e) {
    if (!on || e == null || e.values == null || e.values.length == 0) return;
    float max = prox.getMaximumRange();
    boolean n = e.values[0] < Math.min(5f, max);
    if (n != near) setNear(n);
  }

  @Override public void onAccuracyChanged(Sensor s, int x) { }

  void setNear(boolean n) {
    if (n == near) return;
    if (n && (inCall() || headset())) return;
    near = n;
    if (n) {
      try {
        if (pm != null && pm.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) {
          lock = pm.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "buddy:ear");
          lock.acquire(10 * 60 * 1000L);
        }
      } catch (Exception ignored) { }
      try {
        oldMode = am.getMode();
        oldSpk = am.isSpeakerphoneOn();
        am.setMode(AudioManager.MODE_IN_COMMUNICATION);
        boolean set = false;
        if (Build.VERSION.SDK_INT >= 31) {
          for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
            if (d.getType() == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) { set = am.setCommunicationDevice(d); break; }
          }
        }
        if (!set) am.setSpeakerphoneOn(false);
      } catch (Exception ignored) { }
    } else {
      try { if (lock != null && lock.isHeld()) lock.release(); } catch (Exception ignored) { }
      lock = null;
      try {
        if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice();
        am.setSpeakerphoneOn(oldSpk);
        if (oldMode != -2 && !inCall()) am.setMode(oldMode);
        oldMode = -2;
      } catch (Exception ignored) { }
    }
    a.js("window.BuddyEarIn&&BuddyEarIn(" + n + ")");
  }
}
