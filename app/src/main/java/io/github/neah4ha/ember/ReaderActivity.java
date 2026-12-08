package io.github.neah4ha.ember;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.JavascriptInterface;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;

public class ReaderActivity extends Activity {

    static final String HOST = "appassets.androidplatform.net";
    static final String EXTRA_KEY = "key";

    private FrameLayout root;
    private ReaderWebView web;
    private LinearLayout top, bottom, panelBody;
    private ScrollView panel;
    private TextView titleV, authorV, chapterV, pctV, backChip;
    private SeekBar seek;
    private ImageButton backBtn, bookmarkBtn, tocBtn, displayBtn, nightBtn;

    private Prefs prefs;
    private Epub epub;
    private String key;
    private long[] cum;
    private boolean uiShown, pageReady, seeking, havePos;
    private int linkDepth;

    // Bottom-edge swipes belong to the system (home / show bars), not to the book.
    private int edgeZone;
    private boolean edgeGesture;

    // Pinch to zoom = change the text size (the page re-flows; your paragraph stays put).
    private ScaleGestureDetector scaler;
    private boolean pinching;
    private int pinchStartSize;
    private float pinchScale = 1f;
    private long lastPinchApply;
    private TextView zoomHint;
    private final Runnable applyZoom = () -> {
        lastPinchApply = android.os.SystemClock.uptimeMillis();
        js("R.apply(" + prefs.toJs() + ")");
    };
    private final Runnable hideZoomHint = () -> zoomHint.animate().alpha(0).setDuration(250).start();

    // Dictionary / translation card
    private SheetView lookup;
    private LinearLayout lookupBody;
    private volatile String lastSelection = "";
    private String lookupText = "";
    private int lookupTab; // 0 = dictionary, 1 = translate
    private int lookupSeq;

    // Latest position reported by the page
    private int curS, curB;
    private float curO, curG;
    private String curT = "";

    private final Bridge bridge = new Bridge();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        Window w = getWindow();
        if (Build.VERSION.SDK_INT >= 30) w.setDecorFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        if (Build.VERSION.SDK_INT >= 29) {
            w.setNavigationBarContrastEnforced(false);
            w.setStatusBarContrastEnforced(false);
        }
        setContentView(R.layout.activity_reader);
        root = findViewById(R.id.root);
        web = findViewById(R.id.web);
        top = findViewById(R.id.top);
        bottom = findViewById(R.id.bottom);
        panel = findViewById(R.id.panel);
        lookup = findViewById(R.id.lookup);
        lookupBody = findViewById(R.id.lookup_body);
        lookup.setMaxFraction(0.5f);
        panelBody = findViewById(R.id.panel_body);
        titleV = findViewById(R.id.title);
        authorV = findViewById(R.id.author);
        chapterV = findViewById(R.id.chapter);
        pctV = findViewById(R.id.pct);
        backChip = findViewById(R.id.back_chip);
        seek = findViewById(R.id.seek);
        backBtn = findViewById(R.id.btn_back);
        bookmarkBtn = findViewById(R.id.btn_bookmark);
        tocBtn = findViewById(R.id.btn_toc);
        displayBtn = findViewById(R.id.btn_display);
        nightBtn = findViewById(R.id.btn_night);

