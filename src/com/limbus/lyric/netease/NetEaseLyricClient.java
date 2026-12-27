package com.limbus.lyric.netease;

import com.limbus.lyric.engine.LyricParser;
import com.limbus.lyric.model.LyricLine;
import com.limbus.lyric.model.LyricSettings;
import com.limbus.lyric.util.AppLog;
import com.limbus.lyric.util.HttpUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * NetEase Cloud Music lyric search + candidate scoring + YRC word-timing + bilingual merge.
 */
public class NetEaseLyricClient {
    private static final Pattern BRACKETS = Pattern.compile("[（(【\\[][^\\n]*?[）)】\\]]");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    public static class SearchResult {
        public final List<LyricLine> lines;
        public final String matchedTitle;
        public final String matchedArtist;
        public final long durationMs;
        public final boolean fellBackFromBilingual;
        public final boolean usedYrc;

        public SearchResult(List<LyricLine> lines, String matchedTitle, String matchedArtist,
                            long durationMs, boolean fellBackFromBilingual, boolean usedYrc) {
            this.lines = lines;
            this.matchedTitle = matchedTitle;
            this.matchedArtist = matchedArtist;
            this.durationMs = durationMs;
            this.fellBackFromBilingual = fellBackFromBilingual;
            this.usedYrc = usedYrc;
        }
    }

    private static String normalize(String s) {
        if (s == null) return "";
        return SPACES.matcher(s).replaceAll("").toLowerCase();
    }

    private static Set<String> variants(String name) {
        Set<String> set = new HashSet<>();
        set.add(normalize(name));
        String stripped = normalize(BRACKETS.matcher(name == null ? "" : name).replaceAll(""));
        if (!stripped.isEmpty()) set.add(stripped);
        return set;
    }

    private static int matchScore(String candidateName, String requestName) {
        Set<String> req = variants(requestName);
        Set<String> cand = variants(candidateName);
        for (String a : req) {
            if (cand.contains(a)) return 3;
        }
        for (String a : req) {
            for (String b : cand) {
                if (!a.isEmpty() && !b.isEmpty() && (a.contains(b) || b.contains(a))) return 2;
            }
        }
        return 0;
    }

