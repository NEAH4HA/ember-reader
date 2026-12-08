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
        /** Ids of the user's libraries this book is in ("All books" holds everything). */
        public final HashSet<String> libs = new HashSet<>();

        JSONObject json() throws Exception {
            JSONArray l = new JSONArray();
            for (String id : libs) l.put(id);
            return new JSONObject().put("key", key).put("uri", uri).put("title", title).put("author", author)
                    .put("added", added).put("opened", opened).put("progress", (double) progress).put("libs", l);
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
            JSONArray l = o.optJSONArray("libs");
            if (l != null) for (int i = 0; i < l.length(); i++) b.libs.add(l.optString(i));
            return b;
        }
    }

    /** A user library: a name and the folders it watches. */
    public static final class Shelf {
        public String id, name;
        public final ArrayList<String> folders = new ArrayList<>();
    }

    /** Id of the built-in "All books" library. */
    public static final String ALL = "";

    private static Library inst;
    private final ArrayList<Shelf> shelves = new ArrayList<>();
    private File shelfFile;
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
        shelfFile = new File(app.getFilesDir(), "libraries.json");
        try (FileInputStream in = new FileInputStream(shelfFile)) {
            byte[] b = new byte[(int) shelfFile.length()];
            int off = 0, n;
            while (off < b.length && (n = in.read(b, off, b.length - off)) > 0) off += n;
            JSONArray a = new JSONArray(new String(b, 0, off, "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Shelf s = new Shelf();
                s.id = o.optString("id");
                s.name = o.optString("name");
                JSONArray f = o.optJSONArray("folders");
                if (f != null) for (int k = 0; k < f.length(); k++) s.folders.add(f.optString(k));
                shelves.add(s);
            }
        } catch (Exception ignored) {
        }
    }

    private void saveShelves() {
        try {
            JSONArray a = new JSONArray();
            for (Shelf s : shelves) {
                JSONArray f = new JSONArray();
                for (String x : s.folders) f.put(x);
                a.put(new JSONObject().put("id", s.id).put("name", s.name).put("folders", f));
            }
            File tmp = new File(shelfFile.getPath() + ".tmp");
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(a.toString().getBytes("UTF-8"));
            }
            //noinspection ResultOfMethodCallIgnored
            tmp.renameTo(shelfFile);
        } catch (Exception ignored) {
        }
    }

    // ---------------------------------------------------------------- libraries (shelves)

    public synchronized List<Shelf> shelves() {
        return new ArrayList<>(shelves);
    }

    public synchronized Shelf shelf(String id) {
        for (Shelf s : shelves) if (s.id.equals(id)) return s;
        return null;
    }

    public synchronized Shelf createShelf(String name) {
        Shelf s = new Shelf();
        s.id = Long.toString(System.currentTimeMillis(), 36);
        s.name = name;
        shelves.add(s);
        saveShelves();
        return s;
    }

    public synchronized void renameShelf(String id, String name) {
        Shelf s = shelf(id);
        if (s == null) return;
        s.name = name;
        saveShelves();
    }

    /** Deletes the library only: its books stay in "All books" and its folders keep being watched there. */
    public synchronized void deleteShelf(String id) {
        Shelf s = shelf(id);
        if (s == null) return;
        Set<String> global = globalFolders();
        global.addAll(s.folders);
        prefs().edit().putStringSet("folders", global).apply();
        shelves.remove(s);
        for (Book b : books) b.libs.remove(id);
        saveShelves();
        save();
    }

    public synchronized void setInShelf(Book b, String id, boolean in) {
        if (ALL.equals(id)) return;
        if (in) b.libs.add(id);
        else b.libs.remove(id);
        save();
    }

    public synchronized int count(String id) {
        if (ALL.equals(id)) return books.size();
        int n = 0;
        for (Book b : books) if (b.libs.contains(id)) n++;
        return n;
    }

    /** The library shown when the app opens: the last one picked. */
    public String current() {
        String id = prefs().getString("current", ALL);
        return ALL.equals(id) || shelf(id) != null ? id : ALL;
    }

    public void setCurrent(String id) {
        prefs().edit().putString("current", id).apply();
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

    public synchronized List<Book> sorted(String shelfId) {
        ArrayList<Book> l = new ArrayList<>();
        for (Book b : books) if (ALL.equals(shelfId) || b.libs.contains(shelfId)) l.add(b);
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

    /** Add one file (from the picker) to the app and, unless ALL, to a library. Returns its key or null. */
    public String addFile(Uri uri, String shelfId) {
        String key = addFile(uri);
        if (key != null && !ALL.equals(shelfId)) {
            synchronized (this) {
                Book b = byKey(key);
                if (b != null && b.libs.add(shelfId)) save();
            }
        }
        return key;
    }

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

    /** Folders added while "All books" was selected. */
    private Set<String> globalFolders() {
        return new HashSet<>(prefs().getStringSet("folders", Collections.emptySet()));
    }

    /** Every watched folder, from "All books" and from each library. */
    public synchronized Set<String> folders() {
        Set<String> f = globalFolders();
        for (Shelf s : shelves) f.addAll(s.folders);
        return f;
    }

    /** Watch a folder; its books go into the given library (or only "All books"). */
    public synchronized void addFolder(Uri tree, String shelfId) {
        Shelf s = shelf(shelfId);
        if (s == null) {
            Set<String> f = globalFolders();
            f.add(tree.toString());
            prefs().edit().putStringSet("folders", f).apply();
        } else if (!s.folders.contains(tree.toString())) {
            s.folders.add(tree.toString());
            saveShelves();
        }
    }

    public interface Progress {
        void update();
    }

    /**
     * Find every .epub under the watched folders. Only new files are opened (for title/cover).
     * Newly found books join the libraries watching that folder; when a folder was just added
     * (newFolder), all of its books join them, including ones already in the app.
     */
    public void scan(Progress cb, String newFolder) {
        ContentResolver cr = app.getContentResolver();
        for (String f : folders()) {
            ArrayList<String> owners = new ArrayList<>();
            synchronized (this) {
                for (Shelf s : shelves) if (s.folders.contains(f)) owners.add(s.id);
            }
            boolean assignAll = f.equals(newFolder);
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
                boolean isNew;
                synchronized (this) {
                    isNew = byUri(u.toString()) == null;
                }
                if (!isNew && !assignAll) continue;
                String key = addFile(u);
                if (key == null) continue;
                synchronized (this) {
                    Book b = byKey(key);
                    if (b != null && b.libs.addAll(owners)) save();
                }
                if (cb != null) cb.update();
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