        backBtn.setOnClickListener(v -> finish());
        tocBtn.setOnClickListener(v -> showContents(false));
        bookmarkBtn.setOnClickListener(v -> toggleBookmark());
        bookmarkBtn.setOnLongClickListener(v -> { showContents(true); return true; });
        displayBtn.setOnClickListener(v -> showPanel(true));
        nightBtn.setOnClickListener(v -> {
            prefs.night = !prefs.night;
            prefs.save();
            applyLook(true);
            Toast.makeText(this, prefs.night ? "Night light on" : "Night light off", Toast.LENGTH_SHORT).show();
        });
        backChip.setOnClickListener(v -> js("R.back()"));
        seek.setMax(1000);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (!user || epub == null) return;
                float g = p / 1000f;
                pctV.setText(pct(g));
                chapterV.setText(chapterTitle(spineAt(g)));
            }
            @Override public void onStartTrackingTouch(SeekBar s) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar s) {
                seeking = false;
                js("R.goFrac(" + (s.getProgress() / 1000f) + ")");
            }
        });

        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int t, l, r, nav;
            if (Build.VERSION.SDK_INT >= 30) {
                Insets bars = ins.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                t = bars.top; l = bars.left; r = bars.right; nav = bars.bottom;
            } else {
                t = ins.getStableInsetTop(); l = ins.getStableInsetLeft(); r = ins.getStableInsetRight();
                nav = ins.getStableInsetBottom();
            }
            int gesture = 0;
            if (Build.VERSION.SDK_INT >= 30) {
                gesture = ins.getInsetsIgnoringVisibility(WindowInsets.Type.mandatorySystemGestures()).bottom;
            } else if (Build.VERSION.SDK_INT >= 29) {
                gesture = ins.getMandatorySystemGestureInsets().bottom;
            }
            edgeZone = Math.max(Math.max(gesture, nav), dp(24)) + dp(8);
            lookup.setPadding(l, 0, r, nav);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) web.getLayoutParams();
            if (lp.topMargin != t || lp.leftMargin != l || lp.rightMargin != r) {
                lp.setMargins(l, t, r, 0);
                web.setLayoutParams(lp);
            }
            top.setPadding(l, t, r, 0);
            bottom.setPadding(l, 0, r, nav);
            panel.setPadding(l, 0, r, nav);
            ((FrameLayout.LayoutParams) backChip.getLayoutParams()).bottomMargin = nav + dp(20);
            return ins;
        });

        applyLook(false);
        setUi(false, false);

        Uri uri = getIntent().getData();
        if (uri == null) { finish(); return; }
        if (Intent.ACTION_VIEW.equals(getIntent().getAction())) {
            try {
                getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {
                // Not persistable: fine, it is still readable for this session.
            }
        }
        new Thread(() -> {
            try {
                Epub e = Epub.open(this, uri, true);
                Library.Book b = Library.get(this).onOpened(uri, e);
                runOnUiThread(() -> {
                    if (isDestroyed()) { e.close(); return; }
                    epub = e;
                    key = b.key;
                    titleV.setText(b.title);
                    authorV.setText(b.author);
                    authorV.setVisibility(TextUtils.isEmpty(b.author) ? View.GONE : View.VISIBLE);
                    cum = new long[e.sizes.length + 1];
                    for (int i = 0; i < e.sizes.length; i++) cum[i + 1] = cum[i] + e.sizes[i];
                    startWeb();
                });
            } catch (Exception ex) {
                runOnUiThread(() -> {
                    Toast.makeText(this, ex instanceof SecurityException || ex.getCause() instanceof SecurityException
                            ? "Ember lost access to this file. Add its folder in the Library (folder icon) for permanent access."
                            : "Can't open this book: " + ex.getMessage(), Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        }, "open-epub").start();
    }

    // ------------------------------------------------------------------ web view

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void startWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setDomStorageEnabled(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setMediaPlaybackRequiresUserGesture(true);
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) WebView.setWebContentsDebuggingEnabled(true);
        web.setVerticalScrollBarEnabled(true);
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // Select text, then choose: Copy, Dictionary or Translate.
        web.setSelectionActions((action, mode) -> selectionThen(t -> {
            mode.finish();
            if (action == R.id.menu_copy) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Ember Reader", t));
                js("window.getSelection().removeAllRanges()");
                if (Build.VERSION.SDK_INT < 33) Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show();
            } else {
                showLookup(t, action == R.id.menu_translate ? 1 : 0);
            }
        }));
        // A swipe that starts on the bottom edge is the system gesture (go home / reveal the
        // navigation bar). Don't let it fling the book: swallow the whole gesture.
        setupPinch();
        web.setOnTouchListener((v, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) edgeGesture = e.getY() >= v.getHeight() - edgeZone;
            if (edgeGesture) {
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) edgeGesture = false;
                return true;
            }
            scaler.onTouchEvent(e);
            if (a == MotionEvent.ACTION_POINTER_DOWN && !pinching) {
                // Second finger down: this is a pinch, not a scroll. Stop the page from scrolling.
                pinching = true;
                MotionEvent c = MotionEvent.obtain(e);
                c.setAction(MotionEvent.ACTION_CANCEL);
                web.onTouchEvent(c);
                c.recycle();
            }
            if (pinching) {
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) pinching = false;
                return true;
            }
            return false;
        });
        web.addJavascriptInterface(bridge, "Android");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                return serve(req.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                return true; // never navigate away from the reader page
            }
        });
        web.loadUrl("https://" + HOST + "/_app/index.html");
    }

    private void setupPinch() {
        zoomHint = new TextView(this);
        zoomHint.setTextSize(16);
        zoomHint.setPadding(dp(20), dp(10), dp(20), dp(10));
        zoomHint.setAlpha(0);
        zoomHint.setElevation(dp(8));
        FrameLayout.LayoutParams zl = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        root.addView(zoomHint, zl);

        scaler = new ScaleGestureDetector(this, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                pinchStartSize = prefs.size;
                pinchScale = 1f;
                GradientDrawable g = new GradientDrawable();
                g.setColor(prefs.fg());
                g.setCornerRadius(dp(24));
                zoomHint.setBackground(g);
                zoomHint.setTextColor(prefs.bg());
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                pinchScale *= d.getScaleFactor();
                int size = Math.max(10, Math.min(44, Math.round(pinchStartSize * pinchScale)));
                if (size != prefs.size) {
                    prefs.size = size;
                    zoomHint.setText("Text size  " + size);
                    zoomHint.animate().cancel();
                    zoomHint.setAlpha(1);
                    web.removeCallbacks(hideZoomHint);
                    // Re-flowing the text is the expensive part: at most ~8 times a second.
                    web.removeCallbacks(applyZoom);
                    long wait = Math.max(0, 120 - (android.os.SystemClock.uptimeMillis() - lastPinchApply));
                    web.postDelayed(applyZoom, wait);
                }
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector d) {
                web.removeCallbacks(applyZoom);
                applyZoom.run();
                prefs.save();
                web.postDelayed(hideZoomHint, 700);
            }
        });
        scaler.setQuickScaleEnabled(false); // double-tap-and-drag stays a normal gesture
    }

    private static final HashMap<String, String> MIME = new HashMap<>();
    static {
        String[] m = {"html", "text/html", "htm", "text/html", "xhtml", "application/xhtml+xml", "xml", "application/xml",
                "css", "text/css", "js", "application/javascript", "jpg", "image/jpeg", "jpeg", "image/jpeg",
                "png", "image/png", "gif", "image/gif", "webp", "image/webp", "svg", "image/svg+xml",
                "woff", "font/woff", "woff2", "font/woff2", "ttf", "font/ttf", "otf", "font/otf",
                "mp3", "audio/mpeg", "mp4", "video/mp4", "ncx", "application/xml", "opf", "application/xml"};
        for (int i = 0; i < m.length; i += 2) MIME.put(m[i], m[i + 1]);
    }

    private WebResourceResponse serve(Uri u) {
        if (!HOST.equals(u.getHost())) return notFound(); // nothing ever goes to the network
        String path = u.getPath();
        if (path == null) return notFound();
        String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mime = MIME.containsKey(ext) ? MIME.get(ext) : "application/octet-stream";
        try {
            InputStream in;
            if (path.startsWith("/_app/")) {
                in = getAssets().open("reader/" + path.substring(6));
            } else {
                Epub e = epub;
                byte[] b = e == null ? null : e.read(path.substring(1));
                if (b == null) return notFound();
                in = new ByteArrayInputStream(b);
            }
            WebResourceResponse r = new WebResourceResponse(mime, mime.startsWith("text") || mime.contains("xml") || mime.contains("javascript") ? "utf-8" : null, in);
            HashMap<String, String> h = new HashMap<>();
            h.put("Cache-Control", "max-age=3600");
            h.put("Access-Control-Allow-Origin", "*");
            r.setResponseHeaders(h);
            return r;
        } catch (Exception ex) {
            return notFound();
        }
    }

    private static WebResourceResponse notFound() {
        return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", new HashMap<>(), new ByteArrayInputStream(new byte[0]));
    }

    private void js(String code) {
        if (pageReady) web.evaluateJavascript(code, null);
    }

    final class Bridge {
        @JavascriptInterface
        public String init() {
            try {
                JSONObject o = new JSONObject();
                JSONArray sp = new JSONArray(), sz = new JSONArray();
                for (String s : epub.spine) sp.put(s);
                for (long s : epub.sizes) sz.put(s);
                o.put("spine", sp).put("sizes", sz).put("settings", prefs.toJs()).put("lang", epub.language);
                String saved = getSharedPreferences("pos", 0).getString(key, null);
                if (saved != null) o.put("pos", new JSONObject(saved));
                runOnUiThread(() -> pageReady = true);
                return o.toString();
            } catch (Exception e) {
                return "{}";
            }
        }

        /** Called (debounced) whenever the reading position changes: the automatic bookmark. */
        @JavascriptInterface
        public void pos(String json) {
            try {
                JSONObject o = new JSONObject(json);
                getSharedPreferences("pos", 0).edit().putString(key, json).apply();
                runOnUiThread(() -> {
                    curS = o.optInt("s");
                    curB = o.optInt("b");
                    curO = (float) o.optDouble("o");
                    curG = (float) o.optDouble("g");
                    curT = o.optString("t");
                    havePos = true;
                    if (!seeking) {
                        seek.setProgress(Math.round(curG * 1000));
                        pctV.setText(pct(curG));
                        chapterV.setText(chapterTitle(curS));
                    }
                    refreshBookmarkIcon();
                });
            } catch (Exception ignored) {
            }
        }

        @JavascriptInterface
        public void tap() {
            runOnUiThread(() -> {
                if (lookup.getVisibility() == View.VISIBLE) hideLookup();
                else if (panel.getVisibility() == View.VISIBLE) showPanel(false);
                else setUi(!uiShown, true);
            });
        }

        /** Current text selection (debounced); used as a fallback by the selection menu. */
        @JavascriptInterface
        public void selected(String text) {
            lastSelection = text == null ? "" : text.trim();
        }

        @JavascriptInterface
        public void linked(int depth) {
            runOnUiThread(() -> {
                linkDepth = depth;
                backChip.setVisibility(depth > 0 ? View.VISIBLE : View.GONE);
            });
        }
    }

    // ------------------------------------------------------------------ chrome

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static String pct(float g) {
        return Math.round(g * 100) + "%";
    }

    private int spineAt(float g) {
        if (cum == null) return 0;
        long x = (long) (g * cum[cum.length - 1]);
        int s = 0;
        while (s < cum.length - 2 && cum[s + 1] <= x) s++;
        return s;
    }

    private int tocIndexFor(int s) {
        if (epub == null) return -1;
        int best = -1;
        for (int i = 0; i < epub.toc.size(); i++) {
            Epub.TocEntry t = epub.toc.get(i);
            if (t.spine <= s && (best < 0 || t.spine >= epub.toc.get(best).spine)) best = i;
        }
        return best;
    }

    private String chapterTitle(int s) {
        int i = tocIndexFor(s);
        return i >= 0 ? epub.toc.get(i).title : "";
    }

    private void setUi(boolean show, boolean animate) {
        uiShown = show;
        for (View v : new View[]{top, bottom}) {
            v.animate().cancel();
            float ty = show ? 0 : (v == top ? -1 : 1) * dp(140);
            if (animate) {
                if (show) v.setVisibility(View.VISIBLE);
                v.animate().translationY(ty).alpha(show ? 1 : 0).setDuration(180)
                        .withEndAction(() -> { if (!uiShown) v.setVisibility(View.GONE); }).start();
            } else {
                v.setTranslationY(ty);
                v.setAlpha(show ? 1 : 0);
                v.setVisibility(show ? View.VISIBLE : View.GONE);
            }
        }
        setSystemBars(show);
    }

    @SuppressWarnings("deprecation")
    private void setSystemBars(boolean show) {
        View decor = getWindow().getDecorView();
        boolean light = prefs.lightBg();
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = decor.getWindowInsetsController();
            if (c == null) return;
            int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            c.setSystemBarsAppearance(light ? mask : 0, mask);
            c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            if (show) c.show(WindowInsets.Type.systemBars());
            else c.hide(WindowInsets.Type.systemBars());
        } else {
            int f = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!show) f |= View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY;
            if (light && Build.VERSION.SDK_INT >= 23) f |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (light && Build.VERSION.SDK_INT >= 26) f |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            decor.setSystemUiVisibility(f);
        }
    }

    /** Colours everything (page, bars, panel) from the theme + night light filter. */
    private void applyLook(boolean toPage) {
        int bg = prefs.bg(), fg = prefs.fg(), fg2 = prefs.fg2(), accent = prefs.link();
        getWindow().setBackgroundDrawable(new ColorDrawable(bg));
        root.setBackgroundColor(bg);
        web.setBackgroundColor(bg);
        top.setBackgroundColor(bg);
        bottom.setBackgroundColor(bg);
        GradientDrawable pb = new GradientDrawable();
        pb.setColor(bg);
        float r = dp(20);
        pb.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(pb);
        titleV.setTextColor(fg);
        authorV.setTextColor(fg2);
        chapterV.setTextColor(fg);
        pctV.setTextColor(fg2);
        ColorStateList icon = ColorStateList.valueOf(fg);
        for (ImageButton b : new ImageButton[]{backBtn, bookmarkBtn, tocBtn, displayBtn}) b.setImageTintList(icon);
        nightBtn.setImageTintList(ColorStateList.valueOf(prefs.night ? accent : fg));
        seek.setProgressTintList(ColorStateList.valueOf(accent));
        seek.setThumbTintList(ColorStateList.valueOf(accent));
        seek.setProgressBackgroundTintList(ColorStateList.valueOf(fg2));
        GradientDrawable chip = new GradientDrawable();
        chip.setColor(fg);
        chip.setCornerRadius(dp(24));
        backChip.setBackground(chip);
        backChip.setTextColor(bg);
        refreshBookmarkIcon();

        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = prefs.brightness < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : Math.max(0.01f, prefs.brightness);
        getWindow().setAttributes(lp);
        if (prefs.keepOn) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        setSystemBars(uiShown);
        if (toPage) js("R.apply(" + prefs.toJs() + ")");
        if (panel.getVisibility() == View.VISIBLE) buildPanel();
    }

    // ------------------------------------------------------------------ bookmarks

    private SharedPreferences bmPrefs() {
        return getSharedPreferences("bookmarks", 0);
    }

    private JSONArray bookmarks() {
        try {
            return new JSONArray(bmPrefs().getString(key, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private int bookmarkHere(JSONArray a) {
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o != null && o.optInt("s") == curS && o.optInt("b") == curB) return i;
        }
        return -1;
    }

    private void refreshBookmarkIcon() {
        if (key == null) return;
        boolean on = bookmarkHere(bookmarks()) >= 0;
        bookmarkBtn.setImageResource(on ? R.drawable.ic_bookmark : R.drawable.ic_bookmark_border);
        bookmarkBtn.setImageTintList(ColorStateList.valueOf(on ? prefs.link() : prefs.fg()));
    }

    private void toggleBookmark() {
        if (key == null) return;
        JSONArray a = bookmarks();
        int i = bookmarkHere(a);
        if (i >= 0) {
            a.remove(i);
            Toast.makeText(this, "Bookmark removed", Toast.LENGTH_SHORT).show();
        } else {
            try {
                a.put(new JSONObject().put("s", curS).put("b", curB).put("o", (double) curO).put("g", (double) curG)
                        .put("t", curT).put("c", chapterTitle(curS)).put("time", System.currentTimeMillis()));
            } catch (Exception ignored) {
            }
            Toast.makeText(this, "Bookmarked · long-press to see all", Toast.LENGTH_SHORT).show();
        }
        bmPrefs().edit().putString(key, a.toString()).apply();
        refreshBookmarkIcon();
    }

    // ------------------------------------------------------------------ contents / bookmarks dialog

    private void showContents(boolean bookmarksTab) {
        if (epub == null) return;
        int bg = prefs.bg(), fg = prefs.fg(), fg2 = prefs.fg2(), accent = prefs.link();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout tabs = new LinearLayout(this);
        TextView t1 = tab("Contents"), t2 = tab("Bookmarks");
        tabs.addView(t1, new LinearLayout.LayoutParams(0, dp(52), 1));
        tabs.addView(t2, new LinearLayout.LayoutParams(0, dp(52), 1));
        box.addView(tabs);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));
        box.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(box);
        GradientDrawable dbg = new GradientDrawable();
        dbg.setColor(bg);
        dbg.setCornerRadius(dp(24));
        if (d.getWindow() != null) d.getWindow().setBackgroundDrawable(dbg);

        final int curToc = tocIndexFor(curS);
        Runnable[] showTab = new Runnable[2];
        showTab[0] = () -> {
            styleTab(t1, true, fg, accent);
            styleTab(t2, false, fg2, accent);
            final ArrayList<Epub.TocEntry> toc = new ArrayList<>(epub.toc);
            boolean synthetic = toc.isEmpty();
            int n = synthetic ? epub.spine.size() : toc.size();
            list.setAdapter(new BaseAdapter() {
                @Override public int getCount() { return n; }
                @Override public Object getItem(int p) { return p; }
                @Override public long getItemId(int p) { return p; }
                @Override public View getView(int p, View cv, ViewGroup parent) {
                    TextView tv = cv instanceof TextView ? (TextView) cv : row();
                    int depth = synthetic ? 0 : toc.get(p).depth;
                    tv.setText(synthetic ? "Section " + (p + 1) : toc.get(p).title);
                    tv.setPadding(dp(24 + 16 * Math.min(depth, 4)), dp(14), dp(24), dp(14));
                    boolean cur = synthetic ? p == curS : p == curToc;
                    tv.setTextColor(cur ? accent : (depth > 0 ? fg2 : fg));
                    tv.setTypeface(null, cur ? Typeface.BOLD : Typeface.NORMAL);
                    return tv;
                }
            });
            list.setOnItemClickListener((ad, v, p, id) -> {
                d.dismiss();
                if (synthetic) js("R.goSection(" + p + ",null)");
                else js("R.goSection(" + toc.get(p).spine + "," + JSONObject.quote(toc.get(p).frag == null ? "" : toc.get(p).frag) + ")");
                setUi(false, true);
            });
            list.setOnItemLongClickListener(null);
            int sel = synthetic ? curS : curToc;
            if (sel > 2) list.setSelection(sel - 2);
        };
        showTab[1] = () -> {
            styleTab(t1, false, fg2, accent);
            styleTab(t2, true, fg, accent);
            final JSONArray a = bookmarks();
            list.setAdapter(new BaseAdapter() {
                @Override public int getCount() { return Math.max(1, a.length()); }
                @Override public Object getItem(int p) { return p; }
                @Override public long getItemId(int p) { return p; }
                @Override public View getView(int p, View cv, ViewGroup parent) {
                    TextView tv = cv instanceof TextView ? (TextView) cv : row();
                    tv.setPadding(dp(24), dp(14), dp(24), dp(14));
                    tv.setTypeface(null, Typeface.NORMAL);
                    if (a.length() == 0) {
                        tv.setText("No bookmarks yet.\nTap the bookmark icon at the top while reading.\n(Your place is always saved automatically.)");
                        tv.setTextColor(fg2);
                        return tv;
                    }
                    JSONObject o = a.optJSONObject(p);
                    String head = o.optString("c") + "  ·  " + pct((float) o.optDouble("g"));
                    tv.setText(head + "\n" + o.optString("t"));
                    tv.setTextColor(fg);
                    return tv;
                }
            });
            list.setOnItemClickListener((ad, v, p, id) -> {
                if (a.length() == 0) return;
                JSONObject o = a.optJSONObject(p);
                d.dismiss();
                js("R.goTo(" + o.optInt("s") + "," + o.optInt("b") + "," + o.optDouble("o") + ")");
                setUi(false, true);
            });
            list.setOnItemLongClickListener((ad, v, p, id) -> {
                if (a.length() == 0) return true;
                new AlertDialog.Builder(this).setMessage("Delete this bookmark?")
                        .setPositiveButton("Delete", (x, y) -> {
                            a.remove(p);
                            bmPrefs().edit().putString(key, a.toString()).apply();
                            refreshBookmarkIcon();
                            showTab[1].run();
                        }).setNegativeButton("Cancel", null).show();
                return true;
            });
        };
        t1.setOnClickListener(v -> showTab[0].run());
        t2.setOnClickListener(v -> showTab[1].run());
        showTab[bookmarksTab ? 1 : 0].run();
        d.show();
        if (d.getWindow() != null) {
            d.getWindow().setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(560)),
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.8));
        }
    }

    private TextView tab(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(15);
        return t;
    }

    private void styleTab(TextView t, boolean on, int color, int accent) {
        t.setTextColor(on ? accent : color);
        t.setTypeface(null, on ? Typeface.BOLD : Typeface.NORMAL);
        t.setBackground(on ? underline(accent) : null);
    }

    private android.graphics.drawable.Drawable underline(int color) {
        GradientDrawable line = new GradientDrawable();
        line.setColor(color);
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{line});
        ld.setLayerInset(0, dp(24), dp(49), dp(24), 0);
        return ld;
    }

    private TextView row() {
        TextView tv = new TextView(this);
        tv.setTextSize(16);
        tv.setMaxLines(4);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    // ------------------------------------------------------------------ display options panel

    private void showPanel(boolean show) {
        if (show) {
            buildPanel();
            setUi(false, true);
            panel.setVisibility(View.VISIBLE);
            panel.setTranslationY(getResources().getDisplayMetrics().heightPixels);
            panel.animate().translationY(0).setDuration(200).start();
        } else {
            panel.animate().translationY(panel.getHeight()).setDuration(160)
                    .withEndAction(() -> panel.setVisibility(View.GONE)).start();
        }
    }

    private void changed() {
        prefs.save();
        applyLook(true);
    }

    private void buildPanel() {
        int fg = prefs.fg(), fg2 = prefs.fg2(), accent = prefs.link();
        int y = panel.getScrollY();
        panelBody.removeAllViews();

        View handle = new View(this);
        GradientDrawable hd = new GradientDrawable();
        hd.setColor(fg2);
        hd.setCornerRadius(dp(2));
        handle.setBackground(hd);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(32), dp(4));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.setMargins(0, dp(10), 0, dp(6));
        panelBody.addView(handle, hl);

        TextView head = new TextView(this);
        head.setText("Display options");
        head.setTextSize(18);
        head.setTextColor(fg);
        head.setPadding(dp(24), dp(8), dp(24), dp(4));
        panelBody.addView(head);

        // Theme swatches
        label("Theme");
        LinearLayout themes = new LinearLayout(this);
        themes.setPadding(dp(16), 0, dp(16), 0);
        for (int i = 0; i < Prefs.THEMES.length; i++) {
            final int ti = i;
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView sw = new TextView(this);
            sw.setText("Aa");
            sw.setGravity(Gravity.CENTER);
            sw.setTextSize(16);
            int[] tc = prefs.colors(i);
            sw.setTextColor(tc[1]);
            GradientDrawable c = new GradientDrawable();
            c.setShape(GradientDrawable.OVAL);
            c.setColor(tc[0]);
            c.setStroke(dp(prefs.theme == i ? 3 : 1), prefs.theme == i ? accent : fg2);
            sw.setBackground(c);
            col.addView(sw, new LinearLayout.LayoutParams(dp(52), dp(52)));
            TextView nm = new TextView(this);
            nm.setText(Prefs.THEME_NAMES[i]);
            nm.setTextSize(12);
            nm.setTextColor(prefs.theme == i ? accent : fg2);
            nm.setPadding(0, dp(4), 0, 0);
            col.addView(nm);
            col.setOnClickListener(v -> { prefs.theme = ti; changed(); });
            themes.addView(col, new LinearLayout.LayoutParams(0, -2, 1));
        }
        panelBody.addView(themes);

        // Night light
        switchRow("Night light", prefs.lightBg() ? "Warm orange filter for late-night reading"
                : "Amber text on a black page for late-night reading", prefs.night, on -> { prefs.night = on; changed(); });
        if (prefs.night && prefs.lightBg()) {
            sliderRow("Warmth", 100, Math.round(prefs.warmth * 100), v -> { prefs.warmth = v / 100f; applyLookLive(); });
            sliderRow("Intensity", 100, Math.round(prefs.intensity * 100), v -> { prefs.intensity = v / 100f; applyLookLive(); });
        }

        // Typeface
        label("Typeface");
        int fi = 0;
        for (int i = 0; i < Prefs.FONT_IDS.length; i++) if (Prefs.FONT_IDS[i].equals(prefs.font)) fi = i;
        chips(Prefs.FONT_NAMES, fi, i -> { prefs.font = Prefs.FONT_IDS[i]; changed(); });

        // Text size
        label("Text size");
        LinearLayout sz = new LinearLayout(this);
        sz.setGravity(Gravity.CENTER_VERTICAL);
        sz.setPadding(dp(16), 0, dp(16), 0);
        TextView minus = chip("A−", false), plus = chip("A+", false);
        TextView val = new TextView(this);
        val.setText(String.valueOf(prefs.size));
        val.setTextColor(fg);
        val.setTextSize(16);
        val.setGravity(Gravity.CENTER);
        minus.setOnClickListener(v -> { if (prefs.size > 10) { prefs.size--; changed(); } });
        plus.setOnClickListener(v -> { if (prefs.size < 44) { prefs.size++; changed(); } });
        sz.addView(minus, new LinearLayout.LayoutParams(0, dp(44), 1));
        sz.addView(val, new LinearLayout.LayoutParams(0, dp(44), 1));
        sz.addView(plus, new LinearLayout.LayoutParams(0, dp(44), 1));
        panelBody.addView(sz);

        sliderRow("Line spacing", 14, Math.round((prefs.lineHeight - 1f) * 10), v -> {
            prefs.lineHeight = 1f + v / 10f;
            prefs.save();
            js("R.apply(" + prefs.toJs() + ")");
        });

        label("Margins");
        chips(new String[]{"Small", "Medium", "Large"}, prefs.margin, i -> { prefs.margin = i; changed(); });

        label("Alignment");
        String[] al = {"original", "left", "justify"};
        int ai = 2;
        for (int i = 0; i < al.length; i++) if (al[i].equals(prefs.align)) ai = i;
        chips(new String[]{"Publisher", "Left", "Justify"}, ai, i -> { prefs.align = al[i]; changed(); });

        label("Brightness");
        chips(new String[]{"System", "Custom"}, prefs.brightness < 0 ? 0 : 1, i -> {
            prefs.brightness = i == 0 ? -1f : 0.4f;
            changed();
        });
        if (prefs.brightness >= 0) {
            sliderRow(null, 100, Math.round(prefs.brightness * 100), v -> {
                prefs.brightness = v / 100f;
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = Math.max(0.01f, prefs.brightness);
                getWindow().setAttributes(lp);
                prefs.save();
            });
        }

        switchRow("Publisher styles", "Keep the book's own formatting", prefs.publisher, on -> {
            prefs.publisher = on;
            prefs.save();
            js("R.flush()");
            web.postDelayed(this::recreate, 150); // styles are collected while loading, so reload
        });
        switchRow("Volume keys scroll", "Volume down/up moves one screen", prefs.volumeKeys, on -> { prefs.volumeKeys = on; prefs.save(); });
        switchRow("Keep screen on", null, prefs.keepOn, on -> { prefs.keepOn = on; changed(); });

        View pad = new View(this);
        panelBody.addView(pad, new LinearLayout.LayoutParams(1, dp(20)));
        panel.post(() -> panel.scrollTo(0, y));
    }

    /** Recolour while a night-light slider is moving, without rebuilding the panel. */
    private void applyLookLive() {
        prefs.save();
        boolean vis = panel.getVisibility() == View.VISIBLE;
        panel.setVisibility(View.INVISIBLE); // suppress rebuild inside applyLook
        applyLook(true);
        panel.setVisibility(vis ? View.VISIBLE : View.GONE);
    }

    interface IntCb { void on(int v); }
    interface BoolCb { void on(boolean v); }

    private void label(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(13);
        t.setTextColor(prefs.fg2());
        t.setPadding(dp(24), dp(16), dp(24), dp(8));
        panelBody.addView(t);
    }

    private TextView chip(String s, boolean on) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setGravity(Gravity.CENTER);
        t.setTextSize(14);
        t.setSingleLine(true);
        t.setPadding(dp(12), 0, dp(12), 0);
        int accent = prefs.link();
        t.setTextColor(on ? accent : prefs.fg());
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(10));
        g.setColor(on ? (accent & 0x00FFFFFF) | 0x26000000 : Color.TRANSPARENT);
        g.setStroke(dp(1), on ? accent : (prefs.fg2() & 0x00FFFFFF) | 0x66000000);
        t.setBackground(g);
        return t;
    }

    private void chips(String[] names, int sel, IntCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(dp(16), 0, dp(16), 0);
        for (int i = 0; i < names.length; i++) {
            final int k = i;
            TextView c = chip(names[i], i == sel);
            c.setOnClickListener(v -> cb.on(k));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(40), 1);
            lp.setMargins(dp(4), 0, dp(4), 0);
            row.addView(c, lp);
        }
        panelBody.addView(row);
    }

    private void sliderRow(String name, int max, int value, IntCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), dp(4), dp(16), dp(4));
        if (name != null) {
            TextView t = new TextView(this);
            t.setText(name);
            t.setTextColor(prefs.fg());
            t.setTextSize(15);
            row.addView(t, new LinearLayout.LayoutParams(dp(104), -2));
        }
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(value);
        int accent = prefs.link();
        sb.setProgressTintList(ColorStateList.valueOf(accent));
        sb.setThumbTintList(ColorStateList.valueOf(accent));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(prefs.fg2()));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) { if (user) cb.on(p); }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { buildPanel(); }
        });
        row.addView(sb, new LinearLayout.LayoutParams(0, dp(40), 1));
        panelBody.addView(row);
    }

    private void switchRow(String name, String sub, boolean on, BoolCb cb) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(24), dp(12), dp(16), dp(4));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextColor(prefs.fg());
        t.setTextSize(15);
        txt.addView(t);
        if (sub != null) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextColor(prefs.fg2());
            s.setTextSize(12);
            txt.addView(s);
        }
        row.addView(txt, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(this);
        sw.setChecked(on);
        int accent = prefs.link();
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{accent, prefs.lightBg() ? 0xFFF1F3F4 : 0xFF9AA0A6}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{(accent & 0x00FFFFFF) | 0x80000000, (prefs.fg2() & 0x00FFFFFF) | 0x66000000}));
        sw.setOnCheckedChangeListener((b, c) -> cb.on(c));
        row.setOnClickListener(v -> sw.toggle());
        row.addView(sw);
        panelBody.addView(row);
    }

    // ------------------------------------------------------------------ dictionary & translator

    interface TextCb { void on(String t); }

    private void selectionThen(TextCb cb) {
        web.evaluateJavascript("String(window.getSelection())", v -> {
            String t = lastSelection;
            try {
                if (v != null && !v.equals("null")) t = new JSONArray("[" + v + "]").getString(0).trim();
            } catch (Exception ignored) {
            }
            if (!t.isEmpty()) cb.on(t);
        });
    }

    private String targetLang() {
        String saved = getSharedPreferences("reader", 0).getString("tl", null);
        if (saved != null) return saved;
        String dev = Locale.getDefault().getLanguage();
        if (dev.equals("zh")) dev = "zh-CN";
        boolean known = false;
        for (String[] l : Lookup.LANGS) if (l[0].equals(dev)) known = true;
        if (!known) dev = "en";
        return dev;
    }

    /** Language of the text being translated: "auto" (default) or a fixed code, remembered per book. */
    private String sourceLang() {
        return key == null ? "auto" : getSharedPreferences("reader", 0).getString("sl_" + key, "auto");
    }

    private void hideLookup() {
        js("window.getSelection().removeAllRanges()");
        lookupSeq++;
        lookup.animate().translationY(lookup.getHeight()).setDuration(160)
                .withEndAction(() -> lookup.setVisibility(View.GONE)).start();
    }

    private void setSourceLang(String code) {
        if (key != null) getSharedPreferences("reader", 0).edit().putString("sl_" + key, code).apply();
    }

    private void setTargetLang(String code) {
        getSharedPreferences("reader", 0).edit().putString("tl", code).apply();
    }

    private void showLookup(String text, int tab) {
        showLookup(text, tab, 0);
    }

    /**
     * @param picker 0 = show the result, 1 = list of source languages, 2 = list of target languages.
     * The language lists live inside the card (no pop-up dialog over the full-screen reader).
     */
    private void showLookup(String text, int tab, int picker) {
        if (text == null || text.trim().isEmpty()) return;
        boolean wasVisible = lookup.getVisibility() == View.VISIBLE;
        lookupText = text.trim().replaceAll("\\s+", " ");
        lookupTab = tab;
        final int seq = ++lookupSeq;
        if (panel.getVisibility() == View.VISIBLE) panel.setVisibility(View.GONE);
        if (uiShown) setUi(false, true);

        int fg = prefs.fg(), fg2 = prefs.fg2(), accent = prefs.link(), bg = prefs.bg();
        GradientDrawable sheet = new GradientDrawable();
        sheet.setColor(bg);
        float r = dp(20);
        sheet.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        lookup.setBackground(sheet);
        lookupBody.removeAllViews();

        View handle = new View(this);
        GradientDrawable hd = new GradientDrawable();
        hd.setColor(fg2);
        hd.setCornerRadius(dp(2));
        handle.setBackground(hd);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(32), dp(4));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.setMargins(0, dp(10), 0, dp(2));
        lookupBody.addView(handle, hl);

        // Header: the selected text + close
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(dp(24), dp(4), dp(8), 0);
        TextView word = new TextView(this);
        word.setText(lookupText);
        word.setTextColor(fg);
        word.setTextSize(lookupText.length() > 40 ? 15 : 21);
        word.setTypeface(Typeface.SERIF, Typeface.BOLD);
        word.setMaxLines(3);
        word.setEllipsize(TextUtils.TruncateAt.END);
        head.addView(word, new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextSize(18);
        close.setTextColor(fg2);
        close.setGravity(Gravity.CENTER);
        close.setOnClickListener(v -> hideLookup());
        head.addView(close, new LinearLayout.LayoutParams(dp(48), dp(48)));
        lookupBody.addView(head);

        // Tabs
        LinearLayout tabs = new LinearLayout(this);
        tabs.setPadding(dp(20), dp(8), dp(20), dp(4));
        TextView tDict = chip("Dictionary", tab == 0), tTrans = chip("Translate", tab == 1);
        tDict.setOnClickListener(v -> showLookup(lookupText, 0));
        tTrans.setOnClickListener(v -> showLookup(lookupText, 1));
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(0, dp(38), 1);
        tl.setMargins(dp(4), 0, dp(4), 0);
        tabs.addView(tDict, tl);
        tabs.addView(tTrans, new LinearLayout.LayoutParams(tl));
        lookupBody.addView(tabs);

        String target = targetLang();
        final String source = sourceLang();
        TextView detectedV = new TextView(this);
        if (tab == 1) {
            // [From ▾] → [To ▾]
            LinearLayout langs = new LinearLayout(this);
            langs.setGravity(Gravity.CENTER_VERTICAL);
            langs.setPadding(dp(20), dp(10), dp(20), 0);
            TextView fromV = chip(("auto".equals(source) ? "Detect language" : Lookup.langName(source)) + "  ▾", false);
            fromV.setOnClickListener(v -> showLookup(lookupText, 1, picker == 1 ? 0 : 1));
            TextView arrow = new TextView(this);
            arrow.setText("→");
            arrow.setTextColor(fg2);
            arrow.setTextSize(18);
            arrow.setGravity(Gravity.CENTER);
            TextView toV = chip(Lookup.langName(target) + "  ▾", true);
            toV.setOnClickListener(v -> showLookup(lookupText, 1, picker == 2 ? 0 : 2));
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(0, dp(38), 1);
            cl.setMargins(dp(4), 0, dp(4), 0);
            langs.addView(fromV, cl);
            langs.addView(arrow, new LinearLayout.LayoutParams(dp(28), dp(38)));
            langs.addView(toV, new LinearLayout.LayoutParams(cl));
            lookupBody.addView(langs);
            detectedV.setTextColor(fg2);
            detectedV.setTextSize(12);
            detectedV.setPadding(dp(28), dp(6), dp(24), 0);
            detectedV.setVisibility(View.GONE);
            lookupBody.addView(detectedV);

            if (picker != 0) {
                TextView title = new TextView(this);
                title.setText(picker == 1 ? "Translate from" : "Translate into");
                title.setTextColor(fg2);
                title.setTextSize(13);
                title.setPadding(dp(24), dp(14), dp(24), dp(4));
                lookupBody.addView(title);
                int n = Lookup.LANGS.length + (picker == 1 ? 1 : 0);
                for (int i = 0; i < n; i++) {
                    final String code = picker == 1 ? (i == 0 ? "auto" : Lookup.LANGS[i - 1][0]) : Lookup.LANGS[i][0];
                    String name = picker == 1 && i == 0 ? "Detect automatically" : Lookup.langName(code);
                    boolean cur = code.equals(picker == 1 ? source : target);
                    TextView row = row();
                    row.setText(cur ? name + "   ✓" : name);
                    row.setTextColor(cur ? accent : fg);
                    row.setTypeface(null, cur ? Typeface.BOLD : Typeface.NORMAL);
                    row.setPadding(dp(28), dp(12), dp(24), dp(12));
                    row.setOnClickListener(v -> {
                        if (picker == 1) setSourceLang(code);
                        else setTargetLang(code);
                        showLookup(lookupText, 1, 0);
                    });
                    lookupBody.addView(row);
                }
                View pad = new View(this);
                lookupBody.addView(pad, new LinearLayout.LayoutParams(1, dp(16)));
                if (!wasVisible) lookup.setVisibility(View.VISIBLE);
                lookup.post(() -> lookup.scrollTo(0, 0));
                return; // no lookup while choosing
            }
        }

        TextView body = new TextView(this);
        body.setTextColor(fg2);
        body.setTextSize(16);
        body.setLineSpacing(0, 1.25f);
        body.setTextIsSelectable(true);
        body.setPadding(dp(24), dp(12), dp(24), dp(8));
        body.setText(tab == 0 ? "Looking up…" : "Translating…");
        lookupBody.addView(body);

        // Footer actions
        LinearLayout foot = new LinearLayout(this);
        foot.setPadding(dp(20), dp(4), dp(20), dp(16));
        if (tab == 0) {
            TextView more = chip("Open in Wiktionary ↗", false);
            more.setOnClickListener(v -> openUrl("https://en.wiktionary.org/wiki/" + Uri.encode(lookupText.replace(' ', '_'))));
            foot.addView(more, new LinearLayout.LayoutParams(-2, dp(38)));
        } else {
            Intent gt = translateAppIntent(lookupText);
            if (gt != null) {
                TextView app = chip("Google Translate app ↗", false);
                app.setOnClickListener(v -> { try { startActivity(gt); } catch (Exception ignored) { } });
                foot.addView(app, new LinearLayout.LayoutParams(-2, dp(38)));
            }
        }
        lookupBody.addView(foot);

        if (!wasVisible) {
            lookup.setVisibility(View.VISIBLE);
            lookup.setTranslationY(getResources().getDisplayMetrics().heightPixels / 2f);
            lookup.animate().translationY(0).setDuration(200).start();
        }
        lookup.post(() -> lookup.scrollTo(0, 0));

        final String q = lookupText, bookLang = epub != null ? epub.language : "";
        final String lang = "auto".equals(source) ? bookLang : source;
        final String[] detected = {""};
        new Thread(() -> {
            CharSequence result;
            boolean ok = true;
            try {
                if (tab == 0) {
                    result = Lookup.define(q, lang, accent, fg2);
                    if (result == null) {
                        ok = false;
                        result = "No dictionary entry for “" + q + "”.\nTry the Translate tab.";
                    }
                } else {
                    String[] t = Lookup.translate(q, source, bookLang, target);
                    result = t[0];
                    detected[0] = t[1];
                }
            } catch (java.net.UnknownHostException | java.net.SocketTimeoutException | java.net.ConnectException e) {
                ok = false;
                result = "You're offline. Lookups need an internet connection; the rest of the app works without one.";
            } catch (Exception e) {
                ok = false;
                result = "Couldn't look this up: " + e.getMessage();
            }
            final CharSequence res = result;
            final boolean good = ok;
            runOnUiThread(() -> {
                if (seq != lookupSeq) return;
                body.setText(res);
                body.setTextColor(good ? fg : fg2);
                if (tab == 1 && good) body.setTextSize(18);
                if (tab == 1 && good && !detected[0].isEmpty()) {
                    String d = Lookup.base(detected[0]).equals("zh") ? "zh-CN" : Lookup.base(detected[0]);
                    detectedV.setText(("auto".equals(source) ? "Detected: " : "Translated from ") + Lookup.langName(d)
                            + ("auto".equals(source) ? "  ·  wrong? tap the left button" : ""));
                    detectedV.setVisibility(View.VISIBLE);
                }
            });
        }, "lookup").start();
    }

    private Intent translateAppIntent(String text) {
        if (Build.VERSION.SDK_INT < 23) return null;
        Intent i = new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
                .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
                .setPackage("com.google.android.apps.translate");
        try {
            return getPackageManager().queryIntentActivities(i, 0).isEmpty() ? null : i;
        } catch (Exception e) {
            return null;
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "No browser available", Toast.LENGTH_SHORT).show();
        }
    }

    // ------------------------------------------------------------------ lifecycle & keys

    @Override
    public boolean onKeyDown(int code, KeyEvent ev) {
        if (prefs.volumeKeys && pageReady && panel.getVisibility() != View.VISIBLE
                && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) {
            js("R.page(" + (code == KeyEvent.KEYCODE_VOLUME_DOWN ? 1 : -1) + ")");
            return true;
        }
        return super.onKeyDown(code, ev);
    }

    @Override
    public boolean onKeyUp(int code, KeyEvent ev) {
        if (prefs.volumeKeys && pageReady && (code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP)) return true;
        return super.onKeyUp(code, ev);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (lookup.getVisibility() == View.VISIBLE) { hideLookup(); return; }
        if (panel.getVisibility() == View.VISIBLE) { showPanel(false); return; }
        if (linkDepth > 0) { js("R.back()"); return; }
        super.onBackPressed();
    }

    @Override
    public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) setSystemBars(uiShown);
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onPause() {
        js("R.flush()");
        if (key != null && havePos) Library.get(this).setProgress(key, curG);
        web.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        web.removeJavascriptInterface("Android");
        web.destroy();
        Epub e = epub;
        epub = null;
        if (e != null) e.close();
        super.onDestroy();
    }
}
