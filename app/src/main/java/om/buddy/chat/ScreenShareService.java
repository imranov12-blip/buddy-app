package om.buddy.chat;

import android.app.Activity;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;

/** Screen sharing in a video call (web app 1.0.126 and later). Android's WebView cannot capture the screen, so this service does:
 *  after the person agrees in Android's own prompt, it captures the screen (longest side up to 1280 px, about 8 pictures a second)
 *  and hands each picture to the page as window.__buddyScreen(reqId, 'frame', jpegBase64, w, h). Other events: start, stop, error.
 *  An ongoing notification with a Stop button shows while it runs. */
public class ScreenShareService extends Service {
  static final int ID = 4344;
  static final String STOP = "om.buddy.chat.SCREEN_STOP";
  static final int MAX = 1280;
  static final long GAP_MS = 125;

  static ScreenShareService running;

  String reqId = "";
  MediaProjection proj;
  VirtualDisplay vd;
  ImageReader reader;
  HandlerThread thread;
  Handler bg;
  final Handler main = new Handler(Looper.getMainLooper());
  volatile boolean sending = false;
  long lastAt = 0;
  int w, h, dpi;
  boolean stopped = false;

  /** After the consent prompt said yes. */
  static void begin(Context c, String reqId, int code, Intent data) {
    Intent i = new Intent(c, ScreenShareService.class).putExtra("req", reqId).putExtra("code", code).putExtra("data", data);
    if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
  }

  /** From the page: safe when nothing runs. */
  static void end(Context c) {
    ScreenShareService s = running;
    if (s != null) s.main.post(() -> s.finish(null, null));
  }

  static void event(String req, String ev, String data, int w, int h, Runnable after) {
    MainActivity a = MainActivity.current;
    String code = "window.__buddyScreen&&__buddyScreen(" + JSONObject.quote(req) + "," + JSONObject.quote(ev) + ","
        + (data == null ? "null" : "'" + data + "'") + "," + w + "," + h + ")";
    new Handler(Looper.getMainLooper()).post(() -> {
      if (a == null || a.web == null) { if (after != null) after.run(); return; }
      a.web.evaluateJavascript(code, v -> { if (after != null) after.run(); });
    });
  }

  @Override public int onStartCommand(Intent i, int flags, int startId) {
    if (i != null && STOP.equals(i.getAction())) { finish("stop", null); return START_NOT_STICKY; }
    // a new share replaces one still running
    if (running != null && running != this) running.finish("stop", null);
    running = this;
    reqId = i == null || i.getStringExtra("req") == null ? "" : i.getStringExtra("req");
    PendingIntent open = PendingIntent.getActivity(this, 12, Notifier.appIntent(this, null, null, null), Notifier.PI);
    PendingIntent stop = PendingIntent.getService(this, 13, new Intent(this, ScreenShareService.class).setAction(STOP), Notifier.PI);
    Notification n = Notifier.builder(this, Notifier.CH_ONGOING)
        .setContentTitle("Buddy يشارك شاشتك").setContentText("يرى الطرف الآخر في المكالمة ما على شاشتك")
        .setOngoing(true).setContentIntent(open)
        .addAction(new Notification.Action.Builder(null, "إيقاف المشاركة", stop).build()).build();
    try {
      if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
      else startForeground(ID, n);
    } catch (Exception e) { finish("error", "foreground"); return START_NOT_STICKY; }
    try {
      int code = i.getIntExtra("code", Activity.RESULT_CANCELED);
      Intent data = Build.VERSION.SDK_INT >= 33 ? i.getParcelableExtra("data", Intent.class) : i.getParcelableExtra("data");
      MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
      proj = m == null || data == null ? null : m.getMediaProjection(code, data);
      if (proj == null) { finish("error", "no permission"); return START_NOT_STICKY; }
      thread = new HandlerThread("buddy-screen"); thread.start();
      bg = new Handler(thread.getLooper());
      proj.registerCallback(new MediaProjection.Callback() {
        @Override public void onStop() { main.post(() -> finish("stop", null)); }
      }, main);
      size();
      reader = newReader();
      vd = proj.createVirtualDisplay("buddy-screen", w, h, dpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, bg);
      event(reqId, "start", null, w, h, null);
    } catch (Exception e) {
      finish("error", e.getClass().getSimpleName());
    }
    return START_NOT_STICKY;
  }

