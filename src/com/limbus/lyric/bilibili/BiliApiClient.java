package com.limbus.lyric.bilibili;

import com.limbus.lyric.engine.LyricParser;
import com.limbus.lyric.model.LyricLine;
import com.limbus.lyric.util.AppLog;
import com.limbus.lyric.util.HttpUtil;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Bilibili video parser, WBI signer, CC/AI subtitle fetcher, and direct MP4 playurl fetcher.
 */
public class BiliApiClient {
    private static final int[] MIXIN_KEY_ENC_TAB = {
            46, 47, 18, 2, 53, 8, 23, 32, 15, 50, 10, 31, 58, 3, 45, 35,
            27, 43, 5, 49, 33, 9, 42, 19, 29, 28, 14, 39, 12, 38, 41, 13,
            37, 48, 7, 16, 24, 55, 40, 61, 26, 17, 0, 1, 60, 51, 30, 4,
            22, 25, 54, 21, 56, 59, 6, 63, 57, 62, 11, 36, 20, 34, 44, 52
    };

    private static final Pattern BV_PATTERN = Pattern.compile("(BV[0-9A-Za-z]{10})");
    private static final Pattern AV_PATTERN = Pattern.compile("(?i)av(\\d+)");
    private static final Pattern URL_PATTERN = Pattern.compile("https?://[^\\s\\u3000\"'<>]+");
    private static final Pattern PAGE_PATTERN = Pattern.compile("[?&]p=(\\d+)");

    public static class VideoPage {
        public final int page;
        public final long cid;
        public final String part;
        public final long durationSec;

        public VideoPage(int page, long cid, String part, long durationSec) {
            this.page = page;
            this.cid = cid;
            this.part = part;
            this.durationSec = durationSec;
        }
    }

    public static class VideoInfo {
        public final String bvid;
        public final long aid;
        public final String title;
        public final String owner;
        public final int initialPageIndex;
        public final List<VideoPage> pages;

        public VideoInfo(String bvid, long aid, String title, String owner, int initialPageIndex, List<VideoPage> pages) {
            this.bvid = bvid;
            this.aid = aid;
            this.title = title;
            this.owner = owner;
            this.initialPageIndex = initialPageIndex;
            this.pages = pages;
        }
    }

    public static class SubtitleTrack {
        public final String lan;
        public final String lanDoc;
        public final String url;
        public final boolean isAi;

        public SubtitleTrack(String lan, String lanDoc, String url, boolean isAi) {
            this.lan = lan;
            this.lanDoc = lanDoc;
            this.url = url;
            this.isAi = isAi;
        }

        @Override
        public String toString() {
            return lanDoc + " (" + lan + ")" + (isAi ? " [AI]" : "");
        }
    }

    private final BiliAuthManager auth;

    public BiliApiClient(BiliAuthManager auth) {
        this.auth = auth;
    }

