package io.github.neah4ha.ember;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.util.LruCache;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LibraryActivity extends Activity {

    private static final int REQ_FOLDER = 1, REQ_FILE = 2;

    private GridView grid;
    private View empty;
    private TextView status;
    private final ArrayList<Library.Book> books = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final LruCache<String, Bitmap> covers = new LruCache<String, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private boolean scanning;
    private String shelfId = Library.ALL;
    private TextView libTitle, emptyTitle, emptyMsg;
    private Adapter adapter;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        setContentView(R.layout.activity_library);
        View root = findViewById(R.id.root);
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                v.setPadding(i.left, i.top, i.right, 0);
                grid.setPadding(grid.getPaddingLeft(), grid.getPaddingTop(), grid.getPaddingRight(), i.bottom + dp(16));
            } else {
                v.setPadding(ins.getSystemWindowInsetLeft(), ins.getSystemWindowInsetTop(), ins.getSystemWindowInsetRight(), 0);
                grid.setPadding(grid.getPaddingLeft(), grid.getPaddingTop(), grid.getPaddingRight(), ins.getSystemWindowInsetBottom() + dp(16));
            }
            return ins;
        });
        boolean night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        if (!night) {
            if (Build.VERSION.SDK_INT >= 30) {
                if (getWindow().getInsetsController() != null) getWindow().getInsetsController().setSystemBarsAppearance(
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            } else if (Build.VERSION.SDK_INT >= 26) {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
            } else if (Build.VERSION.SDK_INT >= 23) {
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
            }
        }

        grid = findViewById(R.id.grid);
        empty = findViewById(R.id.empty);
        status = findViewById(R.id.status);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> open(books.get(pos)));
        grid.setOnItemLongClickListener((p, v, pos, id) -> { bookMenu(books.get(pos)); return true; });
        findViewById(R.id.btn_folder).setOnClickListener(v -> pickFolder());
        findViewById(R.id.btn_empty_folder).setOnClickListener(v -> pickFolder());
        findViewById(R.id.btn_file).setOnClickListener(v -> pickFile());
        findViewById(R.id.btn_refresh).setOnClickListener(v -> scan(null));
        libTitle = findViewById(R.id.lib_title);
        emptyTitle = findViewById(R.id.empty_title);
        emptyMsg = findViewById(R.id.empty_msg);
        libTitle.setOnClickListener(v -> libraryMenu());
        shelfId = Library.get(this).current(); // reopen the library you were last in
        scan(null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void refresh() {
        Library lib = Library.get(this);
        if (!Library.ALL.equals(shelfId) && lib.shelf(shelfId) == null) shelfId = Library.ALL;
        Library.Shelf shelf = lib.shelf(shelfId);
        libTitle.setText((shelf == null ? "All books" : shelf.name) + "  ▾");
        List<Library.Book> l = lib.sorted(shelfId);
        books.clear();
        books.addAll(l);
        adapter.notifyDataSetChanged();
        boolean none = books.isEmpty();
        if (shelf == null) {
            emptyTitle.setText("Your books, read right where they are");
            emptyMsg.setText("Pick the folder that holds your EPUB files. Nothing is uploaded or copied, and new books in that folder show up automatically.");
        } else {
            emptyTitle.setText("“" + shelf.name + "” is empty");
            emptyMsg.setText("Choose a folder for this library, add EPUB files with +, or long-press a book in All books and pick Libraries.");
        }
        empty.setVisibility(none && !scanning ? View.VISIBLE : View.GONE);
        grid.setVisibility(none ? View.GONE : View.VISIBLE);
    }

    private void scan(String newFolder) {
        if (scanning || Library.get(this).folders().isEmpty()) return;
        scanning = true;
        status.setVisibility(View.VISIBLE);
        status.setText("Looking for books…");
        new Thread(() -> {
            Library.get(this).scan(() -> runOnUiThread(this::refresh), newFolder);
            runOnUiThread(() -> {
                scanning = false;
                status.setVisibility(View.GONE);
                refresh();
            });
        }, "scan").start();
    }

    private void open(Library.Book b) {
        Intent i = new Intent(this, ReaderActivity.class);
        i.setData(Uri.parse(b.uri));
        i.putExtra(ReaderActivity.EXTRA_KEY, b.key);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(i);
    }

    // ---------------------------------------------------------------- libraries

    private void switchTo(String id) {
        shelfId = id;
        Library.get(this).setCurrent(id);
        refresh();
        grid.setSelection(0);
    }

    private void libraryMenu() {
        Library lib = Library.get(this);
        android.widget.PopupMenu pm = new android.widget.PopupMenu(this, libTitle);
        List<Library.Shelf> shelves = lib.shelves();
        Menu m = pm.getMenu();
        m.add(0, 0, 0, mark("All books", Library.ALL) + "   " + lib.count(Library.ALL));
        for (int i = 0; i < shelves.size(); i++) {
            Library.Shelf s = shelves.get(i);
            m.add(0, i + 1, i + 1, mark(s.name, s.id) + "   " + lib.count(s.id));
        }
        m.add(1, 1000, 1000, "＋  New library…");
        Library.Shelf cur = lib.shelf(shelfId);
        if (cur != null) {
            m.add(1, 1001, 1001, "Rename “" + cur.name + "”…");
            m.add(1, 1002, 1002, "Delete “" + cur.name + "”…");
        }
        pm.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 0) switchTo(Library.ALL);
            else if (id <= shelves.size()) switchTo(shelves.get(id - 1).id);
            else if (id == 1000) nameDialog("New library", "", name -> switchTo(Library.get(this).createShelf(name).id));
            else if (id == 1001 && cur != null) nameDialog("Rename library", cur.name, name -> {
                Library.get(this).renameShelf(cur.id, name);
                refresh();
            });
            else if (id == 1002 && cur != null) new AlertDialog.Builder(this)
                    .setTitle("Delete “" + cur.name + "”?")
                    .setMessage("Only the library is deleted. Its books stay in All books, and the files on your phone are untouched.")
                    .setPositiveButton("Delete", (d, w) -> {
                        Library.get(this).deleteShelf(cur.id);
                        switchTo(Library.ALL);
                    })
                    .setNegativeButton("Cancel", null).show();
            return true;
        });
        pm.show();
    }

    private String mark(String name, String id) {
        return (id.equals(shelfId) ? "✓  " : "     ") + name;
    }

    interface NameCb { void on(String name); }

    private void nameDialog(String title, String initial, NameCb cb) {
        android.widget.EditText et = new android.widget.EditText(this);
        et.setSingleLine(true);
        et.setHint("e.g. Novels, Manga, Study");
        et.setText(initial);
        et.setSelection(initial.length());
        android.widget.FrameLayout box = new android.widget.FrameLayout(this);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(et);
        AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(box)
                .setPositiveButton("Save", (x, y) -> {
                    String n = et.getText().toString().trim();
                    if (!n.isEmpty()) cb.on(n);
                })
                .setNegativeButton("Cancel", null).create();
        if (d.getWindow() != null) d.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
        d.show();
        et.requestFocus();
    }

    /** Tick the libraries a book belongs to. */
    private void chooseLibraries(Library.Book b) {
        Library lib = Library.get(this);
        List<Library.Shelf> shelves = lib.shelves();
        if (shelves.isEmpty()) {
            nameDialog("New library", "", name -> {
                Library.Shelf s = Library.get(this).createShelf(name);
                Library.get(this).setInShelf(b, s.id, true);
                Toast.makeText(this, "Added to “" + name + "”", Toast.LENGTH_SHORT).show();
                refresh();
            });
            return;
        }
        String[] names = new String[shelves.size()];
        boolean[] checked = new boolean[shelves.size()];
        for (int i = 0; i < names.length; i++) {
            names[i] = shelves.get(i).name;
            checked[i] = b.libs.contains(shelves.get(i).id);
        }
        new AlertDialog.Builder(this).setTitle("Libraries for “" + b.title + "”")
                .setMultiChoiceItems(names, checked, (d, i, on) -> checked[i] = on)
                .setPositiveButton("Done", (d, w) -> {
                    for (int i = 0; i < names.length; i++) Library.get(this).setInShelf(b, shelves.get(i).id, checked[i]);
                    refresh();
                })
                .setNeutralButton("New library…", (d, w) -> nameDialog("New library", "", name -> {
                    Library.Shelf s = Library.get(this).createShelf(name);
                    Library.get(this).setInShelf(b, s.id, true);
                    refresh();
                }))
                .setNegativeButton("Cancel", null).show();
    }

    private void bookMenu(Library.Book b) {
        Library.Shelf cur = Library.get(this).shelf(shelfId);
        ArrayList<String> items = new ArrayList<>();
        items.add("Read");
        items.add("Libraries…");
        if (cur != null) items.add("Remove from “" + cur.name + "”");
        items.add("Remove from app");
        items.add("Details");
        new AlertDialog.Builder(this)
                .setTitle(b.title + "  ·  " + Math.round(b.progress * 100) + "%")
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    String it = items.get(w);
                    if (it.equals("Read")) open(b);
                    else if (it.equals("Libraries…")) chooseLibraries(b);
                    else if (it.startsWith("Remove from “") && cur != null) {
                        Library.get(this).setInShelf(b, cur.id, false);
                        refresh();
                    } else if (it.equals("Remove from app")) {
                        Library.get(this).remove(b);
                        covers.remove(b.key);
                        refresh();
                        Toast.makeText(this, "Removed (the file on your phone is untouched)", Toast.LENGTH_LONG).show();
                    } else if (it.equals("Details")) {
                        new AlertDialog.Builder(this).setTitle(b.title)
                                .setMessage((b.author.isEmpty() ? "" : b.author + "\n") + Math.round(b.progress * 100) + "% read\n\n" + Uri.decode(b.uri))
                                .setPositiveButton("OK", null).show();
                    }
                }).show();
    }

    @SuppressWarnings("deprecation")
    private void pickFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, "No file manager available", Toast.LENGTH_LONG).show();
        }
    }

    @SuppressWarnings("deprecation")
    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/epub+zip", "application/octet-stream", "application/zip"});
        i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_FILE);
        } catch (Exception e) {
            Toast.makeText(this, "No file manager available", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null) return;
        if (req == REQ_FOLDER && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            Library.get(this).addFolder(tree, shelfId);
            scan(tree.toString());
        } else if (req == REQ_FILE) {
            ArrayList<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int k = 0; k < data.getClipData().getItemCount(); k++) uris.add(data.getClipData().getItemAt(k).getUri());
            } else if (data.getData() != null) uris.add(data.getData());
            for (Uri u : uris) {
                try {
                    getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                }
            }
            status.setVisibility(View.VISIBLE);
            status.setText("Adding…");
            new Thread(() -> {
                int ok = 0;
                for (Uri u : uris) if (Library.get(this).addFile(u, shelfId) != null) ok++;
                final int added = ok;
                runOnUiThread(() -> {
                    status.setVisibility(View.GONE);
                    refresh();
                    if (added < uris.size()) Toast.makeText(this, (uris.size() - added) + " file(s) could not be read as EPUB", Toast.LENGTH_LONG).show();
                });
            }, "add").start();
        }
    }

    private final class Adapter extends BaseAdapter {
        @Override public int getCount() { return books.size(); }
        @Override public Object getItem(int p) { return books.get(p); }
        @Override public long getItemId(int p) { return p; }

        @Override
        public View getView(int p, View cv, ViewGroup parent) {
            View v = cv != null ? cv : LayoutInflater.from(LibraryActivity.this).inflate(R.layout.item_book, parent, false);
            Library.Book b = books.get(p);
            CoverView cover = v.findViewById(R.id.cover);
            TextView title = v.findViewById(R.id.title), author = v.findViewById(R.id.author), prog = v.findViewById(R.id.progress);
            title.setText(b.title);
            author.setText(b.author);
            author.setVisibility(b.author.isEmpty() ? View.GONE : View.VISIBLE);
            prog.setText(b.opened == 0 ? "New" : Math.round(b.progress * 100) + "%");
            cover.setTag(b.key);
            Bitmap bm = covers.get(b.key);
            cover.set(bm, b.title, b.author);
            if (bm == null) {
                final String key = b.key;
                io.execute(() -> {
                    File f = Library.get(LibraryActivity.this).coverFile(key);
                    if (!f.exists()) return;
                    Bitmap d = BitmapFactory.decodeFile(f.getPath());
                    if (d == null) return;
                    runOnUiThread(() -> {
                        covers.put(key, d);
                        if (key.equals(cover.getTag())) {
                            Library.Book cur = null;
                            for (Library.Book x : books) if (x.key.equals(key)) cur = x;
                            if (cur != null) cover.set(d, cur.title, cur.author);
                        }
                    });
                });
            }
            return v;
        }
    }
}
