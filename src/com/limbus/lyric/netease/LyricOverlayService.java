package com.limbus.lyric.netease;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.WindowManager;

import com.limbus.lyric.engine.LimbusLyricView;
import com.limbus.lyric.model.LyricLine;
import com.limbus.lyric.model.LyricSettings;
import com.limbus.lyric.ui.MainActivity;
import com.limbus.lyric.util.AppLog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Foreground Service managing the global touch-through Limbus floating lyric overlay.
 * Supports two modes:
 * 1. NetEase Cloud Music auto-sync (default)
 * 2. Bilibili subtitle floating overlay (syncs to Bilibili MediaSession when available,
 *    with internal clock + notification/UI offset & play/pause controls)
 */
public class LyricOverlayService extends Service {
    private static final String CHANNEL_ID = "limbus_lyric_overlay";
    private static final int NOTIF_ID = 1001;

    public static final String ACTION_STOP = "com.limbus.lyric.ACTION_STOP";
    public static final String ACTION_RELOAD_SETTINGS = "com.limbus.lyric.ACTION_RELOAD_SETTINGS";
    public static final String ACTION_START_BILI_OVERLAY = "com.limbus.lyric.ACTION_START_BILI_OVERLAY";
    public static final String ACTION_EXIT_BILI_OVERLAY = "com.limbus.lyric.ACTION_EXIT_BILI_OVERLAY";
    public static final String ACTION_BILI_TOGGLE_PAUSE = "com.limbus.lyric.ACTION_BILI_TOGGLE_PAUSE";
    public static final String ACTION_BILI_OFFSET_MINUS = "com.limbus.lyric.ACTION_BILI_OFFSET_MINUS";
    public static final String ACTION_BILI_OFFSET_PLUS = "com.limbus.lyric.ACTION_BILI_OFFSET_PLUS";

    private static volatile LyricOverlayService instance;
    private static volatile String lastStatusText = "悬浮窗未启动";
    private static volatile boolean biliOverlayMode = false;
    private static volatile String pendingBiliTitle = "";
    private static volatile List<LyricLine> pendingBiliLines = new ArrayList<>();

    private WindowManager windowManager;
    private LimbusLyricView lyricView;
    private LyricSettings settings;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private String currentTrackKey = "";
    private String currentTrackTitle = "";
    private String currentTrackArtist = "";
    private boolean lastPlayingState = false;
    private boolean hasLoadedLyrics = false;
    private int fetchGeneration = 0;

    // Bilibili overlay sync state
    private boolean biliLastPlaying = true;
    private boolean biliUsingExternalClock = false;

    private final Runnable pollRunnable = new Runnable() {
        @Override
        public void run() {
            if (biliOverlayMode) {
                pollBilibili();
            } else {
                pollNetEase();
            }
            handler.postDelayed(this, 150L);
        }
    };

    public static boolean isRunning() {
        return instance != null;
    }

    public static boolean isBiliOverlayActive() {
        return instance != null && biliOverlayMode;
    }

    public static String getLastStatusText() {
        return lastStatusText;
    }

