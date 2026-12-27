package com.limbus.lyric.engine;

import com.limbus.lyric.model.LyricLine;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class LyricParser {
    private static final Pattern LRC_TS = Pattern.compile("\\[(\\d+):(\\d+)(?:[.:](\\d+))?]");
    private static final Pattern YRC_LINE = Pattern.compile("^\\[(\\d+),(\\d+)](.*)$");
    private static final Pattern YRC_WORD = Pattern.compile("\\((\\d+),(\\d+),\\d+\\)([^()]*)");
    private static final Pattern DEDUP_STRIP = Pattern.compile("[^0-9a-zA-Z\\u4e00-\\u9fff]+");

    private static final Pattern INST_PATTERN = Pattern.compile(
            "(\\(inst\\.?\\)|（inst\\.?）|\\[inst\\.?]|【inst\\.?】|\\binst\\.?$|instrumental|纯音乐|伴奏|off\\s*vocal|offvocal|カラオケ|karaoke)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern CREDIT_PATTERN = Pattern.compile(
            "(作词|作曲|编曲|制作人|OP[：:]|SP[：:]|原唱|翻唱|混音|录音|和声|监制|统筹|企划|出品|封面|" +
            "曲\\s*[：:]|词\\s*[：:]|吉他\\s*[：:]|贝斯\\s*[：:]|鼓\\s*[：:]|键盘\\s*[：:]|弦乐\\s*[：:]|" +
            "program(ming)?\\s*[：:]|produced\\s+by|written\\s+by|composed\\s+by|arranged\\s+by|mixed\\s+by|mastered\\s+by)",
            Pattern.CASE_INSENSITIVE);

    public static boolean isInstrumental(String title) {
        return title != null && INST_PATTERN.matcher(title).find();
    }

    /**
     * Parses NetEase YRC word-by-word format:
     * [13460,2760](13460,1050,0)Fly (14510,840,0)broken (15350,750,0)wings
     */
    public static List<LyricLine> parseYrc(String yrcText) {
        List<LyricLine> result = new ArrayList<>();
        if (yrcText == null || yrcText.trim().isEmpty()) return result;
        String[] lines = yrcText.split("\\r?\\n");
        for (String raw : lines) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("{")) continue;
            Matcher lm = YRC_LINE.matcher(trimmed);
            if (!lm.matches()) continue;
            long lineStart = Long.parseLong(lm.group(1));
            String body = lm.group(3);
            List<LyricLine.WordTiming> words = new ArrayList<>();
            StringBuilder full = new StringBuilder();
            Matcher wm = YRC_WORD.matcher(body);
            while (wm.find()) {
                long wStart = Long.parseLong(wm.group(1));
                long wDur = Long.parseLong(wm.group(2));
                String wText = wm.group(3);
                if (wText == null || wText.isEmpty()) continue;
                // Trim leading spaces only on very first token
                if (full.length() == 0) {
                    wText = wText.replaceAll("^\\s+", "");
                    if (wText.isEmpty()) continue;
                }
                words.add(new LyricLine.WordTiming(wStart, wDur, wText));
                full.append(wText);
            }
            String text = full.toString().trim();
            if (text.isEmpty() || words.isEmpty()) continue;
            result.add(new LyricLine(lineStart, text, words));
        }
        Collections.sort(result, Comparator.comparingLong(a -> a.timeMs));
        return result;
    }

    public static List<LyricLine> parseLrc(String lrcText) {
        List<LyricLine> result = new ArrayList<>();
        if (lrcText == null || lrcText.trim().isEmpty()) return result;
        String[] lines = lrcText.split("\\r?\\n");
        for (String raw : lines) {
            String trimmed = raw.trim();
            if (trimmed.isEmpty()) continue;
            List<Long> timestamps = new ArrayList<>();
            int lastEnd = 0;
            Matcher m = LRC_TS.matcher(trimmed);
            while (m.find()) {
                if (m.start() != lastEnd && !timestamps.isEmpty()) break;
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                String frac = m.group(3);
                long ms = (min * 60L + sec) * 1000L;
                if (frac != null) {
                    if (frac.length() >= 3) ms += Long.parseLong(frac.substring(0, 3));
                    else if (frac.length() == 2) ms += Long.parseLong(frac) * 10L;
                    else ms += Long.parseLong(frac) * 100L;
                }
                timestamps.add(ms);
                lastEnd = m.end();
            }
            if (timestamps.isEmpty()) continue;
            String text = trimmed.substring(lastEnd).trim();
            if (text.isEmpty()) continue;
            for (Long ts : timestamps) {
                result.add(new LyricLine(ts, text));
            }
        }
        Collections.sort(result, Comparator.comparingLong(a -> a.timeMs));
        return result;
    }

    public static List<LyricLine> parseBiliSubtitleJson(String jsonStr) throws Exception {
        List<LyricLine> result = new ArrayList<>();
        JSONObject root = new JSONObject(jsonStr);
        JSONArray body = root.optJSONArray("body");
        if (body == null) return result;
        for (int i = 0; i < body.length(); i++) {
            JSONObject item = body.optJSONObject(i);
            if (item == null) continue;
            double fromSec = item.optDouble("from", -1);
            String content = item.optString("content", "").trim();
            if (fromSec < 0 || content.isEmpty()) continue;
            long ms = Math.round(fromSec * 1000.0);
            result.add(new LyricLine(ms, content));
        }
        Collections.sort(result, Comparator.comparingLong(a -> a.timeMs));
        return result;
    }

    public static List<LyricLine> filterCredits(List<LyricLine> lines) {
        List<LyricLine> out = new ArrayList<>();
        for (LyricLine line : lines) {
            if (line.timeMs < 30000 && CREDIT_PATTERN.matcher(line.text).find()) {
                continue;
            }
            out.add(line);
        }
        return out.isEmpty() ? lines : out;
    }

    private static String normalizeForDedup(String s) {
        if (s == null) return "";
        return DEDUP_STRIP.matcher(s).replaceAll("").toLowerCase();
    }

    public static List<LyricLine> mergeBilingual(List<LyricLine> origin, List<LyricLine> trans, long maxGapMs) {
        if (origin == null || origin.isEmpty()) return trans == null ? new ArrayList<>() : new ArrayList<>(trans);
        if (trans == null || trans.isEmpty()) return new ArrayList<>(origin);

        List<LyricLine> merged = new ArrayList<>();
        Set<Integer> matched = new HashSet<>();
        int j = 0;
        for (LyricLine o : origin) {
            merged.add(o);
            while (j < trans.size() && trans.get(j).timeMs < o.timeMs - maxGapMs) {
                j++;
            }
            int bestIdx = -1;
            long bestDist = maxGapMs + 1;
            int k = j;
            while (k < trans.size() && trans.get(k).timeMs <= o.timeMs + maxGapMs) {
                if (!matched.contains(k)) {
                    long dist = Math.abs(trans.get(k).timeMs - o.timeMs);
                    if (dist < bestDist) {
                        bestIdx = k;
                        bestDist = dist;
                    }
                }
                k++;
            }
            if (bestIdx >= 0) {
                String tText = trans.get(bestIdx).text;
                if (!normalizeForDedup(tText).equals(normalizeForDedup(o.text))) {
                    matched.add(bestIdx);
                    merged.add(new LyricLine(o.timeMs, tText));
                }
            }
        }
        List<LyricLine> deduped = new ArrayList<>();
        for (LyricLine line : merged) {
            if (!deduped.isEmpty()) {
                LyricLine prev = deduped.get(deduped.size() - 1);
                if (prev.timeMs == line.timeMs && prev.text.equals(line.text)) continue;
            }
            deduped.add(line);
        }
        return deduped;
    }
}
