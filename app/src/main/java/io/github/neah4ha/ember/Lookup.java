package io.github.neah4ha.ember;

import android.net.Uri;
import android.text.Html;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Iterator;
import java.util.Locale;

/**
 * Word lookups. Only ever called when you ask for a definition or translation:
 * definitions from Wiktionary, translations from MyMemory. Nothing else goes online.
 */
final class Lookup {

    static final String[][] LANGS = {
            {"en", "English"}, {"ar", "Arabic"}, {"zh-CN", "Chinese (Simplified)"}, {"nl", "Dutch"}, {"fr", "French"},
            {"de", "German"}, {"el", "Greek"}, {"he", "Hebrew"}, {"hi", "Hindi"}, {"id", "Indonesian"},
            {"it", "Italian"}, {"ja", "Japanese"}, {"ko", "Korean"}, {"ms", "Malay"}, {"fa", "Persian"},
            {"pl", "Polish"}, {"pt", "Portuguese"}, {"ru", "Russian"}, {"es", "Spanish"}, {"sv", "Swedish"},
            {"th", "Thai"}, {"tr", "Turkish"}, {"uk", "Ukrainian"}, {"ur", "Urdu"}, {"vi", "Vietnamese"},
    };

    static String langName(String code) {
        for (String[] l : LANGS) if (l[0].equalsIgnoreCase(code)) return l[1];
        return code;
    }

    /** "en-US" -> "en"; empty -> "" */
    static String base(String lang) {
        if (lang == null) return "";
        lang = lang.trim();
        int i = lang.indexOf('-');
        if (i < 0) i = lang.indexOf('_');
        return (i > 0 ? lang.substring(0, i) : lang).toLowerCase(Locale.ROOT);
    }

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000);
        c.setReadTimeout(10000);
        c.setRequestProperty("User-Agent", "EmberReader/1.1 (Android e-reader)");
        c.setRequestProperty("Accept", "application/json");
        try {
            int code = c.getResponseCode();
            if (code == 404) throw new FileNotFoundException();
            if (code >= 400) throw new Exception("Server error " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                return bo.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    @SuppressWarnings("deprecation")
    private static String plain(String html) {
        return Html.fromHtml(html).toString().replaceAll("\\s+", " ").trim();
    }

    /** Definitions for a word, styled for display; null when Wiktionary has none. */
    static CharSequence define(String word, String bookLang, int accent, int secondary) throws Exception {
        String w = word.trim();
        JSONObject res = null;
        for (String candidate : new String[]{w, w.toLowerCase(Locale.ROOT)}) {
            try {
                res = new JSONObject(get("https://en.wiktionary.org/api/rest_v1/page/definition/"
                        + Uri.encode(candidate.replace(' ', '_')) + "?redirect=true"));
                break;
            } catch (FileNotFoundException notFound) {
                if (candidate.equals(w.toLowerCase(Locale.ROOT))) return null;
            }
        }
        if (res == null) return null;

        // Book's language first, then English, then whatever else Wiktionary has.
        String want = base(bookLang);
        java.util.ArrayList<String> order = new java.util.ArrayList<>();
        if (!want.isEmpty() && res.has(want)) order.add(want);
        if (res.has("en") && !order.contains("en")) order.add("en");
        for (Iterator<String> it = res.keys(); it.hasNext(); ) {
            String k = it.next();
            if (!order.contains(k)) order.add(k);
        }

        SpannableStringBuilder sb = new SpannableStringBuilder();
        int parts = 0;
        for (String lang : order) {
            JSONArray entries = res.optJSONArray(lang);
            if (entries == null) continue;
            for (int i = 0; i < entries.length() && parts < 4; i++) {
                JSONObject e = entries.getJSONObject(i);
                JSONArray defs = e.optJSONArray("definitions");
                if (defs == null || defs.length() == 0) continue;
                if (sb.length() > 0) sb.append("\n\n");
                int s = sb.length();
                sb.append(e.optString("partOfSpeech"));
                if (order.size() > 1 || !lang.equals(want)) sb.append("  ·  ").append(e.optString("language"));
                sb.setSpan(new StyleSpan(Typeface.ITALIC), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                sb.setSpan(new ForegroundColorSpan(accent), s, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                int shown = 0;
                for (int d = 0; d < defs.length() && shown < 4; d++) {
                    JSONObject def = defs.getJSONObject(d);
                    String text = plain(def.optString("definition"));
                    if (text.isEmpty()) continue;
                    shown++;
                    sb.append("\n").append(String.valueOf(shown)).append(". ").append(text);
                    JSONArray ex = def.optJSONArray("examples");
                    if (ex != null && ex.length() > 0) {
                        String example = plain(ex.optString(0));
                        if (!example.isEmpty()) {
                            int es = sb.length();
                            sb.append("\n    “").append(example).append("”");
                            sb.setSpan(new ForegroundColorSpan(secondary), es, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                            sb.setSpan(new RelativeSizeSpan(0.92f), es, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                    }
                }
                if (shown > 0) parts++;
            }
            if (parts >= 4) break;
        }
        return sb.length() == 0 ? null : sb;
    }

    /** Machine translation of a word or passage. */
    static String translate(String text, String from, String to) throws Exception {
        String q = text.trim();
        if (q.length() > 450) q = q.substring(0, 450);
        String src = base(from);
        if (src.isEmpty() || src.equals(base(to))) src = "Autodetect";
        JSONObject o = new JSONObject(get("https://api.mymemory.translated.net/get?q=" + Uri.encode(q)
                + "&langpair=" + Uri.encode(src + "|" + to)));
        int status = o.optInt("responseStatus", 200);
        String out = o.optJSONObject("responseData") != null ? o.getJSONObject("responseData").optString("translatedText") : "";
        if (status != 200 || out.isEmpty()) {
            String why = o.optString("responseDetails");
            throw new Exception(why.isEmpty() ? "Translation unavailable" : why);
        }
        return plain(out);
    }
}
