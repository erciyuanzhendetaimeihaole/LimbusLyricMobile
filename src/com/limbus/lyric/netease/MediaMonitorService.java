package com.limbus.lyric.netease;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;

import com.limbus.lyric.util.AppLog;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Monitors active Android MediaSessions for both NetEase Cloud Music
 * and Bilibili playback state, metadata, and real-time interpolated position.
 *
 * Also supports direct MediaSessionManager fallback queries when notification
 * listener access is already granted but the OS has delayed rebinding the service.
 */
public class MediaMonitorService extends NotificationListenerService {
    private static final Set<String> NETEASE_PACKAGES = new HashSet<>(Arrays.asList(
            "com.netease.cloudmusic",
            "com.netease.cloudmusic.lite",
            "com.netease.cloudmusic.play",
            "com.netease.cloudmusic.iot"
    ));

    private static final Set<String> BILI_PACKAGES = new HashSet<>(Arrays.asList(
            "tv.danmaku.bili",
            "com.bilibili.app.in",
            "com.bilibili.app.blue",
            "tv.danmaku.bilibilihd"
    ));

    public static class MediaSnapshot {
        public final String packageName;
        public final String title;
        public final String artist;
        public final long durationMs;
        public final long positionMs;
        public final boolean isPlaying;
        public final boolean hasValidPosition;

        public MediaSnapshot(String packageName, String title, String artist,
                             long durationMs, long positionMs, boolean isPlaying, boolean hasValidPosition) {
            this.packageName = packageName;
            this.title = title == null ? "" : title;
            this.artist = artist == null ? "" : artist;
            this.durationMs = durationMs;
            this.positionMs = Math.max(0L, positionMs);
            this.isPlaying = isPlaying;
            this.hasValidPosition = hasValidPosition;
        }

        public String trackKey() {
            return title + "||" + artist + "||" + durationMs;
        }

        public boolean hasTrack() {
            return !title.trim().isEmpty();
        }
    }

    private static volatile MediaMonitorService instance;
    private static volatile long lastRebindAttemptMs = 0L;

    private MediaSessionManager sessionManager;
    private MediaController netEaseController;
    private MediaController biliController;
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            this::pickControllers;

    public static boolean isConnected() {
        return instance != null;
    }

