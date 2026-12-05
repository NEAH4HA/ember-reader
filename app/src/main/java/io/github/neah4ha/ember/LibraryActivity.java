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
        findViewById(R.id.btn_refresh).setOnClickListener(v -> scan());
        scan();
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
        List<Library.Book> l = Library.get(this).sorted();
        books.clear();
        books.addAll(l);
        adapter.notifyDataSetChanged();
        boolean none = books.isEmpty();
        empty.setVisibility(none && !scanning ? View.VISIBLE : View.GONE);
        grid.setVisibility(none ? View.GONE : View.VISIBLE);
    }

    private void scan() {
        if (scanning || Library.get(this).folders().isEmpty()) return;
        scanning = true;
        status.setVisibility(View.VISIBLE);
        status.setText("Looking for books…");
        new Thread(() -> {
            Library.get(this).scan(() -> runOnUiThread(this::refresh));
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

    private void bookMenu(Library.Book b) {
        new AlertDialog.Builder(this)
                .setTitle(b.title)
                .setMessage((b.author.isEmpty() ? "" : b.author + "\n") + Math.round(b.progress * 100) + "% read\n\n" + Uri.decode(b.uri))
                .setPositiveButton("Read", (d, w) -> open(b))
                .setNegativeButton("Remove from library", (d, w) -> {
                    Library.get(this).remove(b);
                    covers.remove(b.key);
                    refresh();
                    Toast.makeText(this, "Removed (the file on your phone is untouched)", Toast.LENGTH_LONG).show();
                })
                .show();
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
            Library.get(this).addFolder(tree);
            scan();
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
                for (Uri u : uris) if (Library.get(this).addFile(u) != null) ok++;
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
