package om.buddy.chat;

import android.webkit.JavascriptInterface;

/** 2.0.20: the web page says when Buddy's camera is open (window.BuddyNativeVolume.setCapture), so the phone's
 *  volume buttons take the photo or video only then. Everywhere else they change the volume as usual. */
final class VolumeBridge {
  final MainActivity a;
  VolumeBridge(MainActivity a) { this.a = a; }
  @JavascriptInterface public void setCapture(boolean on) { a.volCapture = on; }
}