    /**
     * Checks whether the system has actually granted Notification Listener permission,
     * independent of whether the service binding is currently alive.
     */
    public static boolean isPermissionGranted(Context ctx) {
        if (ctx == null) return false;
        ComponentName cn = new ComponentName(ctx.getApplicationContext(), MediaMonitorService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            try {
                NotificationManager nm = (NotificationManager) ctx.getApplicationContext()
                        .getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.isNotificationListenerAccessGranted(cn)) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            String flat = Settings.Secure.getString(
                    ctx.getContentResolver(), "enabled_notification_listeners");
            if (flat != null && !flat.isEmpty()) {
                String full = cn.flattenToString();
                String shortName = cn.flattenToShortString();
                for (String item : flat.split(":")) {
                    if (full.equals(item) || shortName.equals(item)
                            || item.contains(ctx.getPackageName() + "/")) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return instance != null;
    }

    /**
     * Requests the OS to rebind MediaMonitorService when permission is already granted
     * (commonly needed after APK overwrite install or ROM background kill).
     */
    public static void ensureBound(Context ctx) {
        if (ctx == null || instance != null) return;
        if (!isPermissionGranted(ctx)) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastRebindAttemptMs < 8000L) return;
        lastRebindAttemptMs = now;
        try {
            ComponentName cn = new ComponentName(ctx.getApplicationContext(), MediaMonitorService.class);
            NotificationListenerService.requestRebind(cn);
            AppLog.i("检测到通知使用权已授权但服务未绑定，已请求系统重新绑定");
        } catch (Throwable e) {
            AppLog.e("请求重新绑定通知监听服务失败", e);
        }
    }

    public static MediaSnapshot getCurrentSnapshot() {
        return getNetEaseSnapshot(null);
    }

    public static MediaSnapshot getNetEaseSnapshot() {
        return getNetEaseSnapshot(null);
    }

    public static MediaSnapshot getNetEaseSnapshot(Context fallbackCtx) {
        MediaMonitorService svc = instance;
        if (svc != null) {
            return svc.readControllerSnapshot(true);
        }
        if (fallbackCtx != null && isPermissionGranted(fallbackCtx)) {
            ensureBound(fallbackCtx);
            return readSnapshotDirect(fallbackCtx, true);
        }
        return null;
    }

    public static MediaSnapshot getBiliSnapshot() {
        return getBiliSnapshot(null);
    }

    public static MediaSnapshot getBiliSnapshot(Context fallbackCtx) {
        MediaMonitorService svc = instance;
        if (svc != null) {
            return svc.readControllerSnapshot(false);
        }
        if (fallbackCtx != null && isPermissionGranted(fallbackCtx)) {
            ensureBound(fallbackCtx);
            return readSnapshotDirect(fallbackCtx, false);
        }
        return null;
    }

    private static MediaSnapshot readSnapshotDirect(Context ctx, boolean isNetEase) {
        try {
            Context appCtx = ctx.getApplicationContext();
            MediaSessionManager mgr = (MediaSessionManager) appCtx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (mgr == null) return null;
            ComponentName cn = new ComponentName(appCtx, MediaMonitorService.class);
            List<MediaController> controllers = mgr.getActiveSessions(cn);
            if (controllers == null) return null;
            for (MediaController c : controllers) {
                String pkg = c.getPackageName();
                if (pkg == null) continue;
                boolean match = isNetEase
                        ? (NETEASE_PACKAGES.contains(pkg) || pkg.contains("netease.cloudmusic"))
                        : (BILI_PACKAGES.contains(pkg) || pkg.contains("danmaku.bili") || pkg.contains("bilibili"));
                if (match) {
                    return snapshotFromController(c);
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        AppLog.i("通知监听服务已连接（网易云 / B站 媒体监听就绪）");
        try {
            sessionManager = (MediaSessionManager) getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName cn = new ComponentName(this, MediaMonitorService.class);
            if (sessionManager != null) {
                sessionManager.addOnActiveSessionsChangedListener(sessionsListener, cn);
                pickControllers(sessionManager.getActiveSessions(cn));
            }
        } catch (Throwable e) {
            AppLog.e("初始化 MediaSessionManager 失败", e);
        }
    }

    @Override
    public void onListenerDisconnected() {
        super.onListenerDisconnected();
        if (sessionManager != null) {
            try {
                sessionManager.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (Throwable ignored) {
            }
        }
        netEaseController = null;
        biliController = null;
        instance = null;
        AppLog.w("通知监听服务已断开");
    }

    private synchronized void pickControllers(List<MediaController> controllers) {
        if (controllers == null) {
            netEaseController = null;
            biliController = null;
            return;
        }
        MediaController foundNe = null;
        MediaController foundBili = null;
        for (MediaController c : controllers) {
            String pkg = c.getPackageName();
            if (pkg == null) continue;
            if (foundNe == null && (NETEASE_PACKAGES.contains(pkg) || pkg.contains("netease.cloudmusic"))) {
                foundNe = c;
            }
            if (foundBili == null && (BILI_PACKAGES.contains(pkg) || pkg.contains("danmaku.bili") || pkg.contains("bilibili"))) {
                foundBili = c;
            }
        }
        netEaseController = foundNe;
        biliController = foundBili;
    }

    private synchronized MediaSnapshot readControllerSnapshot(boolean isNetEase) {
        MediaController c = isNetEase ? netEaseController : biliController;
        if (c == null && sessionManager != null) {
            try {
                ComponentName cn = new ComponentName(this, MediaMonitorService.class);
                pickControllers(sessionManager.getActiveSessions(cn));
                c = isNetEase ? netEaseController : biliController;
            } catch (Throwable ignored) {
            }
        }
        if (c == null) return null;
        return snapshotFromController(c);
    }

    private static MediaSnapshot snapshotFromController(MediaController c) {
        MediaMetadata meta = c.getMetadata();
        PlaybackState state = c.getPlaybackState();
        String title = meta != null ? meta.getString(MediaMetadata.METADATA_KEY_TITLE) : "";
        String artist = meta != null ? meta.getString(MediaMetadata.METADATA_KEY_ARTIST) : "";
        if ((artist == null || artist.isEmpty()) && meta != null) {
            artist = meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        long duration = meta != null ? meta.getLong(MediaMetadata.METADATA_KEY_DURATION) : 0L;

        boolean playing = false;
        long pos = 0L;
        boolean hasValidPos = false;
        if (state != null) {
            int st = state.getState();
            playing = (st == PlaybackState.STATE_PLAYING || st == PlaybackState.STATE_BUFFERING);
            long basePos = state.getPosition();
            if (basePos >= 0 && basePos != PlaybackState.PLAYBACK_POSITION_UNKNOWN) {
                hasValidPos = true;
                pos = basePos;
                if (st == PlaybackState.STATE_PLAYING && state.getLastPositionUpdateTime() > 0) {
                    long delta = SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime();
                    float speed = state.getPlaybackSpeed() > 0 ? state.getPlaybackSpeed() : 1.0f;
                    pos += Math.round(delta * speed);
                }
            }
        }
        if (duration > 0 && pos > duration) {
            pos = duration;
        }
        return new MediaSnapshot(c.getPackageName(), title, artist, duration, pos, playing, hasValidPos);
    }
}
