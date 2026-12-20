package om.buddy.chat;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** 2.0.23: Buddy's own screen while the app can't be opened (no internet and nothing saved yet). It covers the web view,
 *  so the phone's "Webpage not available" page is never seen, and it tries again by itself. */
class OfflineView extends FrameLayout {
  final ImageView logo;
  final ProgressBar spin;
  final TextView title, sub, btn;

  OfflineView(Context c, boolean dark, Runnable retry) {
    super(c);
    int bg = dark ? 0xFF0A111C : 0xFFF5F8FC;
    int fg = dark ? 0xFFEAF1FA : 0xFF0E2A3F;
    int fg2 = dark ? 0xFF93A4BA : 0xFF5B6B7E;
    setBackgroundColor(bg);
    setClickable(true);
    setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

    LinearLayout col = new LinearLayout(c);
    col.setOrientation(LinearLayout.VERTICAL);
    col.setGravity(Gravity.CENTER_HORIZONTAL);
    int pad = dp(32);
    col.setPadding(pad, pad, pad, pad);

    logo = new ImageView(c);
    logo.setImageResource(R.mipmap.ic_launcher);
    col.addView(logo, new LinearLayout.LayoutParams(dp(96), dp(96)));

    spin = new ProgressBar(c);
    spin.setIndeterminate(true);
    LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(dp(28), dp(28));
    sp.topMargin = dp(22);
    col.addView(spin, sp);

    title = new TextView(c);
    title.setTextColor(fg);
    title.setTextSize(19);
    title.setTypeface(Typeface.DEFAULT_BOLD);
    title.setGravity(Gravity.CENTER);
    LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    tp.topMargin = dp(22);
    col.addView(title, tp);

    sub = new TextView(c);
    sub.setTextColor(fg2);
    sub.setTextSize(14);
    sub.setGravity(Gravity.CENTER);
    sub.setLineSpacing(0, 1.25f);
    LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    bp.topMargin = dp(8);
    col.addView(sub, bp);

    btn = new TextView(c);
    btn.setText("إعادة المحاولة");
    btn.setTextColor(Color.WHITE);
    btn.setTextSize(15);
    btn.setTypeface(Typeface.DEFAULT_BOLD);
    btn.setGravity(Gravity.CENTER);
    btn.setPadding(dp(28), dp(12), dp(28), dp(12));
    GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{0xFF1C7BC0, 0xFF7FA8FF});
    g.setCornerRadius(dp(24));
    btn.setBackground(g);
    btn.setOnClickListener(v -> retry.run());
    LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    rp.topMargin = dp(26);
    col.addView(btn, rp);

    addView(col, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    connecting();
  }

  /** while Buddy tries its saved copy or the network: logo and a small spinner only */
  void connecting() {
    spin.setVisibility(VISIBLE);
    title.setVisibility(GONE);
    sub.setVisibility(GONE);
    btn.setVisibility(GONE);
  }

  /** nothing could be opened: say why, keep trying by itself, and offer a retry button */
  void offline(boolean hasNetwork) {
    spin.setVisibility(GONE);
    title.setVisibility(VISIBLE);
    sub.setVisibility(VISIBLE);
    btn.setVisibility(VISIBLE);
    title.setText(hasNetwork ? "تعذّر الوصول إلى Buddy الآن" : "لا يوجد اتصال بالإنترنت");
    sub.setText(hasNetwork ? "الشبكة ضعيفة أو غير مستقرة.\nسيفتح Buddy تلقائياً عندما يتحسن الاتصال."
                           : "سيفتح Buddy تلقائياً فور عودة الاتصال.");
  }

  int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