    private Map<String, String> baseHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Referer", "https://www.bilibili.com/");
        h.put("Origin", "https://www.bilibili.com");
        String cookie = auth.buildCookieHeader();
        if (!cookie.isEmpty()) h.put("Cookie", cookie);
        return h;
    }

    public VideoInfo parseAndFetchVideo(String rawInput) throws Exception {
        String text = rawInput == null ? "" : rawInput.trim();
        if (text.isEmpty()) throw new IllegalArgumentException("请输入 B 站链接或 BV 号");

        // Resolve b23.tv or any short link
        Matcher urlM = URL_PATTERN.matcher(text);
        if (urlM.find()) {
            String foundUrl = urlM.group();
            if (foundUrl.contains("b23.tv") || foundUrl.contains("bili2233.cn")) {
                AppLog.i("解析 B 站短链：" + foundUrl);
                text = HttpUtil.resolveRedirect(foundUrl);
            }
        }

        int pageNum = 1;
        Matcher pm = PAGE_PATTERN.matcher(text);
        if (pm.find()) {
            try { pageNum = Math.max(1, Integer.parseInt(pm.group(1))); } catch (Exception ignored) {}
        }

        String apiUrl;
        Matcher bvm = BV_PATTERN.matcher(text);
        if (bvm.find()) {
            apiUrl = "https://api.bilibili.com/x/web-interface/view?bvid=" + bvm.group(1);
        } else {
            Matcher avm = AV_PATTERN.matcher(text);
            if (avm.find()) {
                apiUrl = "https://api.bilibili.com/x/web-interface/view?aid=" + avm.group(1);
            } else {
                throw new IllegalArgumentException("未识别到 BV 号或 av 号");
            }
        }

        HttpUtil.Response resp = HttpUtil.get(apiUrl, baseHeaders());
        JSONObject root = new JSONObject(resp.body);
        if (root.optInt("code", -1) != 0) {
            throw new IllegalStateException("获取视频信息失败: " + root.optString("message"));
        }
        JSONObject data = root.getJSONObject("data");
        String bvid = data.getString("bvid");
        long aid = data.optLong("aid", 0);
        String title = data.optString("title", bvid);
        JSONObject ownerObj = data.optJSONObject("owner");
        String owner = ownerObj != null ? ownerObj.optString("name", "") : "";

        List<VideoPage> pages = new ArrayList<>();
        JSONArray pagesArr = data.optJSONArray("pages");
        if (pagesArr != null) {
            for (int i = 0; i < pagesArr.length(); i++) {
                JSONObject p = pagesArr.getJSONObject(i);
                pages.add(new VideoPage(
                        p.optInt("page", i + 1),
                        p.getLong("cid"),
                        p.optString("part", "P" + (i + 1)),
                        p.optLong("duration", data.optLong("duration", 0))
                ));
            }
        }
        if (pages.isEmpty()) {
            pages.add(new VideoPage(1, data.getLong("cid"), title, data.optLong("duration", 0)));
        }
        int initIdx = Math.min(Math.max(0, pageNum - 1), pages.size() - 1);
        AppLog.i("解析视频成功：" + title + " (" + bvid + ", " + pages.size() + "P)");
        return new VideoInfo(bvid, aid, title, owner, initIdx, pages);
    }

    public List<SubtitleTrack> fetchSubtitles(String bvid, long cid) throws Exception {
        ensureWbiKeys();
        TreeMap<String, String> params = new TreeMap<>();
        params.put("bvid", bvid);
        params.put("cid", String.valueOf(cid));
        String signedQuery = signWbi(params);
        String url = "https://api.bilibili.com/x/player/wbi/v2?" + signedQuery;

        HttpUtil.Response resp = HttpUtil.get(url, baseHeaders());
        JSONObject root = new JSONObject(resp.body);
        if (root.optInt("code", -1) != 0) {
            throw new IllegalStateException("获取字幕列表失败: " + root.optString("message"));
        }
        JSONObject data = root.optJSONObject("data");
        JSONObject subObj = data != null ? data.optJSONObject("subtitle") : null;
        JSONArray arr = subObj != null ? subObj.optJSONArray("subtitles") : null;

        List<SubtitleTrack> tracks = new ArrayList<>();
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String subUrl = item.optString("subtitle_url", "");
                if (subUrl.isEmpty()) continue;
                if (subUrl.startsWith("//")) subUrl = "https:" + subUrl;
                String lan = item.optString("lan", "unknown");
                String lanDoc = item.optString("lan_doc", lan);
                boolean isAi = lan.startsWith("ai-") || item.optInt("type", 0) == 1;
                tracks.add(new SubtitleTrack(lan, lanDoc, subUrl, isAi));
            }
        }
        AppLog.i("获取到 B 站字幕轨道：" + tracks.size() + " 条 (bvid=" + bvid + ")");
        return tracks;
    }

    public List<LyricLine> downloadSubtitle(SubtitleTrack track) throws Exception {
        HttpUtil.Response resp = HttpUtil.get(track.url, baseHeaders());
        List<LyricLine> lines = LyricParser.parseBiliSubtitleJson(resp.body);
        AppLog.i("下载字幕成功：" + track.lanDoc + "，共 " + lines.size() + " 句");
        return lines;
    }

    public String fetchPlayableMp4Url(String bvid, long cid) {
        try {
            ensureWbiKeys();
            // Request progressive MP4 (fnval=1, platform=html5, high_quality=1) for direct Android MediaPlayer playback
            TreeMap<String, String> params = new TreeMap<>();
            params.put("bvid", bvid);
            params.put("cid", String.valueOf(cid));
            params.put("qn", "64");
            params.put("fnval", "1");
            params.put("fnver", "0");
            params.put("fourk", "0");
            params.put("platform", "html5");
            params.put("high_quality", "1");
            String url = "https://api.bilibili.com/x/player/wbi/playurl?" + signWbi(params);
            HttpUtil.Response resp = HttpUtil.get(url, baseHeaders());
            JSONObject root = new JSONObject(resp.body);
            JSONObject data = root.optJSONObject("data");
            if (data != null) {
                JSONArray durl = data.optJSONArray("durl");
                if (durl != null && durl.length() > 0) {
                    String stream = durl.getJSONObject(0).optString("url", "");
                    if (!stream.isEmpty()) {
                        AppLog.i("获取 B 站 MP4 播放流成功");
                        return stream;
                    }
                }
            }
            AppLog.w("未能获取 MP4 播放流，将自动回退纯舞台计时模式");
        } catch (Throwable e) {
            AppLog.e("获取 B 站播放流异常", e);
        }
        return null;
    }

    private void ensureWbiKeys() throws Exception {
        if (auth.getCachedImgKey().isEmpty() || auth.getCachedSubKey().isEmpty()) {
            auth.refreshNavInfo();
        }
    }

    private String signWbi(TreeMap<String, String> params) throws Exception {
        String rawKey = auth.getCachedImgKey() + auth.getCachedSubKey();
        StringBuilder mixin = new StringBuilder();
        for (int idx : MIXIN_KEY_ENC_TAB) {
            if (idx < rawKey.length()) mixin.append(rawKey.charAt(idx));
        }
        String mixinKey = mixin.length() >= 32 ? mixin.substring(0, 32) : mixin.toString();

        params.put("wts", String.valueOf(System.currentTimeMillis() / 1000L));
        StringBuilder query = new StringBuilder();
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (query.length() > 0) query.append('&');
            String cleanVal = e.getValue().replaceAll("[!'()*]", "");
            query.append(wbiEncode(e.getKey())).append('=').append(wbiEncode(cleanVal));
        }
        String wRid = md5Hex(query + mixinKey);
        return query + "&w_rid=" + wRid;
    }

    private static String wbiEncode(String s) throws Exception {
        return URLEncoder.encode(s, StandardCharsets.UTF_8.name()).replace("+", "%20");
    }

    private static String md5Hex(String s) throws Exception {
        MessageDigest md = MessageDigest.getInstance("MD5");
        byte[] digest = md.digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format("%02x", b & 0xFF));
        return sb.toString();
    }
}
