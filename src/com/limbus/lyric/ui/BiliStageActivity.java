package com.limbus.lyric.ui;

import android.app.Activity;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import com.limbus.lyric.engine.LimbusLyricView;
import com.limbus.lyric.model.LyricLine;
import com.limbus.lyric.model.LyricSettings;
import com.limbus.lyric.util.AppLog;
import com.limbus.lyric.util.HttpUtil;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * In-app fullscreen stage for Bilibili subtitle performance:
 * plays Bilibili MP4 video (or pure dark stage timer mode) with LimbusLyricView synced on top.
 */
public class BiliStageActivity extends Activity implements SurfaceHolder.Callback {
    public static volatile List<LyricLine> pendingLines = new ArrayList<>();
    public static volatile String pendingTitle = "";
    public static volatile String pendingVideoUrl = null;
    public static volatile long pendingDurationMs = 0L;

    private SurfaceView surfaceView;
    private LimbusLyricView lyricView;
    private LinearLayout hudContainer;
    private TextView tvTitle, tvTime, tvOffset;
    private SeekBar seekBar;
    private Button btnPlayPause;

    private MediaPlayer mediaPlayer;
    private LyricSettings settings;
    private boolean videoMode = false;
    private boolean isPlaying = false;
    private boolean isSeeking = false;
    private boolean hudVisible = true;
    private long totalDurationMs = 180000L;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable syncRunnable = new Runnable() {
        @Override
        public void run() {
            long pos = 0L;
            if (videoMode && mediaPlayer != null) {
                try {
                    pos = mediaPlayer.getCurrentPosition();
                    if (mediaPlayer.isPlaying()) {
                        lyricView.setExternalTime(pos);
                    }
                } catch (IllegalStateException ignored) {
                }
            } else {
                pos = lyricView.getCurrentInternalMs();
            }
            if (!isSeeking && totalDurationMs > 0) {
                seekBar.setProgress((int) Math.min(totalDurationMs, pos));
                tvTime.setText(formatMs(pos) + " / " + formatMs(totalDurationMs));
            }
            handler.postDelayed(this, 60L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        settings = LyricSettings.loadForTrack(this, pendingTitle);

        videoMode = pendingVideoUrl != null && !pendingVideoUrl.isEmpty();
        if (pendingDurationMs > 0) {
            totalDurationMs = pendingDurationMs;
        } else if (!pendingLines.isEmpty()) {
            totalDurationMs = pendingLines.get(pendingLines.size() - 1).timeMs + 10000L;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        if (videoMode) {
            surfaceView = new SurfaceView(this);
            FrameLayout.LayoutParams svLp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
            svLp.gravity = Gravity.CENTER;
            surfaceView.getHolder().addCallback(this);
            root.addView(surfaceView, svLp);
        }

        lyricView = new LimbusLyricView(this);
        lyricView.applySettings(settings);
        root.addView(lyricView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        // Tap layer to toggle HUD
        View tapLayer = new View(this);
        tapLayer.setOnClickListener(v -> {
            hudVisible = !hudVisible;
            hudContainer.setVisibility(hudVisible ? View.VISIBLE : View.GONE);
        });
        root.addView(tapLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        hudContainer = buildHud();
        root.addView(hudContainer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        setContentView(root);

        if (!videoMode) {
            lyricView.setTimeline(pendingLines, false);
            isPlaying = true;
            btnPlayPause.setText("暂停");
            handler.post(syncRunnable);
        }
    }

    private LinearLayout buildHud() {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);

        // Top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackgroundColor(0xAA101016);
        top.setPadding(24, 24, 24, 24);

        Button btnBack = makeSmallBtn("返回");
        btnBack.setOnClickListener(v -> finish());
        top.addView(btnBack);

        tvTitle = new TextView(this);
        tvTitle.setText((videoMode ? "[视频] " : "[纯舞台] ") + pendingTitle);
        tvTitle.setTextColor(Color.parseColor("#FFFEEF"));
        tvTitle.setTextSize(14f);
        tvTitle.setSingleLine(true);
        tvTitle.setPadding(20, 0, 20, 0);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        top.addView(tvTitle, titleLp);

        Button btnRotate = makeSmallBtn("横/竖屏");
        btnRotate.setOnClickListener(v -> {
            int cur = getResources().getConfiguration().orientation;
            if (cur == android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
            } else {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE);
            }
        });
        top.addView(btnRotate);

        overlay.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Middle spacer (passes clicks to tapLayer)
        View spacer = new View(this);
        spacer.setOnClickListener(v -> {
            hudVisible = false;
            hudContainer.setVisibility(View.GONE);
        });
        overlay.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        // Bottom controls
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(0xCC101016);
        bottom.setPadding(28, 18, 28, 28);

        seekBar = new SeekBar(this);
        seekBar.setMax((int) Math.max(1000L, totalDurationMs));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar sb) { isSeeking = true; }
            @Override public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                if (fromUser) tvTime.setText(formatMs(progress) + " / " + formatMs(totalDurationMs));
            }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                isSeeking = false;
                long target = sb.getProgress();
                if (videoMode && mediaPlayer != null) {
                    mediaPlayer.seekTo((int) target);
                    lyricView.setExternalTime(target);
                } else {
                    lyricView.seekInternalMs(target);
                }
            }
        });
        bottom.addView(seekBar);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 12, 0, 0);

        btnPlayPause = makeSmallBtn("播放");
        btnPlayPause.setOnClickListener(v -> togglePlayPause());
        row.addView(btnPlayPause);

        tvTime = new TextView(this);
        tvTime.setText("00:00 / " + formatMs(totalDurationMs));
        tvTime.setTextColor(Color.parseColor("#D8A523"));
        tvTime.setTextSize(12f);
        tvTime.setPadding(16, 0, 16, 0);
        row.addView(tvTime, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        Button btnOffMinus = makeSmallBtn("-0.5s");
        btnOffMinus.setOnClickListener(v -> adjustOffset(-500));
        row.addView(btnOffMinus);

        tvOffset = new TextView(this);
        tvOffset.setText(String.format(Locale.US, "%+.1fs", settings.lyricOffsetMs / 1000f));
        tvOffset.setTextColor(Color.parseColor("#FFFEEF"));
        tvOffset.setTextSize(12f);
        tvOffset.setPadding(10, 0, 10, 0);
        row.addView(tvOffset);

        Button btnOffPlus = makeSmallBtn("+0.5s");
        btnOffPlus.setOnClickListener(v -> adjustOffset(500));
        row.addView(btnOffPlus);

        Button btnPreset = makeSmallBtn(settings.presetName);
        btnPreset.setOnClickListener(v -> {
            if (LyricSettings.PRESET_GENERAL.equals(settings.presetName)) {
                settings.applyPreset(LyricSettings.PRESET_HEARTBREAK);
            } else if (LyricSettings.PRESET_HEARTBREAK.equals(settings.presetName)) {
                settings.applyPreset(LyricSettings.PRESET_COMMAND);
            } else {
                settings.applyPreset(LyricSettings.PRESET_GENERAL);
            }
            settings.save(this);
            lyricView.applySettings(settings);
            btnPreset.setText(settings.presetName);
        });
        row.addView(btnPreset);

        bottom.addView(row);
        overlay.addView(bottom, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return overlay;
    }

    private Button makeSmallBtn(String text) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12f);
        b.setTextColor(Color.parseColor("#FFFEEF"));
        b.setBackgroundColor(0xFF282630);
        b.setPadding(18, 8, 18, 8);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(6, 0, 6, 0);
        b.setLayoutParams(lp);
        return b;
    }

    private void adjustOffset(int deltaMs) {
        int next = Math.max(-10000, Math.min(10000, settings.lyricOffsetMs + deltaMs));
        settings.lyricOffsetMs = next;
        settings.save(this);
        lyricView.setLyricOffsetMs(next);
        tvOffset.setText(String.format(Locale.US, "%+.1fs", next / 1000f));
    }

    private void togglePlayPause() {
        if (videoMode && mediaPlayer != null) {
            if (mediaPlayer.isPlaying()) {
                mediaPlayer.pause();
                lyricView.pauseLyric();
                isPlaying = false;
                btnPlayPause.setText("播放");
            } else {
                mediaPlayer.start();
                lyricView.resumeLyric();
                isPlaying = true;
                btnPlayPause.setText("暂停");
            }
        } else {
            if (isPlaying) {
                lyricView.pauseLyric();
                isPlaying = false;
                btnPlayPause.setText("播放");
            } else {
                lyricView.resumeLyric();
                isPlaying = true;
                btnPlayPause.setText("暂停");
            }
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (!videoMode || mediaPlayer != null) return;
        try {
            mediaPlayer = new MediaPlayer();
            mediaPlayer.setAudioAttributes(new AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build());
            mediaPlayer.setDisplay(holder);
            Map<String, String> headers = new HashMap<>();
            headers.put("Referer", "https://www.bilibili.com/");
            headers.put("User-Agent", HttpUtil.DEFAULT_UA);
            mediaPlayer.setDataSource(this, Uri.parse(pendingVideoUrl), headers);
            mediaPlayer.setOnPreparedListener(mp -> {
                totalDurationMs = mp.getDuration() > 0 ? mp.getDuration() : totalDurationMs;
                seekBar.setMax((int) totalDurationMs);
                lyricView.setTimeline(pendingLines, true);
                mp.start();
                isPlaying = true;
                btnPlayPause.setText("暂停");
                handler.post(syncRunnable);
            });
            mediaPlayer.setOnErrorListener((mp, what, extra) -> {
                AppLog.w("视频播放失败 (what=" + what + ", extra=" + extra + ")，切回纯舞台计时模式");
                Toast.makeText(this, "视频流无法直接播放，已切为纯舞台计时演出", Toast.LENGTH_LONG).show();
                videoMode = false;
                lyricView.setTimeline(pendingLines, false);
                isPlaying = true;
                btnPlayPause.setText("暂停");
                handler.post(syncRunnable);
                return true;
            });
            mediaPlayer.prepareAsync();
        } catch (Throwable e) {
            AppLog.e("初始化视频播放器失败，切回纯舞台模式", e);
            videoMode = false;
            lyricView.setTimeline(pendingLines, false);
            isPlaying = true;
            btnPlayPause.setText("暂停");
            handler.post(syncRunnable);
        }
    }

    @Override public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {}
    @Override public void surfaceDestroyed(SurfaceHolder holder) {}

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(syncRunnable);
        if (mediaPlayer != null) {
            try { mediaPlayer.stop(); } catch (Throwable ignored) {}
            try { mediaPlayer.release(); } catch (Throwable ignored) {}
            mediaPlayer = null;
        }
        if (lyricView != null) lyricView.stopLyric();
    }

    private static String formatMs(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L);
    }
}
