package io.github.neah4ha.ember;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;

import org.json.JSONObject;

/** Reader display settings + the colour maths for themes and the night light. */
public final class Prefs {

    // Light, Sepia, Dark, Black  — {page, text, secondary text, link}
    static final String[] THEME_NAMES = {"Light", "Sepia", "Dark", "Black"};
    static final int[][] THEMES = {
            {0xFFFFFFFF, 0xFF1F1F1F, 0xFF5F6368, 0xFF1A73E8},
            {0xFFF8F1E3, 0xFF4F3B2A, 0xFF7A6652, 0xFF9C5A1F},
            {0xFF202124, 0xFFE3E3E3, 0xFF9AA0A6, 0xFF8AB4F8},
            {0xFF000000, 0xFFC4C7C5, 0xFF8E918F, 0xFF8AB4F8},
    };

    static final String[] FONT_IDS = {"original", "literata", "serif", "sans", "mono"};
    static final String[] FONT_NAMES = {"Original", "Literata", "Serif", "Sans", "Mono"};
    static final int[] MARGINS = {10, 22, 40};

    int theme, size, margin;
    String font, align;
    float lineHeight, warmth, intensity, brightness;
    boolean night, publisher, volumeKeys, keepOn;

    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("reader", 0);
        theme = sp.getInt("theme", 0);
        size = sp.getInt("size", 19);
        margin = sp.getInt("margin", 1);
        font = sp.getString("font", "literata");
        align = sp.getString("align", "left");
        if (sp.getInt("v", 1) < 2) {
            // 1.3.0: justified text on a phone-width column leaves big gaps between words,
            // and splitting words is unwanted, so switch everyone to left-aligned once.
            align = "left";
            sp.edit().putString("align", align).putInt("v", 2).apply();
        }
        lineHeight = sp.getFloat("lh", 1.6f);
        night = sp.getBoolean("night", false);
        warmth = sp.getFloat("warmth", 0.5f);
        intensity = sp.getFloat("intensity", 0.6f);
        brightness = sp.getFloat("brightness", -1f);
        publisher = sp.getBoolean("publisher", true);
        volumeKeys = sp.getBoolean("volkeys", true);
        keepOn = sp.getBoolean("keepon", false);
    }

    void save() {
        sp.edit().putInt("theme", theme).putInt("size", size).putInt("margin", margin)
                .putString("font", font).putString("align", align).putFloat("lh", lineHeight)
                .putBoolean("night", night).putFloat("warmth", warmth).putFloat("intensity", intensity)
                .putFloat("brightness", brightness).putBoolean("publisher", publisher)
                .putBoolean("volkeys", volumeKeys).putBoolean("keepon", keepOn).apply();
    }

    /**
     * Night light filter colour. Works like a warm screen filter (multiply):
     * white turns amber/orange, black stays black. warmth 0 = amber, 1 = deep orange.
     */
    int filter() {
        if (!night) return Color.WHITE;
        float w = clamp(warmth), k = clamp(intensity);
        float g = lerp(196, 112, w), b = lerp(110, 12, w);  // full-strength tint
        return Color.rgb(255, Math.round(lerp(255, g, k)), Math.round(lerp(255, b, k)));
    }

    static int mul(int c, int f) {
        return Color.argb(Color.alpha(c),
                Color.red(c) * Color.red(f) / 255,
                Color.green(c) * Color.green(f) / 255,
                Color.blue(c) * Color.blue(f) / 255);
    }

    /** Night light on a dark theme: pure black page, amber text. */
    static final int[] NIGHT_DARK = {0xFF000000, 0xFFEBA365, 0xFF9C7048, 0xFFF5C28E};

    boolean nightDark(int t) { return night && t >= 2; }

    /** {page, text, secondary, link} for theme t with the current night light. */
    int[] colors(int t) {
        if (nightDark(t)) return NIGHT_DARK;
        int f = filter();
        return new int[]{mul(THEMES[t][0], f), mul(THEMES[t][1], f), mul(THEMES[t][2], f), mul(THEMES[t][3], f)};
    }

    int bg() { return colors(theme)[0]; }
    int fg() { return colors(theme)[1]; }
    int fg2() { return colors(theme)[2]; }
    int link() { return colors(theme)[3]; }
    boolean lightBg() { return theme < 2; }

    static String css(int c) {
        return String.format("#%06x", c & 0xFFFFFF);
    }

    /** What reader.js needs to style the page. */
    JSONObject toJs() {
        try {
            return new JSONObject().put("bg", css(bg())).put("fg", css(fg())).put("link", css(link()))
                    .put("font", font).put("size", size).put("lh", (double) lineHeight)
                    .put("margin", MARGINS[Math.max(0, Math.min(2, margin))]).put("align", align)
                    .put("light", lightBg()).put("night", night).put("publisher", publisher);
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    static float clamp(float v) { return Math.max(0, Math.min(1, v)); }
    static float lerp(float a, float b, float t) { return a + (b - a) * t; }
}
