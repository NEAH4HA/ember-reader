package io.github.neah4ha.ember;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.util.Xml;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Minimal EPUB 2/3 reader. Opens the book in place from its content Uri
 * (no import, no copy) and serves entries straight out of the zip.
 */
public final class Epub implements Closeable {

    public static final class TocEntry {
        public final String title;
        public final int depth;
        public final int spine;
        public final String frag;

        TocEntry(String title, int depth, int spine, String frag) {
            this.title = title;
            this.depth = depth;
            this.spine = spine;
            this.frag = frag;
        }
    }

    private static final class Item {
        String href, type, props;
    }

    public String title = "", author = "", language = "";
    public String coverPath;
    public final ArrayList<String> spine = new ArrayList<>();
    public long[] sizes = new long[0];
    public final ArrayList<TocEntry> toc = new ArrayList<>();

    private ZipFile zip;
    private ParcelFileDescriptor pfd;
    private final HashMap<String, String> lowerNames = new HashMap<>();

    private Epub() {
    }

    /** @param full also parse the table of contents (not needed for library metadata). */
    public static Epub open(Context ctx, Uri uri, boolean full) throws IOException {
        Epub e = new Epub();
        try {
            e.openZip(ctx, uri);
            e.parse(full);
            return e;
        } catch (IOException ex) {
            e.close();
            throw ex;
        } catch (Exception ex) {
            e.close();
            throw new IOException(ex);
        }
    }

    private void openZip(Context ctx, Uri uri) throws IOException {
        if ("file".equals(uri.getScheme())) {
            zip = new ZipFile(uri.getPath());
        } else {
            pfd = ctx.getContentResolver().openFileDescriptor(uri, "r");
            if (pfd == null) throw new FileNotFoundException(uri.toString());
            try {
                // Read the user's file directly through its descriptor: no copy.
                zip = new ZipFile("/proc/self/fd/" + pfd.getFd());
            } catch (IOException notSeekable) {
                // Rare: a provider that only hands out pipes. Fall back to a temp copy.
                File tmp = new File(ctx.getCacheDir(), "open.epub");
                try (InputStream in = ctx.getContentResolver().openInputStream(uri);
                     OutputStream out = new FileOutputStream(tmp)) {
                    if (in == null) throw new FileNotFoundException(uri.toString());
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                zip = new ZipFile(tmp);
            }
        }
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            String n = en.nextElement().getName();
            lowerNames.put(n.toLowerCase(Locale.ROOT), n);
        }
    }

    @Override
    public void close() {
        try {
            if (zip != null) zip.close();
        } catch (IOException ignored) {
        }
        try {
            if (pfd != null) pfd.close();
        } catch (IOException ignored) {
        }
        zip = null;
        pfd = null;
    }

    // ---------------------------------------------------------------- entries

    private ZipEntry entry(String path) {
        if (zip == null || path == null) return null;
        ZipEntry z = zip.getEntry(path);
        if (z == null) {
            String n = lowerNames.get(path.toLowerCase(Locale.ROOT));
            if (n != null) z = zip.getEntry(n);
        }
        return z;
    }

