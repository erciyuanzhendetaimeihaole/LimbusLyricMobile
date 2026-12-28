package com.limbus.lyric.ui;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.limbus.lyric.bilibili.BiliApiClient;
import com.limbus.lyric.bilibili.BiliAuthManager;
import com.limbus.lyric.engine.LimbusLyricView;
import com.limbus.lyric.engine.LyricParser;
import com.limbus.lyric.model.LyricLine;
import com.limbus.lyric.model.LyricSettings;
import com.limbus.lyric.netease.LyricOverlayService;
import com.limbus.lyric.netease.MediaMonitorService;
import com.limbus.lyric.util.AppLog;
import com.limbus.lyric.util.QrCodeGenerator;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int BG_DARK = 0xFF121216;
    private static final int BG_CARD = 0xFF1D1C24;
    private static final int GOLD = 0xFFD8A523;
    private static final int TEXT_MAIN = 0xFFFFFEEF;
    private static final int TEXT_DIM = 0xFFA8A69E;
    private static final int BORDER = 0xFF33303E;

    private LyricSettings settings;
    private BiliAuthManager biliAuth;
    private BiliApiClient biliApi;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newCachedThreadPool();

    private FrameLayout contentFrame;
    private View[] tabViews = new View[4];
    private Button[] navBtns = new Button[4];
    private int currentTab = 0;

    // NetEase tab widgets
    private TextView tvPermOverlay, tvPermNotif, tvOverlayStatus, tvOffsetVal;
    private Button btnToggleOverlay;

    // Bilibili tab widgets
    private TextView tvBiliLoginStatus, tvBiliVideoInfo, tvBiliSubHint;
    private EditText etBiliInput;
    private Spinner spBiliPage, spBiliSub1, spBiliSub2;
    private BiliApiClient.VideoInfo currentVideo;
    private List<BiliApiClient.SubtitleTrack> currentTracks = new ArrayList<>();

    // Appearance tab widgets
    private LimbusLyricView miniPreview;
    private Button btnPickTextColor, btnPickStrokeColor, btnPickGlowColor;
    private EditText etTrackPresetName;
    private LinearLayout trackPresetListContainer;

    // Log tab widgets
    private TextView tvLogDump;

    private final Runnable statusUpdater = new Runnable() {
        @Override
        public void run() {
            refreshNetEaseStatus();
            handler.postDelayed(this, 800L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = LyricSettings.load(this);
        biliAuth = new BiliAuthManager(this);
        biliApi = new BiliApiClient(biliAuth);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG_DARK);

        // Header bar
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(0xFF0E0E12);
        header.setPadding(dp(18), dp(14), dp(18), dp(12));
        TextView title = new TextView(this);
        title.setText("LIMBUS LYRIC MOBILE");
        title.setTextColor(GOLD);
        title.setTextSize(18f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(title);
        TextView sub = new TextView(this);
        sub.setText("网易云全局悬浮演出 · B站视频字幕演出 (v3.3.0)");
        sub.setTextColor(TEXT_DIM);
        sub.setTextSize(12f);
        header.addView(sub);
        root.addView(header);

        // Content container
        contentFrame = new FrameLayout(this);
        root.addView(contentFrame, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        tabViews[0] = buildNetEaseTab();
        tabViews[1] = buildBiliTab();
        tabViews[2] = buildAppearanceTab();
        tabViews[3] = buildLogTab();

        for (View v : tabViews) {
            contentFrame.addView(v, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        }

        // Bottom navigation
        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.HORIZONTAL);
        nav.setBackgroundColor(0xFF0E0E12);
        nav.setPadding(dp(6), dp(6), dp(6), dp(8));
        String[] labels = {"网易云", "B站字幕", "外观预设", "日志"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setText(labels[i]);
            b.setTextSize(13f);
            b.setAllCaps(false);
            b.setOnClickListener(v -> selectTab(idx));
            navBtns[i] = b;
            nav.addView(b, new LinearLayout.LayoutParams(0, dp(44), 1f));
        }
        root.addView(nav);

        setContentView(root);
        selectTab(0);
        handleShareIntent(getIntent());

        // Check Bilibili login in background
        if (biliAuth.hasCookie()) {
            refreshBiliLoginAsync();
        }
        handler.post(statusUpdater);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleShareIntent(intent);
    }

    private void handleShareIntent(Intent intent) {
        if (intent != null && Intent.ACTION_SEND.equals(intent.getAction())) {
            String shared = intent.getStringExtra(Intent.EXTRA_TEXT);
            if (shared != null && !shared.trim().isEmpty()) {
                selectTab(1);
                etBiliInput.setText(shared.trim());
                parseBiliInput();
            }
        }
    }

    private void selectTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < 4; i++) {
            tabViews[i].setVisibility(i == idx ? View.VISIBLE : View.GONE);
            navBtns[i].setTextColor(i == idx ? 0xFF121216 : TEXT_DIM);
            navBtns[i].setBackground(makeRoundBg(i == idx ? GOLD : 0x00000000, 8, 0));
        }
        if (idx == 2 && miniPreview != null) {
            miniPreview.applySettings(settings);
            miniPreview.showSampleText("Fly, broken wings\n飞吧，折断的翅膀");
            refreshColorSwatchButtons();
            refreshTrackPresetList();
        } else if (idx == 3 && tvLogDump != null) {
            tvLogDump.setText(AppLog.dump());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        MediaMonitorService.ensureBound(this);
        refreshNetEaseStatus();
    }

    // ==================== TAB 0: NetEase ====================
    private View buildNetEaseTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(14), dp(14), dp(24));

        // Permissions card
        LinearLayout permCard = makeCard("1. 必备权限检查");
        tvPermOverlay = makeInfoLine("");
        permCard.addView(tvPermOverlay);
        Button btnOverlayPerm = makeDarkBtn("前往开启「悬浮窗权限」");
        btnOverlayPerm.setOnClickListener(v -> {
            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(i);
        });
        permCard.addView(btnOverlayPerm);

        tvPermNotif = makeInfoLine("");
        permCard.addView(tvPermNotif);
        Button btnNotifPerm = makeDarkBtn("前往开启「通知使用权」(读取网易云进度)");
        btnNotifPerm.setOnClickListener(v -> {
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        });
        permCard.addView(btnNotifPerm);

        if (Build.VERSION.SDK_INT >= 33) {
            Button btnPostNotif = makeDarkBtn("授予通知栏保活权限 (Android 13+)");
            btnPostNotif.setOnClickListener(v -> requestPermissions(
                    new String[]{Manifest.permission.POST_NOTIFICATIONS}, 101));
            permCard.addView(btnPostNotif);
        }
        body.addView(permCard);

        // Overlay control card
        LinearLayout ctrlCard = makeCard("2. 网易云悬浮窗演出");
        tvOverlayStatus = makeInfoLine("状态：未启动");
        tvOverlayStatus.setTextColor(GOLD);
        ctrlCard.addView(tvOverlayStatus);

        btnToggleOverlay = makeGoldBtn("启动网易云悬浮窗");
        btnToggleOverlay.setOnClickListener(v -> toggleOverlayService());
        ctrlCard.addView(btnToggleOverlay);

        Button btnTest = makeDarkBtn("在悬浮窗上测试一句演出效果");
        btnTest.setOnClickListener(v -> {
            if (!LyricOverlayService.isRunning()) {
                Toast.makeText(this, "请先启动悬浮窗", Toast.LENGTH_SHORT).show();
                return;
            }
            LyricOverlayService.previewSampleIfRunning("Between two worlds\n在两个世界之间");
        });
        ctrlCard.addView(btnTest);
        body.addView(ctrlCard);

        // Lyric mode & offset card
        LinearLayout syncCard = makeCard("3. 网易云歌词语言与延迟微调");
        syncCard.addView(makeLabel("歌词显示语言"));
        Spinner spLang = new Spinner(this);
        String[] langLabels = {"中英双语同时演出", "仅显示原歌词", "仅显示翻译歌词"};
        String[] langVals = {LyricSettings.LYRIC_BILINGUAL, LyricSettings.LYRIC_ORIG, LyricSettings.LYRIC_TRANS};
        spLang.setAdapter(makeSpinnerAdapter(langLabels));
        for (int i = 0; i < langVals.length; i++) {
            if (langVals[i].equals(settings.lyricLangMode)) spLang.setSelection(i);
        }
        spLang.setOnItemSelectedListener(new SimpleItemSelected(pos -> {
            settings.lyricLangMode = langVals[pos];
            saveAndNotifySettings();
        }));
        syncCard.addView(spLang);

        tvOffsetVal = makeLabel(String.format(Locale.US, "演出延迟偏移：%+.1f 秒（正值延后，负值提前）", settings.lyricOffsetMs / 1000f));
        syncCard.addView(tvOffsetVal);
        SeekBar sbOffset = new SeekBar(this);
        sbOffset.setMax(100); // -5.0s .. +5.0s (step 0.1s)
        sbOffset.setProgress((settings.lyricOffsetMs / 100) + 50);
        sbOffset.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            int ms = (p - 50) * 100;
            settings.lyricOffsetMs = ms;
            tvOffsetVal.setText(String.format(Locale.US, "演出延迟偏移：%+.1f 秒（正值延后，负值提前）", ms / 1000f));
            saveAndNotifySettings();
        }));
        syncCard.addView(sbOffset);
        syncCard.addView(makeSwitchRow("优先使用网易云 YRC 真·逐字歌词", settings.useYrcWordTiming, v -> {
            settings.useYrcWordTiming = v;
            saveAndNotifySettings();
        }));
        body.addView(syncCard);

        sv.addView(body);
        return sv;
    }

    private void refreshNetEaseStatus() {
        if (tvPermOverlay == null) return;
        boolean canOverlay = Settings.canDrawOverlays(this);
        boolean notifGranted = MediaMonitorService.isPermissionGranted(this);
        boolean notifConnected = MediaMonitorService.isConnected();
        if (notifGranted && !notifConnected) {
            MediaMonitorService.ensureBound(this);
        }
        tvPermOverlay.setText("• 悬浮窗权限：" + (canOverlay ? "已开启 ✓" : "未开启 ✗"));
        tvPermOverlay.setTextColor(canOverlay ? 0xFF7BE082 : 0xFFFF7A7A);
        if (!notifGranted) {
            tvPermNotif.setText("• 通知使用权：未授权 ✗");
            tvPermNotif.setTextColor(0xFFFF7A7A);
        } else if (notifConnected) {
            tvPermNotif.setText("• 通知使用权：已授权并连接 ✓");
            tvPermNotif.setTextColor(0xFF7BE082);
        } else {
            tvPermNotif.setText("• 通知使用权：已授权 ✓（直连媒体会话，后台自动重连中）");
            tvPermNotif.setTextColor(0xFF7BE082);
        }

        boolean running = LyricOverlayService.isRunning();
        btnToggleOverlay.setText(running ? "停止网易云悬浮窗" : "启动网易云悬浮窗");
        String extra = "";
        MediaMonitorService.MediaSnapshot snap = MediaMonitorService.getNetEaseSnapshot(this);
        if (snap != null && snap.hasTrack()) {
            extra = "\n当前播放：" + snap.title + (snap.artist.isEmpty() ? "" : " - " + snap.artist)
                    + (snap.isPlaying ? " [播放中]" : " [已暂停]");
        }
        tvOverlayStatus.setText("状态：" + LyricOverlayService.getLastStatusText() + extra);
    }

    private void toggleOverlayService() {
        if (LyricOverlayService.isRunning()) {
            stopService(new Intent(this, LyricOverlayService.class));
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先开启悬浮窗权限", Toast.LENGTH_LONG).show();
            return;
        }
        Intent intent = new Intent(this, LyricOverlayService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    // ==================== TAB 1: Bilibili ====================
    private View buildBiliTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(14), dp(14), dp(24));

        // Auth card
        LinearLayout authCard = makeCard("1. B站账号授权（拉取 AI / CC 字幕必需）");
        tvBiliLoginStatus = makeInfoLine(biliAuth.hasCookie()
                ? "当前状态：已保存登录态（" + (biliAuth.getUsername().isEmpty() ? "校验中..." : biliAuth.getUsername()) + "）"
                : "当前状态：未登录（部分视频 AI 字幕需要登录后才能获取）");
        tvBiliLoginStatus.setTextColor(biliAuth.hasCookie() ? 0xFF7BE082 : GOLD);
        authCard.addView(tvBiliLoginStatus);

        LinearLayout authBtns = new LinearLayout(this);
        authBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button btnQr = makeGoldBtn("扫码登录");
        btnQr.setOnClickListener(v -> showBiliQrDialog());
        Button btnCookie = makeDarkBtn("粘贴 Cookie");
        btnCookie.setOnClickListener(v -> showManualCookieDialog());
        Button btnLogout = makeDarkBtn("退出");
        btnLogout.setOnClickListener(v -> {
            biliAuth.logout();
            tvBiliLoginStatus.setText("当前状态：未登录");
            tvBiliLoginStatus.setTextColor(GOLD);
            Toast.makeText(this, "已清除本机 B 站登录态", Toast.LENGTH_SHORT).show();
        });
        authBtns.addView(btnQr, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
        authBtns.addView(btnCookie, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.2f));
        authBtns.addView(btnLogout, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));
        authCard.addView(authBtns);
        body.addView(authCard);

        // Video input card
        LinearLayout vidCard = makeCard("2. 解析 B站视频与字幕");
        etBiliInput = new EditText(this);
        etBiliInput.setHint("粘贴 B 站视频链接、b23.tv 短链或 BV 号...");
        etBiliInput.setHintTextColor(TEXT_DIM);
        etBiliInput.setTextColor(TEXT_MAIN);
        etBiliInput.setTextSize(14f);
        etBiliInput.setBackground(makeRoundBg(0xFF121216, 8, BORDER));
        etBiliInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        vidCard.addView(etBiliInput);

        LinearLayout inputBtns = new LinearLayout(this);
        inputBtns.setOrientation(LinearLayout.HORIZONTAL);
        inputBtns.setPadding(0, dp(8), 0, 0);
        Button btnPaste = makeDarkBtn("粘贴剪贴板");
        btnPaste.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                etBiliInput.setText(cs.toString());
            }
        });
        Button btnParse = makeGoldBtn("解析视频与字幕");
        btnParse.setOnClickListener(v -> parseBiliInput());
        inputBtns.addView(btnPaste, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        inputBtns.addView(btnParse, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.4f));
        vidCard.addView(inputBtns);

        tvBiliVideoInfo = makeInfoLine("尚未解析视频（也支持在 B 站 App 里点「分享」直接发给本应用）");
        vidCard.addView(tvBiliVideoInfo);

        vidCard.addView(makeLabel("分 P 选择"));
        spBiliPage = new Spinner(this);
        spBiliPage.setAdapter(makeSpinnerAdapter(new String[]{"（请先解析视频）"}));
        spBiliPage.setOnItemSelectedListener(new SimpleItemSelected(pos -> {
            if (currentVideo != null && pos >= 0 && pos < currentVideo.pages.size()) {
                loadSubtitlesForPage(currentVideo.bvid, currentVideo.pages.get(pos));
            }
        }));
        vidCard.addView(spBiliPage);

        tvBiliSubHint = makeInfoLine("字幕轨道：无");
        vidCard.addView(tvBiliSubHint);

        vidCard.addView(makeLabel("主字幕轨道"));
        spBiliSub1 = new Spinner(this);
        spBiliSub1.setAdapter(makeSpinnerAdapter(new String[]{"（无可用字幕）"}));
        vidCard.addView(spBiliSub1);

        vidCard.addView(makeLabel("副字幕轨道（可选，用于中英双语合并演出）"));
        spBiliSub2 = new Spinner(this);
        spBiliSub2.setAdapter(makeSpinnerAdapter(new String[]{"不使用副字幕"}));
        vidCard.addView(spBiliSub2);

        LinearLayout launchRow = new LinearLayout(this);
        launchRow.setOrientation(LinearLayout.HORIZONTAL);
        launchRow.setPadding(0, dp(10), 0, 0);
        Button btnPlayWithVideo = makeGoldBtn("视频+字幕");
        btnPlayWithVideo.setOnClickListener(v -> launchBiliStage(true));
        Button btnStageOnly = makeDarkBtn("纯舞台计时");
        btnStageOnly.setOnClickListener(v -> launchBiliStage(false));
        Button btnOverlayMode = makeDarkBtn("悬浮窗联动");
        btnOverlayMode.setTextColor(GOLD);
        btnOverlayMode.setOnClickListener(v -> launchBiliOverlay());
        launchRow.addView(btnPlayWithVideo, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f));
        launchRow.addView(btnStageOnly, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        launchRow.addView(btnOverlayMode, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        vidCard.addView(launchRow);

        body.addView(vidCard);

        // Bilibili floating overlay quick controls card
        LinearLayout biliOverlayCard = makeCard("3. B站悬浮窗联动控制（切到官方 B 站 App 时使用）");
        biliOverlayCard.addView(makeInfoLine("开启「悬浮窗联动」后可切去官方 B 站 App 看视频，通知栏与下方按钮都可随时微调对齐："));
        LinearLayout ctrlRow1 = new LinearLayout(this);
        ctrlRow1.setOrientation(LinearLayout.HORIZONTAL);
        Button bPause = makeDarkBtn("暂停/继续");
        bPause.setOnClickListener(v -> LyricOverlayService.biliTogglePlayPause());
        Button bRestart = makeDarkBtn("从头对齐");
        bRestart.setOnClickListener(v -> LyricOverlayService.biliRestartFromZero());
        Button bMinus = makeDarkBtn("-0.5s");
        bMinus.setOnClickListener(v -> LyricOverlayService.biliAdjustOffset(this, -500));
        Button bPlus = makeDarkBtn("+0.5s");
        bPlus.setOnClickListener(v -> LyricOverlayService.biliAdjustOffset(this, 500));
        ctrlRow1.addView(bPause, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f));
        ctrlRow1.addView(bRestart, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        ctrlRow1.addView(bMinus, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));
        ctrlRow1.addView(bPlus, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f));
        biliOverlayCard.addView(ctrlRow1);

        Button bExitBili = makeDarkBtn("退出 B 站悬浮模式（恢复网易云自动监听）");
        bExitBili.setOnClickListener(v -> {
            LyricOverlayService.exitBiliOverlayMode(this);
            Toast.makeText(this, "已切回网易云自动监听", Toast.LENGTH_SHORT).show();
        });
        biliOverlayCard.addView(bExitBili);
        body.addView(biliOverlayCard);

        sv.addView(body);
        return sv;
    }

    private void refreshBiliLoginAsync() {
        executor.execute(() -> {
            try {
                BiliAuthManager.NavInfo info = biliAuth.refreshNavInfo();
                handler.post(() -> {
                    if (info.isLogin) {
                        tvBiliLoginStatus.setText("当前状态：已登录 ✓（" + info.uname + "）");
                        tvBiliLoginStatus.setTextColor(0xFF7BE082);
                    } else {
                        tvBiliLoginStatus.setText("当前状态：登录态已失效，请重新扫码或更新 Cookie");
                        tvBiliLoginStatus.setTextColor(0xFFFF7A7A);
                    }
                });
            } catch (Throwable e) {
                AppLog.e("校验 B 站登录态失败", e);
            }
        });
    }

    private void showBiliQrDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(12));

        ImageView iv = new ImageView(this);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(220), dp(220)));
        box.addView(iv);

        TextView tvStatus = new TextView(this);
        tvStatus.setText("正在向 B 站申请登录二维码...");
        tvStatus.setTextColor(TEXT_MAIN);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setPadding(0, dp(12), 0, dp(6));
        box.addView(tvStatus);

        TextView tvTip = new TextView(this);
        tvTip.setText("请用另一台设备扫码，或截屏后在 B 站 App「扫一扫 → 相册」识别");
        tvTip.setTextColor(TEXT_DIM);
        tvTip.setTextSize(12f);
        tvTip.setGravity(Gravity.CENTER);
        box.addView(tvTip);

        final boolean[] cancelled = {false};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("B 站扫码登录")
                .setView(box)
                .setNegativeButton("取消", (d, w) -> cancelled[0] = true)
                .setOnCancelListener(d -> cancelled[0] = true)
                .show();

        executor.execute(() -> {
            try {
                BiliAuthManager.QrSession sess = biliAuth.generateQrCode();
                Bitmap bmp = QrCodeGenerator.generateBitmap(sess.url, 560);
                handler.post(() -> {
                    iv.setImageBitmap(bmp);
                    tvStatus.setText("等待扫码...");
                });
                while (!cancelled[0] && dialog.isShowing()) {
                    Thread.sleep(2000L);
                    if (cancelled[0]) break;
                    BiliAuthManager.PollResult res = biliAuth.pollQrCode(sess.qrcodeKey);
                    if (res.code == 0) {
                        handler.post(() -> {
                            dialog.dismiss();
                            Toast.makeText(this, "B 站扫码登录成功！", Toast.LENGTH_SHORT).show();
                            refreshBiliLoginAsync();
                        });
                        break;
                    } else if (res.code == 86090) {
                        handler.post(() -> tvStatus.setText("已扫码，请在 B 站 App 上点击确认登录"));
                    } else if (res.code == 86038) {
                        handler.post(() -> tvStatus.setText("二维码已过期，请关闭重试"));
                        break;
                    }
                }
            } catch (Throwable e) {
                AppLog.e("B 站扫码流程异常", e);
                handler.post(() -> tvStatus.setText("出错：" + e.getMessage()));
            }
        });
    }

    private void showManualCookieDialog() {
        EditText et = new EditText(this);
        et.setHint("直接粘贴 SESSDATA 值，或完整 Cookie 字符串");
        et.setText(biliAuth.getSessdata());
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(3);
        new AlertDialog.Builder(this)
                .setTitle("手动填写 B 站 Cookie")
                .setView(et)
                .setPositiveButton("保存并校验", (d, w) -> {
                    biliAuth.saveManualCookie(et.getText().toString());
                    refreshBiliLoginAsync();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void parseBiliInput() {
        String input = etBiliInput.getText().toString().trim();
        if (input.isEmpty()) {
            Toast.makeText(this, "请先输入或粘贴 B 站链接 / BV 号", Toast.LENGTH_SHORT).show();
            return;
        }
        tvBiliVideoInfo.setText("正在解析视频信息...");
        executor.execute(() -> {
            try {
                BiliApiClient.VideoInfo info = biliApi.parseAndFetchVideo(input);
                handler.post(() -> {
                    currentVideo = info;
                    tvBiliVideoInfo.setText("标题：" + info.title + "\nUP主：" + info.owner + " · " + info.bvid);
                    String[] pageNames = new String[info.pages.size()];
                    for (int i = 0; i < info.pages.size(); i++) {
                        BiliApiClient.VideoPage p = info.pages.get(i);
                        pageNames[i] = "P" + p.page + " - " + p.part;
                    }
                    spBiliPage.setAdapter(makeSpinnerAdapter(pageNames));
                    spBiliPage.setSelection(info.initialPageIndex);
                    loadSubtitlesForPage(info.bvid, info.pages.get(info.initialPageIndex));
                });
            } catch (Throwable e) {
                AppLog.e("解析 B 站视频失败", e);
                handler.post(() -> tvBiliVideoInfo.setText("解析失败：" + e.getMessage()));
            }
        });
    }

    private void loadSubtitlesForPage(String bvid, BiliApiClient.VideoPage page) {
        tvBiliSubHint.setText("正在拉取字幕轨道...");
        executor.execute(() -> {
            try {
                List<BiliApiClient.SubtitleTrack> tracks = biliApi.fetchSubtitles(bvid, page.cid);
                handler.post(() -> {
                    currentTracks = tracks;
                    if (tracks.isEmpty()) {
                        tvBiliSubHint.setText("未获取到字幕轨道（该视频可能没有 CC/AI 字幕，或需要登录 B 站账号）");
                        spBiliSub1.setAdapter(makeSpinnerAdapter(new String[]{"（无可用字幕）"}));
                        spBiliSub2.setAdapter(makeSpinnerAdapter(new String[]{"不使用副字幕"}));
                    } else {
                        tvBiliSubHint.setText("已找到 " + tracks.size() + " 条字幕轨道 ✓");
                        String[] arr1 = new String[tracks.size()];
                        String[] arr2 = new String[tracks.size() + 1];
                        arr2[0] = "不使用副字幕";
                        for (int i = 0; i < tracks.size(); i++) {
                            arr1[i] = tracks.get(i).toString();
                            arr2[i + 1] = tracks.get(i).toString();
                        }
                        spBiliSub1.setAdapter(makeSpinnerAdapter(arr1));
                        spBiliSub2.setAdapter(makeSpinnerAdapter(arr2));
                    }
                });
            } catch (Throwable e) {
                AppLog.e("获取 B 站字幕轨道失败", e);
                handler.post(() -> tvBiliSubHint.setText("字幕获取失败：" + e.getMessage()));
            }
        });
    }

    private void launchBiliStage(boolean withVideo) {
        if (currentVideo == null || currentTracks.isEmpty()) {
            Toast.makeText(this, "请先解析带字幕的 B 站视频", Toast.LENGTH_SHORT).show();
            return;
        }
        int idx1 = spBiliSub1.getSelectedItemPosition();
        int idx2 = spBiliSub2.getSelectedItemPosition(); // 0 = none
        if (idx1 < 0 || idx1 >= currentTracks.size()) return;
        int pageIdx = Math.max(0, Math.min(spBiliPage.getSelectedItemPosition(), currentVideo.pages.size() - 1));
        BiliApiClient.VideoPage page = currentVideo.pages.get(pageIdx);
        BiliApiClient.SubtitleTrack t1 = currentTracks.get(idx1);
        BiliApiClient.SubtitleTrack t2 = (idx2 > 0 && idx2 - 1 < currentTracks.size() && idx2 - 1 != idx1)
                ? currentTracks.get(idx2 - 1) : null;

        Toast.makeText(this, "正在准备字幕" + (withVideo ? "与视频流..." : "..."), Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                List<LyricLine> lines1 = biliApi.downloadSubtitle(t1);
                List<LyricLine> finalLines = lines1;
                if (t2 != null) {
                    List<LyricLine> lines2 = biliApi.downloadSubtitle(t2);
                    finalLines = LyricParser.mergeBilingual(lines1, lines2, 800L);
                }
                String mp4Url = withVideo ? biliApi.fetchPlayableMp4Url(currentVideo.bvid, page.cid) : null;
                List<LyricLine> launchLines = finalLines;
                handler.post(() -> {
                    if (launchLines.isEmpty()) {
                        Toast.makeText(this, "字幕内容为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    BiliStageActivity.pendingLines = launchLines;
                    BiliStageActivity.pendingTitle = currentVideo.title;
                    BiliStageActivity.pendingVideoUrl = mp4Url;
                    BiliStageActivity.pendingDurationMs = page.durationSec * 1000L;
                    startActivity(new Intent(this, BiliStageActivity.class));
                });
            } catch (Throwable e) {
                AppLog.e("启动 B 站演出舞台失败", e);
                handler.post(() -> Toast.makeText(this, "加载失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    private void launchBiliOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先在「网易云」页开启悬浮窗权限", Toast.LENGTH_LONG).show();
            return;
        }
        if (currentVideo == null || currentTracks.isEmpty()) {
            Toast.makeText(this, "请先解析带字幕的 B 站视频", Toast.LENGTH_SHORT).show();
            return;
        }
        int idx1 = spBiliSub1.getSelectedItemPosition();
        int idx2 = spBiliSub2.getSelectedItemPosition();
        if (idx1 < 0 || idx1 >= currentTracks.size()) return;
        BiliApiClient.SubtitleTrack t1 = currentTracks.get(idx1);
        BiliApiClient.SubtitleTrack t2 = (idx2 > 0 && idx2 - 1 < currentTracks.size() && idx2 - 1 != idx1)
                ? currentTracks.get(idx2 - 1) : null;

        Toast.makeText(this, "正在加载字幕到全局悬浮窗...", Toast.LENGTH_SHORT).show();
        executor.execute(() -> {
            try {
                List<LyricLine> lines1 = biliApi.downloadSubtitle(t1);
                List<LyricLine> finalLines = lines1;
                if (t2 != null) {
                    List<LyricLine> lines2 = biliApi.downloadSubtitle(t2);
                    finalLines = LyricParser.mergeBilingual(lines1, lines2, 800L);
                }
                List<LyricLine> launchLines = finalLines;
                handler.post(() -> {
                    if (launchLines.isEmpty()) {
                        Toast.makeText(this, "字幕内容为空", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    LyricOverlayService.startBiliOverlay(this, currentVideo.title, launchLines);
                    Toast.makeText(this, "已开启 B 站悬浮字幕！现在可切到 B 站 App 播放", Toast.LENGTH_LONG).show();
                });
            } catch (Throwable e) {
                AppLog.e("开启 B 站悬浮字幕失败", e);
                handler.post(() -> Toast.makeText(this, "加载失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        });
    }

    // ==================== TAB 2: Appearance ====================
    private View buildAppearanceTab() {
        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(14), dp(14), dp(24));

        // Live preview box
        FrameLayout previewBox = new FrameLayout(this);
        previewBox.setBackground(makeRoundBg(0xFF0A0A0E, 12, BORDER));
        miniPreview = new LimbusLyricView(this);
        previewBox.addView(miniPreview, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(160)));
        previewBox.setOnClickListener(v -> miniPreview.showSampleText("Fly, broken wings\n飞吧，折断的翅膀"));
        LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(160));
        prevLp.setMargins(0, 0, 0, dp(12));
        body.addView(previewBox, prevLp);

        // Presets card
        LinearLayout presetCard = makeCard("配色预设（点击上方预览区可重播）");
        LinearLayout pRow = new LinearLayout(this);
        pRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] presets = {LyricSettings.PRESET_GENERAL, LyricSettings.PRESET_HEARTBREAK, LyricSettings.PRESET_COMMAND};
        int[] pColors = {0xFFD8A523, 0xFFB223CB, 0xFF00D8FF};
        for (int i = 0; i < presets.length; i++) {
            final String pName = presets[i];
            Button b = makeDarkBtn(pName);
            b.setTextColor(pColors[i]);
            b.setOnClickListener(v -> {
                settings.applyPreset(pName);
                saveAndNotifySettings();
                refreshColorSwatchButtons();
                miniPreview.applySettings(settings);
                miniPreview.showSampleText("Fly, broken wings\n飞吧，折断的翅膀");
            });
            pRow.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        presetCard.addView(pRow);

        presetCard.addView(makeLabel("自定义 RGB 调色盘（点击打开调色盘，实时生效）"));
        LinearLayout rgbRow = new LinearLayout(this);
        rgbRow.setOrientation(LinearLayout.HORIZONTAL);
        btnPickTextColor = makeDarkBtn("文字色");
        btnPickTextColor.setOnClickListener(v -> RgbColorPickerDialog.show(
                this, "自定义文字颜色 (RGB)", settings.textColor, color -> {
                    settings.presetName = LyricSettings.PRESET_CUSTOM;
                    settings.textColor = color;
                    saveAndNotifySettings();
                    refreshColorSwatchButtons();
                    miniPreview.applySettings(settings);
                    miniPreview.showSampleText("Fly, broken wings\n飞吧，折断的翅膀");
                }));
        btnPickStrokeColor = makeDarkBtn("阴影/描边");
        btnPickStrokeColor.setOnClickListener(v -> RgbColorPickerDialog.show(
                this, "自定义阴影/描边颜色 (RGB)", settings.strokeColor, color -> {
                    settings.presetName = LyricSettings.PRESET_CUSTOM;
                    settings.strokeColor = color;
                    saveAndNotifySettings();
                    refreshColorSwatchButtons();
                    miniPreview.applySettings(settings);
                    miniPreview.showSampleText("Fly, broken wings\n飞吧，折断的翅膀");
                }));
        btnPickGlowColor = makeDarkBtn("外发光色");
        btnPickGlowColor.setOnClickListener(v -> RgbColorPickerDialog.show(
                this, "自定义外发光颜色 (RGB)", settings.glowColor, color -> {
                    settings.presetName = LyricSettings.PRESET_CUSTOM;
                    settings.glowColor = color;
                    saveAndNotifySettings();
                    refreshColorSwatchButtons();
                    miniPreview.applySettings(settings);
                    miniPreview.showSampleText("Fly, broken wings\n飞吧，折断的翅膀");
                }));
        rgbRow.addView(btnPickTextColor, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rgbRow.addView(btnPickStrokeColor, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        rgbRow.addView(btnPickGlowColor, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        presetCard.addView(rgbRow);
        refreshColorSwatchButtons();
        body.addView(presetCard);

        // Per-track saved color presets card
        LinearLayout trackCard = makeCard("按曲目分项保存颜色预设（播到对应歌曲/视频自动切换）");
        etTrackPresetName = new EditText(this);
        etTrackPresetName.setHint("输入歌名或 B 站视频标题，或点下方自动填入当前曲目");
        etTrackPresetName.setHintTextColor(TEXT_DIM);
        etTrackPresetName.setTextColor(TEXT_MAIN);
        etTrackPresetName.setTextSize(13f);
        etTrackPresetName.setBackground(makeRoundBg(0xFF121216, 8, BORDER));
        etTrackPresetName.setPadding(dp(10), dp(8), dp(10), dp(8));
        trackCard.addView(etTrackPresetName);

        LinearLayout trackBtnRow = new LinearLayout(this);
        trackBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        trackBtnRow.setPadding(0, dp(6), 0, dp(4));
        Button btnFillCurrent = makeDarkBtn("填入当前曲目");
        btnFillCurrent.setOnClickListener(v -> {
            MediaMonitorService.MediaSnapshot snap = MediaMonitorService.getNetEaseSnapshot(this);
            if (snap != null && snap.hasTrack()) {
                etTrackPresetName.setText(snap.title);
                Toast.makeText(this, "已填入网易云当前曲目：" + snap.title, Toast.LENGTH_SHORT).show();
            } else if (currentVideo != null && currentVideo.title != null && !currentVideo.title.isEmpty()) {
                etTrackPresetName.setText(currentVideo.title);
                Toast.makeText(this, "已填入 B 站视频：" + currentVideo.title, Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "未检测到正在播放的曲目，请手动输入歌名", Toast.LENGTH_SHORT).show();
            }
        });
        Button btnSaveTrack = makeGoldBtn("保存当前配色到此曲目");
        btnSaveTrack.setOnClickListener(v -> {
            String name = etTrackPresetName.getText().toString().trim();
            if (name.isEmpty()) {
                Toast.makeText(this, "请先输入或填入曲目名称", Toast.LENGTH_SHORT).show();
                return;
            }
            LyricSettings.saveTrackPreset(this, name, settings.textColor, settings.strokeColor, settings.glowColor);
            saveAndNotifySettings();
            refreshTrackPresetList();
            Toast.makeText(this, "已保存「" + name + "」专属配色", Toast.LENGTH_SHORT).show();
        });
        trackBtnRow.addView(btnFillCurrent, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        trackBtnRow.addView(btnSaveTrack, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.3f));
        trackCard.addView(trackBtnRow);

        trackPresetListContainer = new LinearLayout(this);
        trackPresetListContainer.setOrientation(LinearLayout.VERTICAL);
        trackCard.addView(trackPresetListContainer);
        refreshTrackPresetList();
        body.addView(trackCard);

        // Font & mode card
        LinearLayout styleCard = makeCard("字体、渲染与字号");
        styleCard.addView(makeLabel("推荐字体"));
        Spinner spFont = new Spinner(this);
        String[] fontLabels = {"思源黑体 Bold（推荐中文）", "Mikodacs（推荐英文）", "系统默认粗体"};
        String[] fontVals = {LyricSettings.FONT_SOURCE_HAN, LyricSettings.FONT_MIKODACS, LyricSettings.FONT_SYSTEM};
        spFont.setAdapter(makeSpinnerAdapter(fontLabels));
        for (int i = 0; i < fontVals.length; i++) if (fontVals[i].equals(settings.fontChoice)) spFont.setSelection(i);
        spFont.setOnItemSelectedListener(new SimpleItemSelected(pos -> {
            settings.fontChoice = fontVals[pos];
            saveAndNotifySettings();
            miniPreview.applySettings(settings);
        }));
        styleCard.addView(spFont);

        styleCard.addView(makeLabel("中英文渲染样式"));
        Spinner spMode = new Spinner(this);
        String[] modeLabels = {"自动按句判定（推荐）", "强制中文阴影式", "强制英文描边式"};
        String[] modeVals = {LyricSettings.MODE_AUTO, LyricSettings.MODE_CHINESE, LyricSettings.MODE_ENGLISH};
        spMode.setAdapter(makeSpinnerAdapter(modeLabels));
        for (int i = 0; i < modeVals.length; i++) if (modeVals[i].equals(settings.renderMode)) spMode.setSelection(i);
        spMode.setOnItemSelectedListener(new SimpleItemSelected(pos -> {
            settings.renderMode = modeVals[pos];
            saveAndNotifySettings();
            miniPreview.applySettings(settings);
        }));
        styleCard.addView(spMode);

        TextView tvSize = makeLabel("字号：" + (int) settings.fontSizeSp + " sp");
        styleCard.addView(tvSize);
        SeekBar sbSize = new SeekBar(this);
        sbSize.setMax(28); // 14..42
        sbSize.setProgress(Math.max(0, (int) settings.fontSizeSp - 14));
        sbSize.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.fontSizeSp = 14 + p;
            tvSize.setText("字号：" + (int) settings.fontSizeSp + " sp");
            saveAndNotifySettings();
            miniPreview.applySettings(settings);
        }));
        styleCard.addView(sbSize);

        TextView tvOp = makeLabel("整体透明度：" + settings.opacityPercent + "%");
        styleCard.addView(tvOp);
        SeekBar sbOp = new SeekBar(this);
        sbOp.setMax(80); // 20..100
        sbOp.setProgress(Math.max(0, settings.opacityPercent - 20));
        sbOp.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.opacityPercent = 20 + p;
            tvOp.setText("整体透明度：" + settings.opacityPercent + "%");
            saveAndNotifySettings();
            miniPreview.applySettings(settings);
        }));
        styleCard.addView(sbOp);

        TextView tvLinger = makeLabel(formatLingerLabel(settings.lingerCount));
        styleCard.addView(tvLinger);
        SeekBar sbLinger = new SeekBar(this);
        sbLinger.setMax(4); // 0..4
        sbLinger.setProgress(Math.max(0, Math.min(4, settings.lingerCount)));
        sbLinger.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.lingerCount = p;
            tvLinger.setText(formatLingerLabel(p));
            saveAndNotifySettings();
        }));
        styleCard.addView(sbLinger);

        TextView tvFade = makeLabel(formatFadeLabel(settings.fadeSpeed));
        styleCard.addView(tvFade);
        SeekBar sbFade = new SeekBar(this);
        sbFade.setMax(29); // 1..30
        sbFade.setProgress(Math.max(0, Math.min(29, settings.fadeSpeed - 1)));
        sbFade.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.fadeSpeed = 1 + p;
            tvFade.setText(formatFadeLabel(settings.fadeSpeed));
            saveAndNotifySettings();
        }));
        styleCard.addView(sbFade);

        TextView tvPrev = makeLabel("提前预点亮后续句数：" + settings.previewCount + " 句（0=不剧透后续句）");
        styleCard.addView(tvPrev);
        SeekBar sbPrev = new SeekBar(this);
        sbPrev.setMax(2);
        sbPrev.setProgress(settings.previewCount);
        sbPrev.setOnSeekBarChangeListener(new SimpleSeekListener(p -> {
            settings.previewCount = p;
            tvPrev.setText("多句预点亮槽位数：" + p + " 句（0=关闭）");
            saveAndNotifySettings();
        }));
        styleCard.addView(sbPrev);
        body.addView(styleCard);

        // Switches card
        LinearLayout swCard = makeCard("特效与播放行为开关");
        swCard.addView(makeSwitchRow("文字外发光效果", settings.glowEnabled, v -> {
            settings.glowEnabled = v; saveAndNotifySettings(); miniPreview.applySettings(settings);
        }));
        swCard.addView(makeSwitchRow("3D 透视变换", settings.perspectiveEnabled, v -> {
            settings.perspectiveEnabled = v; saveAndNotifySettings(); miniPreview.applySettings(settings);
        }));
        swCard.addView(makeSwitchRow("未唱句保持暗态（关闭则亮态逐字常驻）", settings.previewKeepDim, v -> {
            settings.previewKeepDim = v; saveAndNotifySettings();
        }));
        swCard.addView(makeSwitchRow("暂停时隐藏歌词（v3.1.0 特性）", settings.hideOnPause, v -> {
            settings.hideOnPause = v; saveAndNotifySettings();
        }));
        swCard.addView(makeSwitchRow("过滤作词 / 编曲等制作人行", settings.filterCredits, v -> {
            settings.filterCredits = v; saveAndNotifySettings();
        }));
        swCard.addView(makeSwitchRow("自动跳过 Inst / 纯音乐伴奏", settings.filterInst, v -> {
            settings.filterInst = v; saveAndNotifySettings();
        }));
        body.addView(swCard);

        // Keyword effects & Duet coloring card
        LinearLayout fxCard = makeCard("关键词特效 & 对唱变色");
        fxCard.addView(makeSwitchRow("开启关键词变色特效（命中自动切色）", settings.keywordEffectEnabled, v -> {
            settings.keywordEffectEnabled = v; saveAndNotifySettings();
        }));
        LinearLayout kwBtnRow = new LinearLayout(this);
        kwBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnEditKw = makeDarkBtn("编辑关键词规则");
        btnEditKw.setOnClickListener(v -> showKeywordRulesDialog());
        Button btnPreviewKw = makeDarkBtn("预览特效(Lament)");
        btnPreviewKw.setOnClickListener(v -> {
            miniPreview.applySettings(settings);
            miniPreview.showSampleText("Lament! 心碎的咏叹调");
        });
        kwBtnRow.addView(btnEditKw, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.1f));
        kwBtnRow.addView(btnPreviewKw, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        fxCard.addView(kwBtnRow);

        fxCard.addView(makeLabel("对唱变色模式（副声部自动切粉紫高亮）"));
        Spinner spDuet = new Spinner(this);
        String[] duetLabels = {"关闭对唱变色", "自动识别（括号和声 / 角色前缀切换）", "逐句交替双色"};
        String[] duetVals = {LyricSettings.DUET_OFF, LyricSettings.DUET_AUTO, LyricSettings.DUET_ALTERNATE};
        spDuet.setAdapter(makeSpinnerAdapter(duetLabels));
        for (int i = 0; i < duetVals.length; i++) if (duetVals[i].equals(settings.duetMode)) spDuet.setSelection(i);
        spDuet.setOnItemSelectedListener(new SimpleItemSelected(pos -> {
            settings.duetMode = duetVals[pos];
            saveAndNotifySettings();
        }));
        fxCard.addView(spDuet);
        body.addView(fxCard);

        sv.addView(body);
        return sv;
    }

    private void refreshColorSwatchButtons() {
        if (btnPickTextColor == null) return;
        styleColorBtn(btnPickTextColor, "文字", settings.textColor);
        styleColorBtn(btnPickStrokeColor, "描边", settings.strokeColor);
        styleColorBtn(btnPickGlowColor, "发光", settings.glowColor);
    }

    private void styleColorBtn(Button btn, String label, int color) {
        btn.setText(label + " " + LyricSettings.formatHex(color));
        btn.setTextSize(11f);
        btn.setBackground(makeRoundBg(0xFF22202C, 8, color | 0xFF000000));
        btn.setTextColor(color | 0xFF000000);
    }

    private void refreshTrackPresetList() {
        if (trackPresetListContainer == null) return;
        trackPresetListContainer.removeAllViews();
        List<LyricSettings.TrackColorPreset> list = LyricSettings.listTrackPresets(this);
        if (list.isEmpty()) {
            TextView empty = makeLabel("暂无已保存的曲目专属预设");
            trackPresetListContainer.addView(empty);
            return;
        }
        for (LyricSettings.TrackColorPreset item : list) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackground(makeRoundBg(0xFF14131A, 8, BORDER));
            row.setPadding(dp(10), dp(6), dp(8), dp(6));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, dp(4), 0, 0);
            row.setLayoutParams(rlp);

            View dot1 = new View(this);
            dot1.setBackground(makeRoundBg(item.textColor | 0xFF000000, 10, BORDER));
            LinearLayout.LayoutParams d1lp = new LinearLayout.LayoutParams(dp(14), dp(14));
            d1lp.setMargins(0, 0, dp(4), 0);
            row.addView(dot1, d1lp);

            View dot2 = new View(this);
            dot2.setBackground(makeRoundBg(item.strokeColor | 0xFF000000, 10, BORDER));
            LinearLayout.LayoutParams d2lp = new LinearLayout.LayoutParams(dp(14), dp(14));
            d2lp.setMargins(0, 0, dp(8), 0);
            row.addView(dot2, d2lp);

            TextView tvName = new TextView(this);
            tvName.setText(item.displayName);
            tvName.setTextColor(TEXT_MAIN);
            tvName.setTextSize(12f);
            tvName.setSingleLine(true);
            row.addView(tvName, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button btnLoad = makeDarkBtn("载入");
            btnLoad.setTextSize(11f);
            btnLoad.setOnClickListener(v -> {
                settings.presetName = LyricSettings.PRESET_CUSTOM;
                settings.textColor = item.textColor;
                settings.strokeColor = item.strokeColor;
                settings.glowColor = item.glowColor;
                etTrackPresetName.setText(item.displayName);
                saveAndNotifySettings();
                refreshColorSwatchButtons();
                miniPreview.applySettings(settings);
                miniPreview.showSampleText(item.displayName + "\nFly, broken wings");
            });
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(56), dp(34));
            llp.setMargins(dp(4), 0, 0, 0);
            row.addView(btnLoad, llp);

            Button btnDel = makeDarkBtn("删");
            btnDel.setTextSize(11f);
            btnDel.setTextColor(0xFFFF7A7A);
            btnDel.setOnClickListener(v -> {
                LyricSettings.deleteTrackPreset(this, item.trackKey);
                saveAndNotifySettings();
                refreshTrackPresetList();
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(42), dp(34));
            dlp.setMargins(dp(4), 0, 0, 0);
            row.addView(btnDel, dlp);

            trackPresetListContainer.addView(row);
        }
    }

    private static String formatLingerLabel(int count) {
        if (count <= 0) return "空中滞留旧句数：0 句（切句时旧句立刻消散）";
        return "空中滞留旧句数：" + count + " 句（播到第 " + (count + 2) + " 句时第 1 句开始消散）";
    }

    private static String formatFadeLabel(int speed) {
        float sec = (190f / Math.max(1, speed)) * 0.03f;
        return String.format(Locale.US, "歌词消散速度：%d（越小越慢，约 %.1f 秒淡完）", speed, sec);
    }

    private void showKeywordRulesDialog() {
        EditText et = new EditText(this);
        et.setText(settings.keywordRules);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        et.setMinLines(6);
        et.setTextSize(13f);
        new AlertDialog.Builder(this)
                .setTitle("关键词变色规则（每行一条：词=预设名 或 词=#字色,#描边色）")
                .setView(et)
                .setPositiveButton("保存", (d, w) -> {
                    settings.keywordRules = et.getText().toString();
                    saveAndNotifySettings();
                    Toast.makeText(this, "关键词规则已保存", Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("恢复默认", (d, w) -> {
                    settings.keywordRules = LyricSettings.DEFAULT_KEYWORD_RULES;
                    saveAndNotifySettings();
                    Toast.makeText(this, "已恢复默认关键词规则", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== TAB 3: Logs & About ====================
    private View buildLogTab() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(14), dp(14), dp(14), dp(14));

        LinearLayout aboutCard = makeCard("关于本项目");
        aboutCard.addView(makeInfoLine("LimbusLyricSimulator 手机移植版 (v3.1.0-mobile)\n" +
                "• 原项目：YouRanCoder/LimbusLyricSimulator (GPL-3.0)\n" +
                "• 移动端特性：网易云通知/媒体会话实时同步 + B站扫码/Cookie 字幕演出舞台"));
        root.addView(aboutCard);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button btnRef = makeGoldBtn("刷新日志");
        btnRef.setOnClickListener(v -> tvLogDump.setText(AppLog.dump()));
        Button btnCopy = makeDarkBtn("复制日志");
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("LimbusLog", AppLog.dump()));
                Toast.makeText(this, "已复制日志", Toast.LENGTH_SHORT).show();
            }
        });
        Button btnClr = makeDarkBtn("清空");
        btnClr.setOnClickListener(v -> { AppLog.clear(); tvLogDump.setText(""); });
        btnRow.addView(btnRef, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnRow.addView(btnCopy, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        btnRow.addView(btnClr, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.7f));
        root.addView(btnRow);

        ScrollView sv = new ScrollView(this);
        sv.setBackground(makeRoundBg(0xFF0A0A0E, 10, BORDER));
        sv.setPadding(dp(10), dp(10), dp(10), dp(10));
        tvLogDump = new TextView(this);
        tvLogDump.setTextColor(0xFFCCCBC4);
        tvLogDump.setTextSize(11f);
        tvLogDump.setTypeface(Typeface.MONOSPACE);
        sv.addView(tvLogDump);
        LinearLayout.LayoutParams logLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        logLp.setMargins(0, dp(10), 0, 0);
        root.addView(sv, logLp);
        return root;
    }

    private void saveAndNotifySettings() {
        settings.save(this);
        LyricOverlayService.refreshSettingsIfRunning(this);
    }

    // ==================== UI Helpers ====================
    private LinearLayout makeCard(String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(makeRoundBg(BG_CARD, 12, BORDER));
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(12));
        card.setLayoutParams(lp);

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextColor(GOLD);
        tv.setTextSize(14f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, 0, 0, dp(8));
        card.addView(tv);
        return card;
    }

    private TextView makeInfoLine(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(TEXT_MAIN);
        tv.setTextSize(13f);
        tv.setPadding(0, dp(4), 0, dp(6));
        return tv;
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(TEXT_DIM);
        tv.setTextSize(12f);
        tv.setPadding(0, dp(8), 0, dp(4));
        return tv;
    }

    private Button makeGoldBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(0xFF121216);
        b.setTextSize(13f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setAllCaps(false);
        b.setBackground(makeRoundBg(GOLD, 8, 0));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        lp.setMargins(dp(3), dp(4), dp(3), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private Button makeDarkBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextColor(TEXT_MAIN);
        b.setTextSize(13f);
        b.setAllCaps(false);
        b.setBackground(makeRoundBg(0xFF282634, 8, BORDER));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        lp.setMargins(dp(3), dp(4), dp(3), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout makeSwitchRow(String label, boolean checked, BoolCallback cb) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(TEXT_MAIN);
        tv.setTextSize(13f);
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setOnCheckedChangeListener((b, isChecked) -> cb.onChange(isChecked));
        row.addView(sw);
        return row;
    }

    private ArrayAdapter<String> makeSpinnerAdapter(String[] items) {
        ArrayAdapter<String> ad = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return ad;
    }

    private GradientDrawable makeRoundBg(int fillColor, int radiusDp, int strokeColor) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) d.setStroke(dp(1), strokeColor);
        return d;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(statusUpdater);
        executor.shutdownNow();
    }

    private interface BoolCallback { void onChange(boolean val); }
    private interface IntCallback { void onValue(int val); }

    private static class SimpleSeekListener implements SeekBar.OnSeekBarChangeListener {
        private final IntCallback cb;
        SimpleSeekListener(IntCallback cb) { this.cb = cb; }
        @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) { if (fromUser) cb.onValue(p); }
        @Override public void onStartTrackingTouch(SeekBar sb) {}
        @Override public void onStopTrackingTouch(SeekBar sb) {}
    }

    private static class SimpleItemSelected implements AdapterView.OnItemSelectedListener {
        private final IntCallback cb;
        private boolean init = true;
        SimpleItemSelected(IntCallback cb) { this.cb = cb; }
        @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
            if (init) { init = false; return; }
            cb.onValue(pos);
        }
        @Override public void onNothingSelected(AdapterView<?> p) {}
    }
}
