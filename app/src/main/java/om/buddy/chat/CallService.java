package om.buddy.chat;

import android.Manifest;
import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Keeps the microphone (and camera on video calls) working while a call goes on in the background. */
public class CallService extends Service {
  static final int ID = 4343;

  static void start(Context c, boolean video, String name) {
    try {
      c.startService(new Intent(c, CallService.class).putExtra("video", video).putExtra("name", name));
    } catch (Exception e) { /* only allowed while Buddy is on screen */ }
  }

  static void stop(Context c) {
    try { c.stopService(new Intent(c, CallService.class)); } catch (Exception e) { }
  }

  @Override public int onStartCommand(Intent i, int flags, int startId) {
    boolean video = i != null && i.getBooleanExtra("video", false);
    String name = i == null ? null : i.getStringExtra("name");
    PendingIntent open = PendingIntent.getActivity(this, 11, Notifier.appIntent(this, null, null, null), Notifier.PI);
    Notification n = Notifier.builder(this, Notifier.CH_ONGOING)
        .setContentTitle(name == null || name.isEmpty() ? "مكالمة جارية" : "مكالمة جارية مع " + name)
        .setContentText("اضغط للعودة إلى المكالمة").setOngoing(true).setContentIntent(open)
        .setCategory(Notification.CATEGORY_CALL).build();
    try {
      if (Build.VERSION.SDK_INT >= 30) {
        int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        if (video && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
          type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA;
        try { startForeground(ID, n, type); }
        catch (Exception e) { startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); }
      } else startForeground(ID, n);
    } catch (Exception e) { stopSelf(); }
    return START_NOT_STICKY;
  }

  @Override public IBinder onBind(Intent i) { return null; }
}