    public static SearchResult searchAndFetch(String songName, String artist, long durationMs, LyricSettings settings) {
        try {
            if (songName == null || songName.trim().isEmpty()) return null;
            if (settings.filterInst && LyricParser.isInstrumental(songName)) {
                AppLog.i("网易云跳过伴奏/纯音乐：" + songName);
                return new SearchResult(new ArrayList<>(), songName, artist, durationMs, false, false);
            }

            String keyword = (songName + " " + (artist == null ? "" : artist)).trim();
            String url = "https://music.163.com/api/search/get?s="
                    + URLEncoder.encode(keyword, StandardCharsets.UTF_8.name())
                    + "&type=1&limit=10";
            Map<String, String> headers = new HashMap<>();
            headers.put("Referer", "https://music.163.com/");
            HttpUtil.Response resp = HttpUtil.get(url, headers);
            JSONObject root = new JSONObject(resp.body);
            JSONObject resObj = root.optJSONObject("result");
            JSONArray songs = resObj != null ? resObj.optJSONArray("songs") : null;
            if (songs == null || songs.length() == 0) {
                if (artist != null && !artist.trim().isEmpty()) {
                    String url2 = "https://music.163.com/api/search/get?s="
                            + URLEncoder.encode(songName.trim(), StandardCharsets.UTF_8.name())
                            + "&type=1&limit=10";
                    resp = HttpUtil.get(url2, headers);
                    root = new JSONObject(resp.body);
                    resObj = root.optJSONObject("result");
                    songs = resObj != null ? resObj.optJSONArray("songs") : null;
                }
            }
            if (songs == null || songs.length() == 0) {
                AppLog.w("网易云搜索无结果：" + keyword);
                return null;
            }

            long bestId = -1;
            int bestScore = -1;
            long bestDurDiff = Long.MAX_VALUE;
            String bestName = songName;
            String bestArtist = artist == null ? "" : artist;
            long bestDur = durationMs;

            for (int i = 0; i < songs.length(); i++) {
                JSONObject s = songs.optJSONObject(i);
                if (s == null) continue;
                long id = s.optLong("id", -1);
                if (id <= 0) continue;
                String name = s.optString("name", "");
                int score = matchScore(name, songName);
                if (score <= 0) continue;
                long dur = s.optLong("duration", 0);
                long durDiff = (durationMs > 0 && dur > 0) ? Math.abs(dur - durationMs) : 1_000_000_000L;
                long clampedDiff = Math.min(durDiff, 15001L);

                if (score > bestScore || (score == bestScore && clampedDiff < bestDurDiff)) {
                    bestScore = score;
                    bestDurDiff = clampedDiff;
                    bestId = id;
                    bestName = name;
                    bestDur = dur;
                    JSONArray artistsArr = s.optJSONArray("artists");
                    if (artistsArr != null && artistsArr.length() > 0) {
                        StringBuilder sb = new StringBuilder();
                        for (int k = 0; k < artistsArr.length(); k++) {
                            if (k > 0) sb.append(", ");
                            sb.append(artistsArr.optJSONObject(k).optString("name", ""));
                        }
                        bestArtist = sb.toString();
                    }
                }
            }

            if (bestId <= 0) {
                AppLog.w("网易云候选校验全部不匹配：" + songName);
                return null;
            }

            AppLog.i("网易云命中：" + bestName + " - " + bestArtist + " (id=" + bestId + ")");
            // Request YRC (yv=1) + YRC translation (ytv=-1) + LRC (lv=1) + translation (tv=-1)
            String lrcUrl = "https://music.163.com/api/song/lyric?id=" + bestId + "&lv=1&kv=1&tv=-1&yv=1&ytv=-1";
            HttpUtil.Response lrcResp = HttpUtil.get(lrcUrl, headers);
            JSONObject lrcRoot = new JSONObject(lrcResp.body);

            JSONObject yrcObj = lrcRoot.optJSONObject("yrc");
            JSONObject ytlrcObj = lrcRoot.optJSONObject("ytlrc");
            JSONObject lrcObj = lrcRoot.optJSONObject("lrc");
            JSONObject tlyricObj = lrcRoot.optJSONObject("tlyric");

            String rawYrc = yrcObj != null ? yrcObj.optString("lyric", "") : "";
            String rawYtLrc = ytlrcObj != null ? ytlrcObj.optString("lyric", "") : "";
            String rawLrc = lrcObj != null ? lrcObj.optString("lyric", "") : "";
            String rawTrans = tlyricObj != null ? tlyricObj.optString("lyric", "") : "";

            List<LyricLine> origLines = new ArrayList<>();
            boolean usedYrc = false;
            if (settings.useYrcWordTiming && !rawYrc.trim().isEmpty()) {
                origLines = LyricParser.parseYrc(rawYrc);
                if (!origLines.isEmpty()) {
                    usedYrc = true;
                }
            }
            if (origLines.isEmpty()) {
                origLines = LyricParser.parseLrc(rawLrc);
            }

            List<LyricLine> transLines = !rawYtLrc.trim().isEmpty()
                    ? LyricParser.parseLrc(rawYtLrc)
                    : LyricParser.parseLrc(rawTrans);
            if (transLines.isEmpty() && !rawTrans.trim().isEmpty()) {
                transLines = LyricParser.parseLrc(rawTrans);
            }

            if (settings.filterCredits) {
                origLines = LyricParser.filterCredits(origLines);
                transLines = LyricParser.filterCredits(transLines);
            }

            List<LyricLine> chosen;
            boolean fellBack = false;
            if (LyricSettings.LYRIC_BILINGUAL.equals(settings.lyricLangMode)) {
                if (!origLines.isEmpty() && !transLines.isEmpty()) {
                    chosen = LyricParser.mergeBilingual(origLines, transLines, 600L);
                } else {
                    fellBack = true;
                    chosen = !origLines.isEmpty() ? origLines : transLines;
                }
            } else if (LyricSettings.LYRIC_TRANS.equals(settings.lyricLangMode)) {
                chosen = !transLines.isEmpty() ? transLines : origLines;
            } else {
                chosen = !origLines.isEmpty() ? origLines : transLines;
            }

            AppLog.i("网易云歌词解析完成：" + chosen.size() + " 句" + (usedYrc ? " [YRC真逐字]" : " [标准LRC]"));
            return new SearchResult(chosen, bestName, bestArtist, bestDur, fellBack, usedYrc);
        } catch (Throwable e) {
            AppLog.e("网易云歌词获取失败：" + songName, e);
            return null;
        }
    }
}
