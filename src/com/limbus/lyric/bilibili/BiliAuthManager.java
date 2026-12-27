package com.limbus.lyric.bilibili;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;

import com.limbus.lyric.util.AppLog;
import com.limbus.lyric.util.HttpUtil;

import org.json.JSONObject;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Manages Bilibili authentication (QR Code login + manual SESSDATA/Cookie paste)
 * and WBI signing keys. All credentials are stored strictly in local SharedPreferences.
 */
public class BiliAuthManager {
    private static final String PREF = "bili_auth_prefs";

    public static class QrSession {
        public final String url;
        public final String qrcodeKey;

        public QrSession(String url, String qrcodeKey) {
            this.url = url;
            this.qrcodeKey = qrcodeKey;
        }
    }

    public static class PollResult {
        public final int code; // 0=success, 86101=waiting, 86090=scanned, 86038=expired
        public final String message;

        public PollResult(int code, String message) {
            this.code = code;
            this.message = message;
        }
    }

    public static class NavInfo {
        public final boolean isLogin;
        public final String uname;
        public final String imgKey;
        public final String subKey;

        public NavInfo(boolean isLogin, String uname, String imgKey, String subKey) {
            this.isLogin = isLogin;
            this.uname = uname;
            this.imgKey = imgKey;
            this.subKey = subKey;
        }
    }

    private final SharedPreferences sp;

    public BiliAuthManager(Context ctx) {
        this.sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public String getSessdata() {
        return sp.getString("SESSDATA", "");
    }

    public String getUsername() {
        return sp.getString("uname", "");
    }

    public boolean hasCookie() {
        return !getSessdata().isEmpty() || !sp.getString("rawCookie", "").isEmpty();
    }

    public String buildCookieHeader() {
        String raw = sp.getString("rawCookie", "");
        if (!raw.isEmpty()) return raw;
        String sess = sp.getString("SESSDATA", "");
        if (sess.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        sb.append("SESSDATA=").append(sess);
        String jct = sp.getString("bili_jct", "");
        String uid = sp.getString("DedeUserID", "");
        if (!jct.isEmpty()) sb.append("; bili_jct=").append(jct);
        if (!uid.isEmpty()) sb.append("; DedeUserID=").append(uid);
        return sb.toString();
    }

    public void saveManualCookie(String input) {
        if (input == null) return;
        String trimmed = input.trim();
        SharedPreferences.Editor ed = sp.edit();
        if (trimmed.contains("SESSDATA=")) {
            ed.putString("rawCookie", trimmed);
            String sess = extractCookieField(trimmed, "SESSDATA");
            String jct = extractCookieField(trimmed, "bili_jct");
            String uid = extractCookieField(trimmed, "DedeUserID");
            ed.putString("SESSDATA", sess);
            ed.putString("bili_jct", jct);
            ed.putString("DedeUserID", uid);
        } else {
            ed.remove("rawCookie");
            ed.putString("SESSDATA", trimmed);
        }
        ed.apply();
        AppLog.i("已保存手动输入的 B 站 Cookie");
    }

    public void logout() {
        sp.edit().clear().apply();
        AppLog.i("已清除本机 B 站登录态");
    }

    public QrSession generateQrCode() throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("Referer", "https://www.bilibili.com/");
        HttpUtil.Response resp = HttpUtil.get(
                "https://passport.bilibili.com/x/passport-login/web/qrcode/generate", h);
        JSONObject root = new JSONObject(resp.body);
        if (root.optInt("code", -1) != 0) {
            throw new IllegalStateException("申请二维码失败: " + root.optString("message"));
        }
        JSONObject data = root.getJSONObject("data");
        return new QrSession(data.getString("url"), data.getString("qrcode_key"));
    }

    public PollResult pollQrCode(String qrcodeKey) throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("Referer", "https://www.bilibili.com/");
        HttpUtil.Response resp = HttpUtil.get(
                "https://passport.bilibili.com/x/passport-login/web/qrcode/poll?qrcode_key=" + qrcodeKey, h);
        JSONObject root = new JSONObject(resp.body);
        JSONObject data = root.optJSONObject("data");
        if (data == null) {
            return new PollResult(-1, "返回格式异常");
        }
        int code = data.optInt("code", -1);
        String msg = data.optString("message", "");
        if (code == 0) {
            // Extract cookies from Set-Cookie headers AND fallback URL query params
            String sess = "", jct = "", uid = "";
            if (resp.headers != null) {
                for (Map.Entry<String, List<String>> e : resp.headers.entrySet()) {
                    if (e.getKey() != null && e.getKey().equalsIgnoreCase("Set-Cookie") && e.getValue() != null) {
                        for (String sc : e.getValue()) {
                            if (sc.startsWith("SESSDATA=")) sess = firstSemi(sc.substring(9));
                            else if (sc.startsWith("bili_jct=")) jct = firstSemi(sc.substring(9));
                            else if (sc.startsWith("DedeUserID=")) uid = firstSemi(sc.substring(11));
                        }
                    }
                }
            }
            String loginUrl = data.optString("url", "");
            if (!loginUrl.isEmpty()) {
                Uri uri = Uri.parse(loginUrl);
                if (sess.isEmpty()) sess = safeStr(uri.getQueryParameter("SESSDATA"));
                if (jct.isEmpty()) jct = safeStr(uri.getQueryParameter("bili_jct"));
                if (uid.isEmpty()) uid = safeStr(uri.getQueryParameter("DedeUserID"));
            }
            sp.edit()
                    .remove("rawCookie")
                    .putString("SESSDATA", sess)
                    .putString("bili_jct", jct)
                    .putString("DedeUserID", uid)
                    .apply();
            AppLog.i("B 站扫码登录成功 (uid=" + uid + ")");
            return new PollResult(0, "登录成功");
        }
        return new PollResult(code, msg);
    }

