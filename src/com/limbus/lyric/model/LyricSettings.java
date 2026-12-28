package com.limbus.lyric.model;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

public class LyricSettings {
    private static final String PREF = "limbus_lyric_settings";

    public static final String PRESET_GENERAL = "通用";
    public static final String PRESET_HEARTBREAK = "心碎";
    public static final String PRESET_COMMAND = "指令";
    public static final String PRESET_CUSTOM = "自定义";

    public static class TrackColorPreset {
        public final String trackKey;
        public final String displayName;
        public final int textColor;
        public final int strokeColor;
        public final int glowColor;

        public TrackColorPreset(String trackKey, String displayName, int textColor, int strokeColor, int glowColor) {
            this.trackKey = trackKey;
            this.displayName = displayName;
            this.textColor = textColor;
            this.strokeColor = strokeColor;
            this.glowColor = glowColor;
        }
    }

    public static final String FONT_SOURCE_HAN = "source_han";
    public static final String FONT_MIKODACS = "mikodacs";
    public static final String FONT_SYSTEM = "system";

    public static final String MODE_AUTO = "auto";
    public static final String MODE_CHINESE = "chinese";
    public static final String MODE_ENGLISH = "english";

    public static final String LYRIC_ORIG = "orig";
    public static final String LYRIC_TRANS = "trans";
    public static final String LYRIC_BILINGUAL = "bilingual";

    public static final String DUET_OFF = "off";
    public static final String DUET_AUTO = "auto";
    public static final String DUET_ALTERNATE = "alternate";

    public static final String DEFAULT_KEYWORD_RULES =
            "心碎=心碎\n" +
            "Lament=心碎\n" +
            "tears=心碎\n" +
            "指令=指令\n" +
            "Command=指令\n" +
            "Order=指令\n" +
            "燃烧=#ff6644,#b82000\n" +
            "Burn=#ff6644,#b82000\n" +
            "Flame=#ff6644,#b82000";

    public String presetName = PRESET_GENERAL;
    public int textColor = Color.parseColor("#fffeef");
    public int strokeColor = Color.parseColor("#d8a523");
    public int glowColor = Color.parseColor("#d8a523");

    public float fontSizeSp = 24f;
    public String fontChoice = FONT_SOURCE_HAN;
    public String renderMode = MODE_AUTO;
    public String lyricLangMode = LYRIC_BILINGUAL;

    public float strokeWidth = 1.2f;
    public float spacingPx = 4f;
    public int angleMin = -10;
    public int angleMax = 10;

    public boolean glowEnabled = true;
    public float glowSize = 5f;
    public int glowAlpha = 90;

    public int shakeIntensity = 3;
    public int shakeSpeedMs = 140;
    public int fadeSpeed = 8;
    public float riseSpeed = 1.0f;

    public boolean perspectiveEnabled = true;
    public int opacityPercent = 100;

    public int lingerCount = 1;
    public int previewCount = 0;
    public boolean previewKeepDim = true;
    public boolean hideOnPause = true;
    public boolean filterCredits = true;
    public boolean filterInst = true;

    // New v3.2 features: YRC word timing, keyword effects, duet coloring
    public boolean useYrcWordTiming = true;
    public boolean keywordEffectEnabled = true;
    public String keywordRules = DEFAULT_KEYWORD_RULES;
    public String duetMode = DUET_OFF;
    public int duetTextColor = Color.parseColor("#ffd6ee");
    public int duetStrokeColor = Color.parseColor("#d63b8e");
    public int duetGlowColor = Color.parseColor("#ff5ab4");

    public int lyricOffsetMs = 0;
    public int marginTimeMs = 1500;
    public int maxIntervalMs = 16000;
    public int maxDurationMs = 5000;

    public int posXMin = 5;
    public int posXMax = 88;
    public int posYMin = 10;
    public int posYMax = 78;

    public void applyPreset(String name) {
        presetName = name;
        if (PRESET_CUSTOM.equals(name)) {
            return;
        }
        int[] c = presetColors(name);
        textColor = c[0];
        strokeColor = c[1];
        glowColor = c[2];
    }

