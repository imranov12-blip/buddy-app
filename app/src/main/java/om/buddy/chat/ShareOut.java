package om.buddy.chat;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import java.io.File;
import java.io.FileNotFoundException;

/** 2.0.22: hands a photo, video or file from a chat to another app through Android's share sheet.
 *  The page writes it into Buddy's own cache (share/), and other apps get read-only access to that one file. */
public final class ShareOut extends ContentProvider {
  static File dir(Context c) { File d = new File(c.getCacheDir(), "share"); if (!d.exists()) d.mkdirs(); return d; }
  static String authority(Context c) { return c.getPackageName() + ".shareout"; }
  static Uri uri(Context c, File f) { return new Uri.Builder().scheme("content").authority(authority(c)).appendPath(f.getName()).build(); }
  /** files shared more than a day ago are removed */
  static void tidy(Context c) {
    File[] fs = dir(c).listFiles(); if (fs == null) return;
    long old = System.currentTimeMillis() - 86400000L;
    for (File f : fs) if (f.lastModified() < old) f.delete();
  }
  File file(Uri u) throws FileNotFoundException {
    String n = u.getLastPathSegment();
    if (n == null || n.isEmpty() || n.contains("/") || n.contains("..")) throw new FileNotFoundException();
    File f = new File(dir(getContext()), n);
    if (!f.isFile()) throw new FileNotFoundException();
    return f;
  }
  static String mime(String name) {
    int i = name.lastIndexOf('.');
    String m = i < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(i + 1).toLowerCase());
    return m == null ? "application/octet-stream" : m;
  }
  @Override public boolean onCreate() { return true; }
  @Override public String getType(Uri u) { String n = u.getLastPathSegment(); return n == null ? null : mime(n); }
  @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
    if (mode != null && !mode.equals("r")) throw new FileNotFoundException("read only");
    return ParcelFileDescriptor.open(file(u), ParcelFileDescriptor.MODE_READ_ONLY);
  }
  @Override public Cursor query(Uri u, String[] proj, String sel, String[] args, String sort) {
    File f; try { f = file(u); } catch (FileNotFoundException e) { return null; }
    String[] cols = proj == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : proj;
    MatrixCursor c = new MatrixCursor(cols);
    Object[] row = new Object[cols.length];
    for (int i = 0; i < cols.length; i++) {
      if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName().replaceFirst("^\\d+_", "");
      else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
    }
    c.addRow(row);
    return c;
  }
  @Override public Uri insert(Uri u, ContentValues v) { return null; }
  @Override public int delete(Uri u, String s, String[] a) { return 0; }
  @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
