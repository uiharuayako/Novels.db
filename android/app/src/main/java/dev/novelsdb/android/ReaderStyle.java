package dev.novelsdb.android;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class ReaderStyle {
    enum FlipMode {
        COVER("左右覆盖"),
        SIMULATION("仿真翻页"),
        SLIDE("左右平移"),
        SCROLL("上下翻页"),
        NONE("无动画");

        final String label;

        FlipMode(String label) { this.label = label; }

        static FlipMode fromName(String name) {
            if (name != null) {
                for (FlipMode mode : values()) {
                    if (mode.name().equals(name)) return mode;
                }
            }
            return COVER;
        }
    }

    enum FontChoice {
        SYSTEM("系统字体", Typeface.SANS_SERIF),
        SERIF("衬线宋体", Typeface.SERIF),
        MONO("等宽字体", Typeface.MONOSPACE);

        final String label;
        final Typeface typeface;

        FontChoice(String label, Typeface typeface) {
            this.label = label;
            this.typeface = typeface;
        }

        FontChoice next() {
            FontChoice[] all = values();
            return all[(ordinal() + 1) % all.length];
        }

        static FontChoice fromName(String name) {
            if (name != null) {
                for (FontChoice choice : values()) {
                    if (choice.name().equals(name)) return choice;
                }
            }
            return SYSTEM;
        }
    }

    record PaperTheme(String name, int bg, int text, int muted, int highlightBg,
                      int highlightText, int swatch, boolean dark) {}

    record SpacingPreset(float lineMult, float lineExtraDp, int hPadDp, int vPadDp) {}

    record Bookmark(int offset, String chapter, String excerpt, long createdAt) {}

    static final PaperTheme[] THEMES = {
        new PaperTheme("柔白纸", 0xFFF6F5F3, 0xFF222222, 0xFF8E8E8C, 0xFFFFDE86, 0xFF222222, 0xFFF6F5F3, false),
        new PaperTheme("羊皮纸", 0xFFE5D8B9, 0xFF362B1E, 0xFF7D6E59, 0xFFF5C76B, 0xFF362B1E, 0xFFE5D8B9, false),
        new PaperTheme("暖灰纸", 0xFFE5DED6, 0xFF2A2623, 0xFF7E7770, 0xFFF2CE7E, 0xFF2A2623, 0xFFE5DED6, false),
        new PaperTheme("护眼绿", 0xFFCFDBC1, 0xFF233221, 0xFF647660, 0xFFE8DE88, 0xFF233221, 0xFFCFDBC1, false),
        new PaperTheme("夜间黑", 0xFF1B1B1D, 0xFFB8B8BA, 0xFF727275, 0xFF5A4A1F, 0xFFE8E8EA, 0xFF383435, true)
    };

    static final int DARK_THEME_INDEX = 4;

    static final SpacingPreset[] SPACINGS = {
        new SpacingPreset(1.15f, 2f, 18, 8),
        new SpacingPreset(1.32f, 4f, 22, 10),
        new SpacingPreset(1.52f, 6f, 24, 12),
        new SpacingPreset(1.75f, 8f, 26, 14)
    };

    static final int MIN_FONT_SIZE = 14;
    static final int MAX_FONT_SIZE = 32;

    private static final String KEY_THEME = "reader.theme";
    private static final String KEY_NIGHT = "reader.night";
    private static final String KEY_FONT_SIZE = "reader.fontSize";
    private static final String KEY_SPACING = "reader.spacing";
    private static final String KEY_FONT = "reader.font";
    private static final String KEY_FLIP = "reader.flip";
    private static final String KEY_SYS_BRIGHTNESS = "reader.sysBrightness";
    private static final String KEY_BRIGHTNESS = "reader.brightness";
    private static final String KEY_EYE_CARE = "reader.eyeCare";

    private final SharedPreferences prefs;
    private int themeIndex;
    private boolean nightMode;
    private int fontSize;
    private int spacingIndex;
    private FontChoice fontChoice;
    private FlipMode flipMode;
    private boolean systemBrightness;
    private float brightness;
    private boolean eyeCare;

    ReaderStyle(SharedPreferences prefs) {
        this.prefs = prefs;
        themeIndex = clamp(prefs.getInt(KEY_THEME, 0), 0, DARK_THEME_INDEX - 1);
        nightMode = prefs.getBoolean(KEY_NIGHT, false);
        fontSize = clamp(prefs.getInt(KEY_FONT_SIZE, 20), MIN_FONT_SIZE, MAX_FONT_SIZE);
        spacingIndex = clamp(prefs.getInt(KEY_SPACING, 1), 0, SPACINGS.length - 1);
        fontChoice = FontChoice.fromName(prefs.getString(KEY_FONT, FontChoice.SYSTEM.name()));
        flipMode = FlipMode.fromName(prefs.getString(KEY_FLIP, FlipMode.COVER.name()));
        systemBrightness = prefs.getBoolean(KEY_SYS_BRIGHTNESS, true);
        brightness = Math.max(0.05f, Math.min(1.0f, prefs.getFloat(KEY_BRIGHTNESS, 0.5f)));
        eyeCare = prefs.getBoolean(KEY_EYE_CARE, false);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    int themeIndex() { return nightMode ? DARK_THEME_INDEX : themeIndex; }
    boolean isNightMode() { return nightMode; }
    int fontSize() { return fontSize; }
    int spacingIndex() { return spacingIndex; }
    SpacingPreset spacing() { return SPACINGS[spacingIndex]; }
    FontChoice fontChoice() { return fontChoice; }
    FlipMode flipMode() { return flipMode; }
    boolean systemBrightness() { return systemBrightness; }
    float brightness() { return brightness; }
    boolean eyeCare() { return eyeCare; }

    PaperTheme activeTheme() {
        return nightMode ? THEMES[DARK_THEME_INDEX] : THEMES[themeIndex];
    }

    void selectSwatch(int index) {
        if (index == DARK_THEME_INDEX) {
            nightMode = true;
        } else {
            themeIndex = clamp(index, 0, DARK_THEME_INDEX - 1);
            nightMode = false;
        }
        prefs.edit().putInt(KEY_THEME, themeIndex).putBoolean(KEY_NIGHT, nightMode).apply();
    }

    void toggleNightMode() {
        nightMode = !nightMode;
        prefs.edit().putBoolean(KEY_NIGHT, nightMode).apply();
    }

    boolean stepFontSize(int delta) {
        int next = clamp(fontSize + delta, MIN_FONT_SIZE, MAX_FONT_SIZE);
        if (next == fontSize) return false;
        fontSize = next;
        prefs.edit().putInt(KEY_FONT_SIZE, fontSize).apply();
        return true;
    }

    void setSpacingIndex(int index) {
        int next = clamp(index, 0, SPACINGS.length - 1);
        if (next == spacingIndex) return;
        spacingIndex = next;
        prefs.edit().putInt(KEY_SPACING, spacingIndex).apply();
    }

    void cycleFont() {
        fontChoice = fontChoice.next();
        prefs.edit().putString(KEY_FONT, fontChoice.name()).apply();
    }

    void setFlipMode(FlipMode mode) {
        flipMode = mode;
        prefs.edit().putString(KEY_FLIP, flipMode.name()).apply();
    }

    void setSystemBrightness(boolean enabled) {
        systemBrightness = enabled;
        prefs.edit().putBoolean(KEY_SYS_BRIGHTNESS, systemBrightness).apply();
    }

    void setBrightness(float value) {
        brightness = Math.max(0.05f, Math.min(1.0f, value));
        systemBrightness = false;
        prefs.edit().putFloat(KEY_BRIGHTNESS, brightness).putBoolean(KEY_SYS_BRIGHTNESS, false).apply();
    }

    void setEyeCare(boolean enabled) {
        eyeCare = enabled;
        prefs.edit().putBoolean(KEY_EYE_CARE, eyeCare).apply();
    }

    boolean isDark(boolean ink) { return !ink && nightMode; }

    int pageBg(boolean ink) { return ink ? Color.WHITE : activeTheme().bg(); }
    int pageText(boolean ink) { return ink ? Color.BLACK : activeTheme().text(); }
    int pageMuted(boolean ink) { return ink ? 0xFF444444 : activeTheme().muted(); }
    int highlightBg(boolean ink) { return ink ? Color.BLACK : activeTheme().highlightBg(); }
    int highlightText(boolean ink) { return ink ? Color.WHITE : activeTheme().highlightText(); }

    int chromeBg(boolean ink) {
        if (ink) return Color.WHITE;
        return nightMode ? 0xFF222224 : 0xFFF7F7F7;
    }

    int pillBg(boolean ink) {
        if (ink) return 0xFFF0F0F0;
        return nightMode ? 0xFF323236 : 0xFFEBEBEB;
    }

    int activePillBg(boolean ink) {
        if (ink) return Color.BLACK;
        return nightMode ? 0xFF525256 : 0xFF5B5B5B;
    }

    int activePillText(boolean ink) {
        if (ink) return Color.WHITE;
        return nightMode ? 0xFFECECEE : Color.WHITE;
    }

    int chromeText(boolean ink) {
        if (ink) return Color.BLACK;
        return nightMode ? 0xFFDCDCE0 : 0xFF222222;
    }

    int chromeMuted(boolean ink) {
        if (ink) return 0xFF555555;
        return nightMode ? 0xFF85858A : 0xFF8C8C8C;
    }

    int divider(boolean ink) {
        if (ink) return 0xFFCCCCCC;
        return nightMode ? 0xFF333336 : 0xFFE8E8E6;
    }

    int activeBorder(boolean ink) {
        if (ink) return Color.BLACK;
        return nightMode ? 0xFFDCDCE0 : 0xFF222222;
    }

    int seekFilled(boolean ink) {
        if (ink) return Color.BLACK;
        return nightMode ? 0xFF4C4C52 : 0xFFD4D4D4;
    }

    int seekThumb(boolean ink) {
        if (ink) return Color.WHITE;
        return nightMode ? 0xFFE4E4E8 : 0xFFFAFAFA;
    }

    int switchOn(boolean ink) {
        if (ink) return Color.BLACK;
        return nightMode ? 0xFF4B8BF5 : 0xFF3C7EF4;
    }

    int switchOff(boolean ink) {
        if (ink) return 0xFFAAAAAA;
        return nightMode ? 0xFF4A4A4E : 0xFFCACBCC;
    }

    int scrim(boolean ink) {
        if (ink) return 0x44000000;
        return nightMode ? 0x88000000 : 0x66000000;
    }

    int sheetGap(boolean ink) {
        if (ink) return 0xFFEEEEEE;
        return nightMode ? 0xFF18181A : 0xFFEDEDEB;
    }

    List<Bookmark> bookmarks(String bookId) {
        List<Bookmark> items = new ArrayList<>();
        if (bookId == null || bookId.isEmpty()) return items;
        String raw = prefs.getString("bookmarks:" + bookId, "");
        if (raw.isEmpty()) return items;
        try {
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject obj = array.getJSONObject(i);
                items.add(new Bookmark(
                    obj.optInt("offset", 0),
                    obj.optString("chapter", ""),
                    obj.optString("excerpt", ""),
                    obj.optLong("createdAt", 0L)));
            }
        } catch (JSONException ignored) {
            return new ArrayList<>();
        }
        return items;
    }

    boolean hasBookmarkNear(String bookId, int startOffset, int endOffset) {
        for (Bookmark item : bookmarks(bookId)) {
            if (item.offset() >= startOffset && item.offset() < Math.max(startOffset + 1, endOffset)) {
                return true;
            }
        }
        return false;
    }

    boolean toggleBookmark(String bookId, int offset, String chapter, String excerpt, int pageStart, int pageEnd) {
        if (bookId == null || bookId.isEmpty()) return false;
        List<Bookmark> items = bookmarks(bookId);
        int end = Math.max(pageStart + 1, pageEnd);
        boolean removed = items.removeIf(item -> item.offset() >= pageStart && item.offset() < end);
        if (!removed) {
            items.add(0, new Bookmark(offset, chapter == null ? "" : chapter,
                excerpt == null ? "" : excerpt, System.currentTimeMillis()));
        }
        saveBookmarks(bookId, items);
        return !removed;
    }

    void removeBookmark(String bookId, int offset) {
        if (bookId == null || bookId.isEmpty()) return;
        List<Bookmark> items = bookmarks(bookId);
        if (items.removeIf(item -> item.offset() == offset)) {
            saveBookmarks(bookId, items);
        }
    }

    private void saveBookmarks(String bookId, List<Bookmark> items) {
        JSONArray array = new JSONArray();
        for (Bookmark item : items) {
            try {
                JSONObject obj = new JSONObject();
                obj.put("offset", item.offset());
                obj.put("chapter", item.chapter());
                obj.put("excerpt", item.excerpt());
                obj.put("createdAt", item.createdAt());
                array.put(obj);
            } catch (JSONException ignored) { }
        }
        prefs.edit().putString("bookmarks:" + bookId, array.toString()).apply();
    }
}