    public static void startBiliOverlay(Context ctx, String title, List<LyricLine> lines) {
        pendingBiliTitle = title == null ? "B站字幕" : title;
        pendingBiliLines = new ArrayList<>(lines);
        Intent i = new Intent(ctx, LyricOverlayService.class);
        i.setAction(ACTION_START_BILI_OVERLAY);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    public static void exitBiliOverlayMode(Context ctx) {
        LyricOverlayService svc = instance;
        if (svc != null) {
            svc.handler.post(svc::exitBiliModeInternal);
        }
    }

    public static void biliTogglePlayPause() {
        LyricOverlayService svc = instance;
        if (svc != null && biliOverlayMode && svc.lyricView != null) {
            svc.handler.post(() -> {
                if (svc.lyricView.isPaused()) {
                    svc.lyricView.resumeLyric();
                    svc.biliLastPlaying = true;
                } else {
                    svc.lyricView.pauseLyric();
                    svc.biliLastPlaying = false;
                }
                svc.updateNotification(lastStatusText);
            });
        }
    }

    public static void biliRestartFromZero() {
        LyricOverlayService svc = instance;
        if (svc != null && biliOverlayMode && svc.lyricView != null) {
            svc.handler.post(() -> {
                svc.biliUsingExternalClock = false;
                svc.lyricView.switchToInternalClock(0L);
                svc.lyricView.seekInternalMs(0L);
                svc.lyricView.resumeLyric();
            });
        }
    }

    public static void biliAdjustOffset(Context ctx, int deltaMs) {
        LyricOverlayService svc = instance;
        if (svc != null && svc.lyricView != null) {
            svc.handler.post(() -> {
                svc.settings.lyricOffsetMs = Math.max(-10000, Math.min(10000, svc.settings.lyricOffsetMs + deltaMs));
                svc.settings.save(ctx);
                svc.lyricView.setLyricOffsetMs(svc.settings.lyricOffsetMs);
                lastStatusText = String.format(Locale.US, "B站悬浮：%s (偏移 %+.1fs)",
                        pendingBiliTitle, svc.settings.lyricOffsetMs / 1000f);
                svc.updateNotification(lastStatusText);
            });
        }
    }

    public static void refreshSettingsIfRunning(Context ctx) {
        LyricOverlayService svc = instance;
        if (svc != null) {
            svc.handler.post(() -> {
                svc.settings = svc.resolveEffectiveSettings(ctx);
                if (svc.lyricView != null) {
                    svc.lyricView.applySettings(svc.settings);
                }
            });
        }
    }

    private LyricSettings resolveEffectiveSettings(Context ctx) {
        if (biliOverlayMode) {
            return LyricSettings.loadForTrack(ctx, pendingBiliTitle);
        }
        if (currentTrackTitle != null && !currentTrackTitle.isEmpty()) {
            String full = currentTrackArtist == null || currentTrackArtist.isEmpty()
                    ? currentTrackTitle : (currentTrackTitle + " - " + currentTrackArtist);
            return LyricSettings.loadForTrack(ctx, full, currentTrackTitle);
        }
        return LyricSettings.load(ctx);
    }

    public static void previewSampleIfRunning(String text) {
        LyricOverlayService svc = instance;
        if (svc != null && svc.lyricView != null) {
            svc.handler.post(() -> svc.lyricView.showSampleText(text));
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        settings = LyricSettings.load(this);
        createNotificationChannel();
        startForeground(NOTIF_ID, buildNotification("等待网易云音乐播放..."));

        if (!Settings.canDrawOverlays(this)) {
            AppLog.w("缺少悬浮窗权限，停止服务");
            lastStatusText = "缺少悬浮窗权限";
            stopSelf();
            return;
        }

        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        lyricView = new LimbusLyricView(this);
        lyricView.applySettings(settings);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
        );
        lp.gravity = Gravity.TOP | Gravity.START;
        windowManager.addView(lyricView, lp);

        lastStatusText = "悬浮窗已开启，等待网易云播放...";
        AppLog.i("全局悬浮窗服务已启动");
        handler.post(pollRunnable);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            String act = intent.getAction();
            if (ACTION_STOP.equals(act)) {
                stopSelf();
                return START_NOT_STICKY;
            } else if (ACTION_RELOAD_SETTINGS.equals(act)) {
                settings = LyricSettings.load(this);
                if (lyricView != null) lyricView.applySettings(settings);
            } else if (ACTION_START_BILI_OVERLAY.equals(act)) {
                enterBiliModeInternal();
            } else if (ACTION_EXIT_BILI_OVERLAY.equals(act)) {
                exitBiliModeInternal();
            } else if (ACTION_BILI_TOGGLE_PAUSE.equals(act)) {
                biliTogglePlayPause();
            } else if (ACTION_BILI_OFFSET_MINUS.equals(act)) {
                biliAdjustOffset(this, -500);
            } else if (ACTION_BILI_OFFSET_PLUS.equals(act)) {
                biliAdjustOffset(this, 500);
            }
        }
        return START_STICKY;
    }

    private void enterBiliModeInternal() {
        if (lyricView == null || pendingBiliLines.isEmpty()) return;
        biliOverlayMode = true;
        biliUsingExternalClock = false;
        biliLastPlaying = true;
        settings = LyricSettings.loadForTrack(this, pendingBiliTitle);
        lyricView.applySettings(settings);
        lyricView.setTimeline(pendingBiliLines, false);
        lastStatusText = "B站悬浮演出中：" + pendingBiliTitle + " (" + pendingBiliLines.size() + "句)";
        updateNotification(lastStatusText);
        AppLog.i("已切换至 B 站全局悬浮联动模式：" + pendingBiliTitle);
    }

    private void exitBiliModeInternal() {
        biliOverlayMode = false;
        currentTrackKey = "";
        hasLoadedLyrics = false;
        if (lyricView != null) lyricView.stopLyric();
        lastStatusText = "已切回网易云自动监听";
        updateNotification(lastStatusText);
        AppLog.i("已退出 B 站悬浮联动模式，恢复网易云监听");
    }

    private void pollBilibili() {
        if (lyricView == null) return;
        MediaMonitorService.MediaSnapshot snap = MediaMonitorService.getBiliSnapshot(this);
        if (snap == null) return;
        // Sync play/pause & position when Bilibili publishes an active MediaSession
        if (snap.isPlaying != biliLastPlaying) {
            biliLastPlaying = snap.isPlaying;
            if (snap.isPlaying) lyricView.resumeLyric();
            else lyricView.pauseLyric();
        }
        if (snap.isPlaying && snap.hasValidPosition && snap.positionMs > 0) {
            biliUsingExternalClock = true;
            lyricView.setExternalTime(snap.positionMs);
        } else if (biliUsingExternalClock && !snap.hasValidPosition) {
            biliUsingExternalClock = false;
            lyricView.switchToInternalClock(lyricView.getCurrentInternalMs());
        }
    }

