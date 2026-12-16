package om.buddy.chat;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Incoming call screen that shows over the lock screen and turns the screen on. */
public class CallActivity extends Activity {
  static CallActivity instance;
  final Handler h = new Handler(Looper.getMainLooper());
  String id, hash, from;

  @Override protected void onCreate(Bundle b) {
    super.onCreate(b);
    instance = this;
    if (Build.VERSION.SDK_INT >= 27) { setShowWhenLocked(true); setTurnScreenOn(true); }
    else getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    show(getIntent());
  }

  @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); show(i); }

  void show(Intent i) {
    id = i.getStringExtra("id");
    hash = i.getStringExtra("hash");
    from = i.getStringExtra("from");
    String name = i.getStringExtra("name");
    boolean video = i.getBooleanExtra("video", false);
    float dp = getResources().getDisplayMetrics().density;

    LinearLayout root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setGravity(Gravity.CENTER_HORIZONTAL);
    root.setPadding((int) (24 * dp), (int) (96 * dp), (int) (24 * dp), (int) (72 * dp));
    root.setBackgroundColor(0xFF0E2A3F);

    TextView what = text(video ? "🎥 مكالمة فيديو واردة" : "📞 مكالمة صوتية واردة", 18, false);
    TextView who = text(name == null || name.isEmpty() ? "Buddy" : name, 34, true);
    who.setPadding(0, (int) (16 * dp), 0, 0);
    TextView app = text("Buddy", 15, false);
    app.setAlpha(0.6f);
    root.addView(what);
    root.addView(who);
    root.addView(app);

    View space = new View(this);
    root.addView(space, new LinearLayout.LayoutParams(1, 0, 1f));

    LinearLayout row = new LinearLayout(this);
    row.setGravity(Gravity.CENTER);
    Button no = round("رفض", 0xFFE53935, dp);
    Button yes = round("ردّ", 0xFF43A047, dp);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (84 * dp), (int) (84 * dp));
    lp.setMargins((int) (36 * dp), 0, (int) (36 * dp), 0);
    row.addView(no, lp);
    row.addView(yes, lp);
    root.addView(row);
    setContentView(root);

    no.setOnClickListener(v -> { CallReceiver.decline(getApplicationContext(), id, from); finish(); });
    yes.setOnClickListener(v -> answer());
    h.removeCallbacksAndMessages(null);
    h.postDelayed(() -> { Notifier.cancelCall(this); finish(); }, 45000);
  }

  void answer() {
    Runnable go = () -> {
      Notifier.cancelCall(this);
      startActivity(Notifier.appIntent(this, hash, "answer", id));
      finish();
    };
    KeyguardManager km = getSystemService(KeyguardManager.class);
    if (Build.VERSION.SDK_INT >= 26 && km != null && km.isKeyguardLocked()) {
      km.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
        @Override public void onDismissSucceeded() { go.run(); }
      });
    } else go.run();
  }

  TextView text(String s, int sp, boolean bold) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(sp);
    t.setTextColor(0xFFFFFFFF);
    t.setGravity(Gravity.CENTER);
    if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
    return t;
  }

  Button round(String s, int color, float dp) {
    Button b = new Button(this);
    b.setText(s);
    b.setTextColor(0xFFFFFFFF);
    b.setTextSize(17);
    b.setAllCaps(false);
    GradientDrawable g = new GradientDrawable();
    g.setShape(GradientDrawable.OVAL);
    g.setColor(color);
    b.setBackground(g);
    return b;
  }

  static void close() {
    CallActivity a = instance;
    if (a != null) a.runOnUiThread(a::finish);
  }

  @Override protected void onDestroy() {
    h.removeCallbacksAndMessages(null);
    if (instance == this) instance = null;
    super.onDestroy();
  }
}