    /** Whole entry as bytes, or null if missing. Thread-safe. */
    public byte[] read(String path) throws IOException {
        ZipFile z = zip;
        if (z == null) return null;
        synchronized (this) {
            ZipEntry e = entry(path);
            if (e == null || e.isDirectory()) return null;
            try (InputStream in = z.getInputStream(e)) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream(e.getSize() > 0 ? (int) e.getSize() : 16384);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toByteArray();
            }
        }
    }

    /** Resolve href (relative to the file at basePath) to a zip path. */
    static String resolve(String basePath, String href) {
        int h = href.indexOf('#');
        if (h >= 0) href = href.substring(0, h);
        int q = href.indexOf('?');
        if (q >= 0) href = href.substring(0, q);
        href = Uri.decode(href);
        String dir = basePath.lastIndexOf('/') >= 0 ? basePath.substring(0, basePath.lastIndexOf('/') + 1) : "";
        String p = href.startsWith("/") ? href.substring(1) : dir + href;
        ArrayList<String> parts = new ArrayList<>();
        for (String s : p.split("/")) {
            if (s.isEmpty() || s.equals(".")) continue;
            if (s.equals("..")) {
                if (!parts.isEmpty()) parts.remove(parts.size() - 1);
            } else parts.add(s);
        }
        return String.join("/", parts);
    }

    private int spineIndex(String path) {
        int i = spine.indexOf(path);
        if (i >= 0) return i;
        for (int k = 0; k < spine.size(); k++) if (spine.get(k).equalsIgnoreCase(path)) return k;
        return -1;
    }

    // ---------------------------------------------------------------- parsing

    private static XmlPullParser parser(byte[] data) throws Exception {
        XmlPullParser p = Xml.newPullParser();
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        try {
            p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true);
        } catch (Exception ignored) {
        }
        p.setInput(new ByteArrayInputStream(data), null);
        return p;
    }

    private static String local(String n) {
        int i = n.indexOf(':');
        return i < 0 ? n : n.substring(i + 1);
    }

    private static String attr(XmlPullParser p, String name) {
        for (int i = 0; i < p.getAttributeCount(); i++) {
            String n = p.getAttributeName(i);
            if (n.equals(name) || local(n).equals(name)) return p.getAttributeValue(i);
        }
        return null;
    }

    /** Text content of the current element, children included. Leaves parser on its end tag. */
    private static String text(XmlPullParser p) throws Exception {
        StringBuilder sb = new StringBuilder();
        int depth = p.getDepth();
        while (true) {
            int ev = p.next();
            if (ev == XmlPullParser.TEXT) sb.append(p.getText());
            else if (ev == XmlPullParser.END_DOCUMENT) break;
            else if (ev == XmlPullParser.END_TAG && p.getDepth() == depth) break;
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private void parse(boolean full) throws Exception {
        String opf = null;
        byte[] container = read("META-INF/container.xml");
        if (container != null) {
            XmlPullParser p = parser(container);
            for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
                if (ev == XmlPullParser.START_TAG && local(p.getName()).equals("rootfile")) {
                    opf = attr(p, "full-path");
                    if (opf != null) break;
                }
            }
        }
        if (opf == null || entry(opf) == null) {
            for (String n : lowerNames.values()) if (n.toLowerCase(Locale.ROOT).endsWith(".opf")) { opf = n; break; }
        }
        if (opf == null) throw new IOException("Not an EPUB (no package document)");

        HashMap<String, Item> items = new HashMap<>();
        ArrayList<String> spineIds = new ArrayList<>();
        String coverId = null, ncxId = null;

        XmlPullParser p = parser(read(opf));
        boolean inMeta = false;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.END_TAG && local(p.getName()).equals("metadata")) inMeta = false;
            if (ev != XmlPullParser.START_TAG) continue;
            String n = local(p.getName());
            switch (n) {
                case "metadata":
                    inMeta = true;
                    break;
                case "title":
                    if (inMeta && title.isEmpty()) title = text(p);
                    break;
                case "creator":
                    if (inMeta && author.isEmpty()) author = text(p);
                    break;
                case "language":
                    if (inMeta && language.isEmpty()) language = text(p);
                    break;
                case "meta":
                    if ("cover".equals(attr(p, "name"))) coverId = attr(p, "content");
                    break;
                case "item": {
                    String id = attr(p, "id"), href = attr(p, "href");
                    if (id == null || href == null) break;
                    Item it = new Item();
                    it.href = resolve(opf, href);
                    it.type = attr(p, "media-type");
                    if (it.type == null) it.type = "";
                    it.props = attr(p, "properties");
                    if (it.props == null) it.props = "";
                    items.put(id, it);
                    break;
                }
                case "spine":
                    ncxId = attr(p, "toc");
                    break;
                case "itemref": {
                    String idref = attr(p, "idref");
                    if (idref != null) spineIds.add(idref);
                    break;
                }
            }
        }

        for (String id : spineIds) {
            Item it = items.get(id);
            if (it == null || entry(it.href) == null) continue;
            if (!it.type.isEmpty() && !it.type.contains("html") && !it.type.contains("xml")) continue;
            if (!spine.contains(it.href)) spine.add(it.href);
        }
        if (spine.isEmpty()) throw new IOException("EPUB has no readable chapters");
        sizes = new long[spine.size()];
        for (int i = 0; i < sizes.length; i++) {
            ZipEntry z = entry(spine.get(i));
            sizes[i] = Math.max(256, z != null && z.getSize() > 0 ? z.getSize() : 4096);
        }

        // Cover
        for (Item it : items.values()) {
            if (it.props.contains("cover-image")) { coverPath = it.href; break; }
        }
        if (coverPath == null && coverId != null && items.containsKey(coverId)) {
            Item it = items.get(coverId);
            if (it.type.startsWith("image")) coverPath = it.href;
        }
        if (coverPath == null) {
            for (Item it : items.values()) {
                if (it.type.startsWith("image") && it.href.toLowerCase(Locale.ROOT).contains("cover")) {
                    coverPath = it.href;
                    break;
                }
            }
        }

        if (!full) return;

        // Table of contents: EPUB3 nav first, then NCX.
        String navPath = null, ncxPath = null;
        for (Item it : items.values()) {
            if (it.props.contains("nav")) navPath = it.href;
            if (it.type.equals("application/x-dtbncx+xml")) ncxPath = it.href;
        }
        if (ncxId != null && items.containsKey(ncxId)) ncxPath = items.get(ncxId).href;
        if (navPath != null) {
            try { parseNav(navPath); } catch (Exception e) { toc.clear(); }
        }
        if (toc.isEmpty() && ncxPath != null) {
            try { parseNcx(ncxPath); } catch (Exception e) { /* keep partial */ }
        }
    }

    private void addToc(String base, String title, String href, int depth) {
        if (href == null) return;
        int s = spineIndex(resolve(base, href));
        if (s < 0) return;
        int h = href.indexOf('#');
        String frag = h >= 0 ? Uri.decode(href.substring(h + 1)) : null;
        toc.add(new TocEntry(title == null || title.isEmpty() ? "Section " + (s + 1) : title, Math.max(0, depth), s, frag));
    }

    private void parseNcx(String path) throws Exception {
        byte[] b = read(path);
        if (b == null) return;
        XmlPullParser p = parser(b);
        int depth = 0;
        String pending = null;
        boolean inLabel = false;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = local(p.getName());
                if (n.equals("navMap")) depth = 0;
                else if (n.equals("navPoint")) { depth++; pending = null; }
                else if (n.equals("navLabel")) inLabel = true;
                else if (n.equals("text") && inLabel) pending = text(p);
                else if (n.equals("content") && depth > 0) addToc(path, pending, attr(p, "src"), depth - 1);
            } else if (ev == XmlPullParser.END_TAG) {
                String n = local(p.getName());
                if (n.equals("navPoint")) depth--;
                else if (n.equals("navLabel")) inLabel = false;
                else if (n.equals("navMap")) break;
            }
        }
    }

    private void parseNav(String path) throws Exception {
        byte[] b = read(path);
        if (b == null) return;
        XmlPullParser p = parser(b);
        int navDepth = -1, olDepth = 0;
        boolean done = false;
        for (int ev = p.getEventType(); ev != XmlPullParser.END_DOCUMENT && !done; ev = p.next()) {
            if (ev == XmlPullParser.START_TAG) {
                String n = local(p.getName());
                if (navDepth < 0) {
                    if (n.equals("nav")) {
                        String t = attr(p, "type");
                        if (t == null || t.contains("toc")) { navDepth = p.getDepth(); olDepth = 0; }
                    }
                } else if (n.equals("ol")) olDepth++;
                else if (n.equals("a")) {
                    String href = attr(p, "href");
                    addToc(path, text(p), href, olDepth - 1);
                }
            } else if (ev == XmlPullParser.END_TAG && navDepth >= 0) {
                String n = local(p.getName());
                if (n.equals("ol")) olDepth--;
                else if (n.equals("nav") && p.getDepth() == navDepth) done = true;
            }
        }
    }

    // ---------------------------------------------------------------- helpers

    /** Small cover thumbnail, or null. */
    public Bitmap coverThumb(int maxW) {
        try {
            byte[] b = read(coverPath);
            if (b == null) return null;
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            int s = 1;
            while (o.outWidth / (s * 2) >= maxW) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            Bitmap bm = BitmapFactory.decodeByteArray(b, 0, b.length, o);
            if (bm != null && bm.getWidth() > maxW) {
                Bitmap sc = Bitmap.createScaledBitmap(bm, maxW, Math.round(bm.getHeight() * (maxW / (float) bm.getWidth())), true);
                if (sc != bm) bm.recycle();
                bm = sc;
            }
            return bm;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Stable identity for this edition, independent of where the file lives. */
    public String key() {
        long total = 0;
        for (long s : sizes) total += s;
        return sha1(title + "\u0001" + author + "\u0001" + spine.size() + "\u0001" + total);
    }

    static String sha1(String s) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 10; i++) sb.append(String.format(Locale.ROOT, "%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }
}