    public NavInfo refreshNavInfo() throws Exception {
        Map<String, String> h = new HashMap<>();
        h.put("Referer", "https://www.bilibili.com/");
        String cookie = buildCookieHeader();
        if (!cookie.isEmpty()) h.put("Cookie", cookie);
        HttpUtil.Response resp = HttpUtil.get("https://api.bilibili.com/x/web-interface/nav", h);
        JSONObject root = new JSONObject(resp.body);
        JSONObject data = root.optJSONObject("data");
        boolean isLogin = data != null && data.optBoolean("isLogin", false);
        String uname = data != null ? data.optString("uname", "") : "";
        String imgKey = "";
        String subKey = "";
        if (data != null) {
            JSONObject wbi = data.optJSONObject("wbi_img");
            if (wbi != null) {
                imgKey = extractKeyName(wbi.optString("img_url", ""));
                subKey = extractKeyName(wbi.optString("sub_url", ""));
            }
        }
        SharedPreferences.Editor ed = sp.edit();
        if (isLogin && !uname.isEmpty()) ed.putString("uname", uname);
        if (!imgKey.isEmpty()) ed.putString("wbi_img_key", imgKey);
        if (!subKey.isEmpty()) ed.putString("wbi_sub_key", subKey);
        ed.apply();
        return new NavInfo(isLogin, uname, imgKey, subKey);
    }

    public String getCachedImgKey() {
        return sp.getString("wbi_img_key", "");
    }

    public String getCachedSubKey() {
        return sp.getString("wbi_sub_key", "");
    }

    private static String extractKeyName(String url) {
        if (url == null || url.isEmpty()) return "";
        int slash = url.lastIndexOf('/');
        String name = slash >= 0 ? url.substring(slash + 1) : url;
        int dot = name.indexOf('.');
        return dot >= 0 ? name.substring(0, dot) : name;
    }

    private static String extractCookieField(String cookie, String key) {
        for (String part : cookie.split(";")) {
            String t = part.trim();
            if (t.startsWith(key + "=")) return t.substring(key.length() + 1).trim();
        }
        return "";
    }

    private static String firstSemi(String s) {
        int i = s.indexOf(';');
        return i >= 0 ? s.substring(0, i) : s;
    }

    private static String safeStr(String s) {
        return s == null ? "" : s;
    }
}