    public static String formatHex(int color) {
        return String.format(Locale.US, "#%06X", (0xFFFFFF & color));
    }

    public static String normalizeTrackKey(String raw) {
        if (raw == null) return "";
        return raw.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public LyricSettings copyWithColors(int tc, int sc, int gc, String pName) {
        LyricSettings c = new LyricSettings();
        c.presetName = pName;
        c.textColor = tc;
        c.strokeColor = sc;
        c.glowColor = gc;
        c.fontSizeSp = this.fontSizeSp;
        c.fontChoice = this.fontChoice;
        c.renderMode = this.renderMode;
        c.lyricLangMode = this.lyricLangMode;
        c.strokeWidth = this.strokeWidth;
        c.spacingPx = this.spacingPx;
        c.angleMin = this.angleMin;
        c.angleMax = this.angleMax;
        c.glowEnabled = this.glowEnabled;
        c.glowSize = this.glowSize;
        c.glowAlpha = this.glowAlpha;
        c.shakeIntensity = this.shakeIntensity;
        c.shakeSpeedMs = this.shakeSpeedMs;
        c.fadeSpeed = this.fadeSpeed;
        c.riseSpeed = this.riseSpeed;
        c.perspectiveEnabled = this.perspectiveEnabled;
        c.opacityPercent = this.opacityPercent;
        c.lingerCount = this.lingerCount;
        c.previewCount = this.previewCount;
        c.previewKeepDim = this.previewKeepDim;
        c.hideOnPause = this.hideOnPause;
        c.filterCredits = this.filterCredits;
        c.filterInst = this.filterInst;
        c.useYrcWordTiming = this.useYrcWordTiming;
        c.keywordEffectEnabled = this.keywordEffectEnabled;
        c.keywordRules = this.keywordRules;
        c.duetMode = this.duetMode;
        c.duetTextColor = this.duetTextColor;
        c.duetStrokeColor = this.duetStrokeColor;
        c.duetGlowColor = this.duetGlowColor;
        c.lyricOffsetMs = this.lyricOffsetMs;
        c.marginTimeMs = this.marginTimeMs;
        c.maxIntervalMs = this.maxIntervalMs;
        c.maxDurationMs = this.maxDurationMs;
        c.posXMin = this.posXMin;
        c.posXMax = this.posXMax;
        c.posYMin = this.posYMin;
        c.posYMax = this.posYMax;
        return c;
    }

    public static LyricSettings loadForTrack(Context ctx, String... candidateNames) {
        LyricSettings base = load(ctx);
        TrackColorPreset hit = findTrackPreset(ctx, candidateNames);
        if (hit != null) {
            return base.copyWithColors(hit.textColor, hit.strokeColor, hit.glowColor, PRESET_CUSTOM);
        }
        return base;
    }

    public static void saveTrackPreset(Context ctx, String displayName, int textColor, int strokeColor, int glowColor) {
        String key = normalizeTrackKey(displayName);
        if (key.isEmpty()) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            JSONObject root = new JSONObject(sp.getString("trackPresetsJson", "{}"));
            JSONObject item = new JSONObject();
            item.put("name", displayName.trim());
            item.put("text", textColor);
            item.put("stroke", strokeColor);
            item.put("glow", glowColor);
            root.put(key, item);
            sp.edit().putString("trackPresetsJson", root.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static TrackColorPreset findTrackPreset(Context ctx, String... candidateNames) {
        if (ctx == null || candidateNames == null) return null;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            JSONObject root = new JSONObject(sp.getString("trackPresetsJson", "{}"));
            for (String cand : candidateNames) {
                String key = normalizeTrackKey(cand);
                if (key.isEmpty()) continue;
                JSONObject item = root.optJSONObject(key);
                if (item != null) {
                    return new TrackColorPreset(
                            key,
                            item.optString("name", cand.trim()),
                            item.optInt("text", Color.parseColor("#fffeef")),
                            item.optInt("stroke", Color.parseColor("#d8a523")),
                            item.optInt("glow", Color.parseColor("#d8a523"))
                    );
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    public static void deleteTrackPreset(Context ctx, String trackKey) {
        if (ctx == null || trackKey == null) return;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            JSONObject root = new JSONObject(sp.getString("trackPresetsJson", "{}"));
            root.remove(trackKey);
            sp.edit().putString("trackPresetsJson", root.toString()).apply();
        } catch (Throwable ignored) {
        }
    }

    public static List<TrackColorPreset> listTrackPresets(Context ctx) {
        List<TrackColorPreset> out = new ArrayList<>();
        if (ctx == null) return out;
        SharedPreferences sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
        try {
            JSONObject root = new JSONObject(sp.getString("trackPresetsJson", "{}"));
            Iterator<String> it = root.keys();
            while (it.hasNext()) {
                String k = it.next();
                JSONObject item = root.optJSONObject(k);
                if (item == null) continue;
                out.add(new TrackColorPreset(
                        k,
                        item.optString("name", k),
                        item.optInt("text", Color.parseColor("#fffeef")),
                        item.optInt("stroke", Color.parseColor("#d8a523")),
                        item.optInt("glow", Color.parseColor("#d8a523"))
                ));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    public static int[] presetColors(String name) {
        if (PRESET_HEARTBREAK.equals(name)) {
            return new int[]{
                    Color.parseColor("#b223cb"),
                    Color.parseColor("#991eaf"),
                    Color.parseColor("#b223cb")
            };
        } else if (PRESET_COMMAND.equals(name)) {
            return new int[]{
                    Color.parseColor("#00ffff"),
                    Color.parseColor("#00aaff"),
                    Color.parseColor("#00aaff")
            };
        }
        return new int[]{
                Color.parseColor("#fffeef"),
                Color.parseColor("#d8a523"),
                Color.parseColor("#d8a523")
        };
    }

    /**
     * Resolves effective {textColor, strokeColor, glowColor} for a given line,
     * applying keyword effect rules first, then duet secondary color, else base preset.
     */
    public int[] resolveLinePalette(String lineText, boolean useDuetSecondary) {
        if (keywordEffectEnabled && lineText != null && !lineText.isEmpty() && keywordRules != null) {
            String lower = lineText.toLowerCase();
            String[] rules = keywordRules.split("\\r?\\n");
            for (String raw : rules) {
                String rule = raw.trim();
                if (rule.isEmpty() || rule.startsWith("#")) continue;
                int eq = rule.indexOf('=');
                if (eq <= 0 || eq >= rule.length() - 1) continue;
                String kw = rule.substring(0, eq).trim().toLowerCase();
                String val = rule.substring(eq + 1).trim();
                if (kw.isEmpty() || !lower.contains(kw)) continue;

                if (PRESET_HEARTBREAK.equals(val) || PRESET_COMMAND.equals(val) || PRESET_GENERAL.equals(val)) {
                    return presetColors(val);
                }
                if (val.startsWith("#")) {
                    String[] parts = val.split(",");
                    try {
                        int tc = Color.parseColor(parts[0].trim());
                        int sc = parts.length > 1 ? Color.parseColor(parts[1].trim()) : tc;
                        int gc = parts.length > 2 ? Color.parseColor(parts[2].trim()) : sc;
                        return new int[]{tc, sc, gc};
                    } catch (IllegalArgumentException ignored) {
                    }
                }
            }
        }
        if (useDuetSecondary) {
            return new int[]{duetTextColor, duetStrokeColor, duetGlowColor};
        }
        return new int[]{textColor, strokeColor, glowColor};
    }

    public static LyricSettings load(Context ctx) {
        SharedPreferences sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
        LyricSettings s = new LyricSettings();
        s.presetName = sp.getString("presetName", PRESET_GENERAL);
        s.applyPreset(s.presetName);
        s.textColor = sp.getInt("textColor", s.textColor);
        s.strokeColor = sp.getInt("strokeColor", s.strokeColor);
        s.glowColor = sp.getInt("glowColor", s.glowColor);
        s.fontSizeSp = sp.getFloat("fontSizeSp", 24f);
        s.fontChoice = sp.getString("fontChoice", FONT_SOURCE_HAN);
        s.renderMode = sp.getString("renderMode", MODE_AUTO);
        s.lyricLangMode = sp.getString("lyricLangMode", LYRIC_BILINGUAL);
        s.glowEnabled = sp.getBoolean("glowEnabled", true);
        s.shakeIntensity = sp.getInt("shakeIntensity", 3);
        s.perspectiveEnabled = sp.getBoolean("perspectiveEnabled", true);
        s.opacityPercent = sp.getInt("opacityPercent", 100);
        s.fadeSpeed = sp.getInt("fadeSpeed", 8);
        s.lingerCount = sp.getInt("lingerCount", 1);
        s.previewCount = sp.getInt("previewCount", 0);
        s.previewKeepDim = sp.getBoolean("previewKeepDim", true);
        s.hideOnPause = sp.getBoolean("hideOnPause", true);
        s.filterCredits = sp.getBoolean("filterCredits", true);
        s.filterInst = sp.getBoolean("filterInst", true);
        s.useYrcWordTiming = sp.getBoolean("useYrcWordTiming", true);
        s.keywordEffectEnabled = sp.getBoolean("keywordEffectEnabled", true);
        s.keywordRules = sp.getString("keywordRules", DEFAULT_KEYWORD_RULES);
        s.duetMode = sp.getString("duetMode", DUET_OFF);
        s.duetTextColor = sp.getInt("duetTextColor", s.duetTextColor);
        s.duetStrokeColor = sp.getInt("duetStrokeColor", s.duetStrokeColor);
        s.duetGlowColor = sp.getInt("duetGlowColor", s.duetGlowColor);
        s.lyricOffsetMs = sp.getInt("lyricOffsetMs", 0);
        s.posYMin = sp.getInt("posYMin", 10);
        s.posYMax = sp.getInt("posYMax", 78);
        return s;
    }

    public void save(Context ctx) {
        SharedPreferences.Editor ed = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit();
        ed.putString("presetName", presetName);
        ed.putInt("textColor", textColor);
        ed.putInt("strokeColor", strokeColor);
        ed.putInt("glowColor", glowColor);
        ed.putFloat("fontSizeSp", fontSizeSp);
        ed.putString("fontChoice", fontChoice);
        ed.putString("renderMode", renderMode);
        ed.putString("lyricLangMode", lyricLangMode);
        ed.putBoolean("glowEnabled", glowEnabled);
        ed.putInt("shakeIntensity", shakeIntensity);
        ed.putBoolean("perspectiveEnabled", perspectiveEnabled);
        ed.putInt("opacityPercent", opacityPercent);
        ed.putInt("fadeSpeed", fadeSpeed);
        ed.putInt("lingerCount", lingerCount);
        ed.putInt("previewCount", previewCount);
        ed.putBoolean("previewKeepDim", previewKeepDim);
        ed.putBoolean("hideOnPause", hideOnPause);
        ed.putBoolean("filterCredits", filterCredits);
        ed.putBoolean("filterInst", filterInst);
        ed.putBoolean("useYrcWordTiming", useYrcWordTiming);
        ed.putBoolean("keywordEffectEnabled", keywordEffectEnabled);
        ed.putString("keywordRules", keywordRules);
        ed.putString("duetMode", duetMode);
        ed.putInt("duetTextColor", duetTextColor);
        ed.putInt("duetStrokeColor", duetStrokeColor);
        ed.putInt("duetGlowColor", duetGlowColor);
        ed.putInt("lyricOffsetMs", lyricOffsetMs);
        ed.putInt("posYMin", posYMin);
        ed.putInt("posYMax", posYMax);
        ed.apply();
    }
}
