package io.github.neah4ha.ember;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.UriPermission;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The list of books on this phone. Stores only metadata + a cover thumbnail, never the book. */
public final class Library {

    public static final class Book {
        public String key, uri, title, author;
        public long added, opened;
        public float progress;

        JSONObject json() throws Exception {
            return new JSONObject().put("key", key).put("uri", uri).put("title", title).put("author", author)
                    .put("added", added).put("opened", opened).put("progress", (double) progress);
        }

        static Book from(JSONObject o) {
            Book b = new Book();
            b.key = o.optString("key");
            b.uri = o.optString("uri");
            b.title = o.optString("title");
            b.author = o.optString("author");
            b.added = o.optLong("added");
            b.opened = o.optLong("opened");
            b.progress = (float) o.optDouble("progress", 0);
            return b;
        }
    }

    private static Library inst;
    private final Context app;
    private final File file, coverDir;
    private final ArrayList<Book> books = new ArrayList<>();

    public static synchronized Library get(Context c) {
        if (inst == null) inst = new Library(c.getApplicationContext());
        return inst;
    }

    private Library(Context app) {
        this.app = app;
        file = new File(app.getFilesDir(), "library.json");
        coverDir = new File(app.getFilesDir(), "covers");
        //noinspection ResultOfMethodCallIgnored
        coverDir.mkdirs();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] b = new byte[(int) file.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            JSONArray a = new JSONArray(new String(b, 0, off, "UTF-8"));
            for (int i = 0; i < a.length(); i++) books.add(Book.from(a.getJSONObject(i)));
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            JSONArray a = new JSONArray();
            for (Book b : books) a.put(b.json());
            File tmp = new File(file.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(a.toString().getBytes("UTF-8"));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(file);
        } catch (Exception ignored) {
        }
    }

    public synchronized List<Book> sorted() {
        ArrayList<Book> l = new ArrayList<>(books);
        Collections.sort(l, (x, y) -> {
            long a = Math.max(x.opened, x.added), b = Math.max(y.opened, y.added);
            return Long.compare(b, a);
        });
        return l;
    }

    public synchronized Book byKey(String key) {
        for (Book b : books) if (b.key.equals(key)) return b;
        return null;
    }

    private Book byUri(String uri) {
        for (Book b : books) if (b.uri.equals(uri)) return b;
        return null;
    }

    public File coverFile(String key) {
        return new File(coverDir, key + ".jpg");
    }

    public synchronized void remove(Book b) {
        books.remove(b);
        //noinspection ResultOfMethodCallIgnored
        coverFile(b.key).delete();
        app.getSharedPreferences("pos", 0).edit().remove(b.key).apply();
        save();
    }

    public synchronized void setProgress(String key, float p) {
        Book b = byKey(key);
        if (b == null) return;
        b.progress = p;
        b.opened = System.currentTimeMillis();
        save();
    }

    /** Called by the reader once a book is open. Returns its library entry. */
    public synchronized Book onOpened(Uri uri, Epub e) {
        String key = e.key();
        Book b = byKey(key);
        boolean persistent = isPersistent(uri);
        if (b == null) {
            b = new Book();
            b.key = key;
            b.uri = uri.toString();
            b.added = System.currentTimeMillis();
            fill(b, e, uri);
            books.add(b);
        } else if (!b.uri.equals(uri.toString()) && (persistent || !isPersistent(Uri.parse(b.uri)))) {
            b.uri = uri.toString();
        }
        b.opened = System.currentTimeMillis();
        save();
        return b;
    }

    private void fill(Book b, Epub e, Uri uri) {
        b.title = e.title.isEmpty() ? displayName(uri) : e.title;
        b.author = e.author;
        File cf = coverFile(b.key);
        if (!cf.exists()) {
            Bitmap bm = e.coverThumb(360);
            if (bm != null) {
                try (FileOutputStream out = new FileOutputStream(cf)) {
                    bm.compress(Bitmap.CompressFormat.JPEG, 85, out);
                } catch (Exception ignored) {
                }
                bm.recycle();
            }
        }
    }