    private void pollNetEase() {
        MediaMonitorService.MediaSnapshot snap = MediaMonitorService.getNetEaseSnapshot(this);
        if (snap == null || !snap.hasTrack()) {
            if (!MediaMonitorService.isPermissionGranted(this)) {
                lastStatusText = "未授予「通知使用权」，无法读取网易云";
            } else if (!currentTrackKey.isEmpty()) {
                lastStatusText = "等待网易云音乐播放...";
            }
            return;
        }

        String key = snap.trackKey();
        if (!key.equals(currentTrackKey)) {
            currentTrackKey = key;
            currentTrackTitle = snap.title;
            currentTrackArtist = snap.artist;
            hasLoadedLyrics = false;
            lastPlayingState = snap.isPlaying;
            int gen = ++fetchGeneration;
            String label = snap.title + (snap.artist.isEmpty() ? "" : " - " + snap.artist);
            lastStatusText = "正在获取歌词：" + label;
            updateNotification(lastStatusText);
            lyricView.stopLyric();

            LyricSettings snapSettings = resolveEffectiveSettings(this);
            settings = snapSettings;
            lyricView.applySettings(snapSettings);
            executor.execute(() -> {
                NetEaseLyricClient.SearchResult res = NetEaseLyricClient.searchAndFetch(
                        snap.title, snap.artist, snap.durationMs, snapSettings);
                handler.post(() -> {
                    if (gen != fetchGeneration || lyricView == null || biliOverlayMode) return;
                    if (res == null || res.lines.isEmpty()) {
                        lastStatusText = "未找到歌词：" + label;
                        updateNotification(lastStatusText);
                        return;
                    }
                    hasLoadedLyrics = true;
                    List<LyricLine> lines = res.lines;
                    lyricView.setTimeline(lines, true);
                    MediaMonitorService.MediaSnapshot latest = MediaMonitorService.getNetEaseSnapshot(this);
                    if (latest != null && latest.trackKey().equals(key)) {
                        lyricView.setExternalTime(latest.positionMs);
                        if (!latest.isPlaying) lyricView.pauseLyric();
                    }
                    lastStatusText = "演出中：" + label + (res.usedYrc ? " [YRC逐字]" : " [LRC]");
                    updateNotification(lastStatusText);
                });
            });
            return;
        }

        if (hasLoadedLyrics && lyricView != null) {
            if (snap.isPlaying != lastPlayingState) {
                lastPlayingState = snap.isPlaying;
                if (snap.isPlaying) lyricView.resumeLyric();
                else lyricView.pauseLyric();
            }
            if (snap.isPlaying) {
                lyricView.setExternalTime(snap.positionMs);
            }
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "Limbus 歌词悬浮窗", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("保持网易云与 B 站字幕悬浮窗运行");
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(ch);
        }
    }

    private PendingIntent servicePi(String action, int reqCode) {
        Intent i = new Intent(this, LyricOverlayService.class);
        i.setAction(action);
        return PendingIntent.getService(this, reqCode, i, PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification(String text) {
        Intent openIntent = new Intent(this, MainActivity.class);
        PendingIntent openPi = PendingIntent.getActivity(
                this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setContentTitle(biliOverlayMode ? "Limbus B站字幕悬浮" : "Limbus 歌词演出")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(openPi)
                .setOngoing(true);

        if (biliOverlayMode) {
            b.addAction(new Notification.Action.Builder(null, "暂停/继续", servicePi(ACTION_BILI_TOGGLE_PAUSE, 2)).build());
            b.addAction(new Notification.Action.Builder(null, "-0.5s", servicePi(ACTION_BILI_OFFSET_MINUS, 3)).build());
            b.addAction(new Notification.Action.Builder(null, "+0.5s", servicePi(ACTION_BILI_OFFSET_PLUS, 4)).build());
        } else {
            b.addAction(new Notification.Action.Builder(null, "停止", servicePi(ACTION_STOP, 1)).build());
        }
        return b.build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification(text));
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(pollRunnable);
        executor.shutdownNow();
        biliOverlayMode = false;
        if (lyricView != null && windowManager != null) {
            try {
                lyricView.stopLyric();
                windowManager.removeView(lyricView);
            } catch (Throwable ignored) {
            }
        }
        lyricView = null;
        instance = null;
        lastStatusText = "悬浮窗已关闭";
        AppLog.i("全局悬浮窗服务已停止");
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
