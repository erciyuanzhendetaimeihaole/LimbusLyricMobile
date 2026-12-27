package com.limbus.lyric.netease;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import android.service.notification.NotificationListenerService;

import com.limbus.lyric.util.AppLog;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Monitors active Android MediaSessions for both NetEase Cloud Music
 * and Bilibili playback state, metadata, and real-time interpolated position.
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
    private MediaSessionManager sessionManager;
    private MediaController netEaseController;
    private MediaController biliController;
    private final MediaSessionManager.OnActiveSessionsChangedListener sessionsListener =
            this::pickControllers;

    public static boolean isConnected() {
        return instance != null;
    }

    public static MediaSnapshot getCurrentSnapshot() {
        return getNetEaseSnapshot();
    }

    public static MediaSnapshot getNetEaseSnapshot() {
        MediaMonitorService svc = instance;
        if (svc == null) return null;
        return svc.readControllerSnapshot(true);
    }

    public static MediaSnapshot getBiliSnapshot() {
        MediaMonitorService svc = instance;
        if (svc == null) return null;
        return svc.readControllerSnapshot(false);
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