    private String displayName(Uri uri) {
        String name = uri.getLastPathSegment();
        try (Cursor c = app.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (Exception ignored) {
        }
        if (name == null) name = "Untitled";
        int slash = name.lastIndexOf('/');
        if (slash >= 0) name = name.substring(slash + 1);
        if (name.toLowerCase(Locale.ROOT).endsWith(".epub")) name = name.substring(0, name.length() - 5);
        return name;
    }

    private boolean isPersistent(Uri uri) {
        if (!"content".equals(uri.getScheme())) return true;
        String s = uri.toString();
        for (String f : folders()) if (s.startsWith(f + "/document/")) return true;
        for (UriPermission p : app.getContentResolver().getPersistedUriPermissions()) {
            if (p.getUri().equals(uri)) return true;
        }
        return false;
    }

    /** Add one file (from the picker). Returns its key or null. */
    public String addFile(Uri uri) {
        synchronized (this) {
            Book existing = byUri(uri.toString());
            if (existing != null) return existing.key;
        }
        try (Epub e = Epub.open(app, uri, false)) {
            synchronized (this) {
                String key = e.key();
                Book b = byKey(key);
                if (b == null) {
                    b = new Book();
                    b.key = key;
                    b.added = System.currentTimeMillis();
                    b.uri = uri.toString();
                    fill(b, e, uri);
                    books.add(b);
                } else {
                    b.uri = uri.toString();
                }
                save();
                return key;
            }
        } catch (Exception ex) {
            return null;
        }
    }

    // ---------------------------------------------------------------- folders

    private SharedPreferences prefs() {
        return app.getSharedPreferences("library", 0);
    }

    public Set<String> folders() {
        return new HashSet<>(prefs().getStringSet("folders", Collections.emptySet()));
    }

    public void addFolder(Uri tree) {
        Set<String> f = folders();
        f.add(tree.toString());
        prefs().edit().putStringSet("folders", f).apply();
    }

    public interface Progress {
        void update();
    }

    /** Find every .epub under the saved folders. Only new files are opened (for title/cover). */
    public void scan(Progress cb) {
        ContentResolver cr = app.getContentResolver();
        for (String f : folders()) {
            Uri tree = Uri.parse(f);
            ArrayList<Uri> found = new ArrayList<>();
            try {
                walk(cr, tree, DocumentsContract.getTreeDocumentId(tree), found, 0);
            } catch (Exception e) {
                continue; // permission lost or folder gone: leave its books alone
            }
            HashSet<String> foundSet = new HashSet<>();
            for (Uri u : found) foundSet.add(u.toString());
            synchronized (this) {
                boolean changed = false;
                String prefix = f + "/document/";
                for (int i = books.size() - 1; i >= 0; i--) {
                    Book b = books.get(i);
                    if (b.uri.startsWith(prefix) && !foundSet.contains(b.uri)) {
                        books.remove(i);
                        changed = true;
                    }
                }
                if (changed) save();
            }
            if (cb != null) cb.update();
            for (Uri u : found) {
                synchronized (this) {
                    if (byUri(u.toString()) != null) continue;
                }
                if (addFile(u) != null && cb != null) cb.update();
            }
        }
    }

    private void walk(ContentResolver cr, Uri tree, String docId, List<Uri> out, int depth) {
        if (depth > 10) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        ArrayList<String> dirs = new ArrayList<>();
        try (Cursor c = cr.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext()) {
                String id = c.getString(0), name = c.getString(1), mime = c.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (name == null || !name.startsWith(".")) dirs.add(id);
                } else if ((name != null && name.toLowerCase(Locale.ROOT).endsWith(".epub"))
                        || "application/epub+zip".equals(mime)) {
                    out.add(DocumentsContract.buildDocumentUriUsingTree(tree, id));
                }
            }
        }
        for (String d : dirs) walk(cr, tree, d, out, depth + 1);
    }
}
