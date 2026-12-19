package om.buddy.chat;

import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** 2.0.21: content shared to Buddy from another app (Android's Share menu). The page reads it as window.BuddyShare:
 *  info() gives the text and the list of files, read(i, offset, len) gives a file in base64 pieces, done() clears it. */
final class ShareIn {
  static final long MAX = 200L * 1024 * 1024;
  final MainActivity a;
  String text = "", subject = "";
  final List<Uri> uris = new ArrayList<>();
  final List<JSONObject> meta = new ArrayList<>();
  int id;
  InputStream cur; int curI = -1; long curPos;

  ShareIn(MainActivity a) { this.a = a; }

  /** true when the intent was a share and has something in it */
  synchronized boolean take(Intent i) {
    if (i == null) return false;
    String act = i.getAction();
    if (!Intent.ACTION_SEND.equals(act) && !Intent.ACTION_SEND_MULTIPLE.equals(act)) return false;
    clear();
    CharSequence t = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
    text = t == null ? "" : t.toString();
    String s = i.getStringExtra(Intent.EXTRA_SUBJECT);
    subject = s == null ? "" : s;
    List<Uri> list = new ArrayList<>();
    try {
      if (Intent.ACTION_SEND.equals(act)) { Uri u = i.getParcelableExtra(Intent.EXTRA_STREAM); if (u != null) list.add(u); }
      else { ArrayList<Uri> l = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM); if (l != null) list.addAll(l); }
    } catch (Exception ignored) {}
    if (list.isEmpty() && i.getClipData() != null)
      for (int k = 0; k < i.getClipData().getItemCount(); k++) { Uri u = i.getClipData().getItemAt(k).getUri(); if (u != null) list.add(u); }
    ContentResolver cr = a.getContentResolver();
    for (Uri u : list) {
      if (uris.size() >= 10) break;
      if (!"content".equals(u.getScheme())) continue;   // never read the app's own files through a file:// link
      String name = "file", mime = i.getType();
      long size = -1;
      try (Cursor c = cr.query(u, null, null, null, null)) {
        if (c != null && c.moveToFirst()) {
          int n = c.getColumnIndex(OpenableColumns.DISPLAY_NAME), z = c.getColumnIndex(OpenableColumns.SIZE);
          if (n >= 0 && c.getString(n) != null) name = c.getString(n);
          if (z >= 0 && !c.isNull(z)) size = c.getLong(z);
        }
      } catch (Exception ignored) {}
      try { String m = cr.getType(u); if (m != null) mime = m; } catch (Exception ignored) {}
      try {
        JSONObject o = new JSONObject();
        o.put("name", name); o.put("mime", mime == null ? "" : mime); o.put("size", size);
        o.put("big", size > MAX);
        uris.add(u); meta.add(o);
      } catch (Exception ignored) {}
    }
    id++;
    return !text.isEmpty() || !uris.isEmpty();
  }

  synchronized void clear() {
    text = ""; subject = ""; uris.clear(); meta.clear();
    closeCur();
  }

  void closeCur() { try { if (cur != null) cur.close(); } catch (Exception ignored) {} cur = null; curI = -1; curPos = 0; }

  @JavascriptInterface public synchronized String info() {
    if (text.isEmpty() && uris.isEmpty()) return "";
    try {
      JSONObject o = new JSONObject();
      o.put("id", id); o.put("text", text); o.put("subject", subject);
      JSONArray f = new JSONArray(); for (JSONObject m : meta) f.put(m);
      o.put("files", f);
      return o.toString();
    } catch (Exception e) { return ""; }
  }

  /** a piece of file i, starting at off (pieces are read in order); "" at the end, "err:..." on a problem */
  @JavascriptInterface public synchronized String read(int i, double offD, int len) {
    long off = (long) offD;
    if (i < 0 || i >= uris.size()) return "err:index";
    try {
      if (meta.get(i).optBoolean("big")) return "err:big";
      if (curI != i || off != curPos || cur == null) {
        closeCur();
        if (off != 0) return "err:order";
        cur = a.getContentResolver().openInputStream(uris.get(i));
        if (cur == null) return "err:open";
        curI = i; curPos = 0;
      }
      len = Math.max(1024, Math.min(len, 1024 * 1024));
      byte[] b = new byte[len]; int got = 0;
      while (got < len) { int r = cur.read(b, got, len - got); if (r < 0) break; got += r; }
      if (got <= 0) { closeCur(); return ""; }
      curPos += got;
      if (curPos > MAX) { closeCur(); return "err:big"; }
      return Base64.encodeToString(b, 0, got, Base64.NO_WRAP);
    } catch (Exception e) { closeCur(); return "err:" + e.getClass().getSimpleName(); }
  }

  @JavascriptInterface public void done() { clear(); }
}