  void size() {
    DisplayMetrics dm = new DisplayMetrics();
    WindowManager wm = getSystemService(WindowManager.class);
    int sw, sh;
    if (Build.VERSION.SDK_INT >= 30) {
      android.graphics.Rect r = wm.getMaximumWindowMetrics().getBounds();
      sw = r.width(); sh = r.height();
      dpi = getResources().getDisplayMetrics().densityDpi;
    } else {
      wm.getDefaultDisplay().getRealMetrics(dm);
      sw = dm.widthPixels; sh = dm.heightPixels; dpi = dm.densityDpi;
    }
    double k = Math.min(1.0, (double) MAX / Math.max(sw, sh));
    w = Math.max(2, ((int) Math.round(sw * k)) & ~1);
    h = Math.max(2, ((int) Math.round(sh * k)) & ~1);
  }

  ImageReader newReader() {
    ImageReader r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 2);
    final int rw = w, rh = h;
    r.setOnImageAvailableListener(ir -> {
      Image img = null;
      try {
        img = ir.acquireLatestImage();
        if (img == null || stopped) return;
        long now = System.currentTimeMillis();
        if (sending || now - lastAt < GAP_MS) return;
        lastAt = now;
        Image.Plane p = img.getPlanes()[0];
        ByteBuffer buf = p.getBuffer();
        int ps = p.getPixelStride(), rs = p.getRowStride();
        int padW = rw + (rs - ps * rw) / ps;
        Bitmap full = Bitmap.createBitmap(padW, rh, Bitmap.Config.ARGB_8888);
        full.copyPixelsFromBuffer(buf);
        Bitmap bmp = padW == rw ? full : Bitmap.createBitmap(full, 0, 0, rw, rh);
        ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
        bmp.compress(Bitmap.CompressFormat.JPEG, 60, out);
        if (bmp != full) bmp.recycle();
        full.recycle();
        String b64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
        sending = true;
        event(reqId, "frame", b64, rw, rh, () -> sending = false);
      } catch (Exception e) {
        sending = false;
      } finally { if (img != null) img.close(); }
    }, bg);
    return r;
  }

  /** The screen turned: capture at the new size. */
  @Override public void onConfigurationChanged(Configuration c) {
    super.onConfigurationChanged(c);
    if (vd == null || stopped) return;
    int ow = w, oh = h;
    size();
    if (ow == w && oh == h) return;
    try {
      ImageReader old = reader;
      reader = newReader();
      vd.resize(w, h, dpi);
      vd.setSurface(reader.getSurface());
      if (old != null) old.close();
    } catch (Exception e) { finish("error", "rotate"); }
  }

  /** ev null: stopped by the page, nothing to tell it. */
  void finish(String ev, String why) {
    if (stopped) return;
    stopped = true;
    try { if (vd != null) vd.release(); } catch (Exception e) { }
    try { if (reader != null) reader.close(); } catch (Exception e) { }
    try { if (proj != null) proj.stop(); } catch (Exception e) { }
    try { if (thread != null) thread.quitSafely(); } catch (Exception e) { }
    vd = null; reader = null; proj = null;
    if (running == this) running = null;
    if (ev != null) event(reqId, ev, why == null ? null : why.replaceAll("[^A-Za-z0-9 _-]", ""), w, h, null);
    try { if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE); else stopForeground(true); } catch (Exception e) { }
    stopSelf();
  }

  @Override public void onDestroy() { finish(null, null); super.onDestroy(); }

  @Override public IBinder onBind(Intent i) { return null; }
}
