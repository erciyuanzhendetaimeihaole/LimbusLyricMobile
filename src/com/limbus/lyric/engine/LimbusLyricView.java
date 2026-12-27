package com.limbus.lyric.engine;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.View;

import com.limbus.lyric.model.LyricLine;
import com.limbus.lyric.model.LyricSettings;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Native Android port of LimbusLyricSimulator's LyricWindow (v3.2-mobile).
 * Supports:
 * - True YRC word-by-word millisecond timing (with LRC fallback)
 * - Keyword effect palette overrides & duet speaker auto/alternate coloring
 * - Char-by-char reveal, micro-shake, rotation, 3D perspective, glow, FadingLine, preview slots, pause-hide
 */
public class LimbusLyricView extends View {
    private static final float SLOT_FADE_IN_SEC = 0.4f;
    private static final long SLOT_REVEAL_MS = 50L;
    private static final long FRAME_MS = 30L;
    private static final Pattern SPEAKER_PREFIX = Pattern.compile("^\\s*([\\u4e00-\\u9fffA-Za-z0-9]{1,6})[：:]");

    private static Typeface cachedSourceHan;
    private static Typeface cachedMikodacs;

    private static class PreviewSlot {
        int idx;
        List<String> rows;
        float x, y, angle;
        Matrix perspMatrix;
        long bornMs;
        String lineMode;
        int textColor, strokeColor, glowColor;
    }

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Random rng = new Random();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private LyricSettings settings;
    private Typeface currentTypeface = Typeface.DEFAULT_BOLD;
    private float textSizePx = 64f;

    private List<LyricLine> timeline = new ArrayList<>();
    private int currentLine = 0;
    private int logicalSentenceCount = 0;
    private String lastSpeakerTag = "";
    private boolean currentDuetSecondary = false;

    private String fullText = "";
    private List<String> wrappedLines = new ArrayList<>();
    private long[] charRevealTimesMs = null; // non-null when YRC word timing is active
    private int charIndex = 0;
    private int totalChars = 0;
    private String activeLineMode = "chinese";
    private int activeTextColor = Color.parseColor("#fffeef");
    private int activeStrokeColor = Color.parseColor("#d8a523");
    private int activeGlowColor = Color.parseColor("#d8a523");

    private float posX = 120f;
    private float posY = 300f;
    private float angle = 0f;
    private Matrix perspMatrix = new Matrix();

    private float[] shakeX = new float[0];
    private float[] shakeY = new float[0];

    private final List<FadingLine> fadingLines = new ArrayList<>();
    private final List<PreviewSlot> previewSlots = new ArrayList<>();

    private Long externalTimeMs = null;
    private long appliedExternalTimeMs = 0L;
    private long internalStartMs = 0L;
    private Long pausedAtMs = null;
    private boolean pauseRequested = false;
    private boolean hiddenOnPause = false;

    private long charIntervalMs = 50L;
    private long lastCharTickMs = 0L;
    private long lastShakeTickMs = 0L;
    private boolean running = false;
    private boolean charTimerActive = false;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!running && fadingLines.isEmpty() && previewSlots.isEmpty()) {
                return;
            }
            long now = SystemClock.uptimeMillis();
            boolean needDraw = false;

            if (running && !hiddenOnPause && !pauseRequested && !timeline.isEmpty()) {
                checkLyricTime();
            }

            if (!hiddenOnPause && totalChars > 0) {
                if (charRevealTimesMs != null && !pauseRequested) {
                    // Exact YRC millisecond word-timing reveal
                    long elapsed = getElapsedMs();
                    int targetChars = 0;
                    for (int i = 0; i < charRevealTimesMs.length; i++) {
                        if (charRevealTimesMs[i] <= elapsed) targetChars = i + 1;
                        else break;
                    }
                    if (targetChars < 1) targetChars = 1;
                    if (targetChars != charIndex) {
                        charIndex = Math.min(totalChars, targetChars);
                        needDraw = true;
                    }
                } else if (charTimerActive) {
                    if (now - lastCharTickMs >= charIntervalMs) {
                        lastCharTickMs = now;
                        if (charIndex < totalChars) {
                            charIndex++;
                            needDraw = true;
                        } else {
                            charTimerActive = false;
                            if (pauseRequested && pausedAtMs == null) {
                                pausedAtMs = SystemClock.uptimeMillis();
                            }
                        }
                    }
                }
            }

            if (!hiddenOnPause && charIndex > 0 && settings.shakeIntensity > 0) {
                if (now - lastShakeTickMs >= settings.shakeSpeedMs) {
                    lastShakeTickMs = now;
                    for (int i = 0; i < shakeX.length; i++) {
                        float tx = rng.nextInt(settings.shakeIntensity * 2 + 1) - settings.shakeIntensity;
                        float ty = rng.nextInt(settings.shakeIntensity * 2 + 1) - settings.shakeIntensity;
                        shakeX[i] += (tx - shakeX[i]) * 0.3f;
                        shakeY[i] += (ty - shakeY[i]) * 0.3f;
                    }
                    needDraw = true;
                }
            }

            if (!fadingLines.isEmpty()) {
                Iterator<FadingLine> it = fadingLines.iterator();
                while (it.hasNext()) {
                    if (!it.next().update(rng)) {
                        it.remove();
                    }
                }
                needDraw = true;
            }

            if (!previewSlots.isEmpty() && !hiddenOnPause) {
                for (PreviewSlot s : previewSlots) {
                    long ageMs = now - s.bornMs;
                    if (settings.previewKeepDim) {
                        if (ageMs < (long) (SLOT_FADE_IN_SEC * 1000)) needDraw = true;
                    } else {
                        int chars = 0;
                        for (String r : s.rows) chars += r.length();
                        if (ageMs < chars * SLOT_REVEAL_MS + 100) needDraw = true;
                    }
                }
            }

            if (needDraw) {
                invalidate();
            }
            if (running || !fadingLines.isEmpty() || !previewSlots.isEmpty()) {
                handler.postDelayed(this, FRAME_MS);
            }
        }
    };

    public LimbusLyricView(Context context) {
        super(context);
        fillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
        strokePaint.setStrokeJoin(Paint.Join.ROUND);
        glowPaint.setStyle(Paint.Style.STROKE);
        glowPaint.setStrokeCap(Paint.Cap.ROUND);
        glowPaint.setStrokeJoin(Paint.Join.ROUND);
        applySettings(LyricSettings.load(context));
    }

    public void applySettings(LyricSettings s) {
        this.settings = s;
        this.textSizePx = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, s.fontSizeSp, getResources().getDisplayMetrics());
        this.currentTypeface = resolveTypeface(getContext(), s.fontChoice);
        fillPaint.setTextSize(textSizePx);
        fillPaint.setTypeface(currentTypeface);
        strokePaint.setTextSize(textSizePx);
        strokePaint.setTypeface(currentTypeface);
        glowPaint.setTextSize(textSizePx);
        glowPaint.setTypeface(currentTypeface);
        int[] pal = s.resolveLinePalette(fullText, currentDuetSecondary);
        activeTextColor = pal[0];
        activeStrokeColor = pal[1];
        activeGlowColor = pal[2];
        enforceLingerLimit();
        invalidate();
    }

    private static Typeface resolveTypeface(Context ctx, String choice) {
        try {
            if (LyricSettings.FONT_MIKODACS.equals(choice)) {
                if (cachedMikodacs == null) {
                    cachedMikodacs = Typeface.createFromAsset(ctx.getAssets(), "fonts/Mikodacs-1.otf");
                }
                return cachedMikodacs;
            } else if (LyricSettings.FONT_SOURCE_HAN.equals(choice)) {
                if (cachedSourceHan == null) {
                    cachedSourceHan = Typeface.createFromAsset(ctx.getAssets(), "fonts/SourceHanSansSC-Bold-2.otf");
                }
                return cachedSourceHan;
            }
        } catch (Throwable ignored) {
        }
        return Typeface.DEFAULT_BOLD;
    }

    public void setTimeline(List<LyricLine> lines, boolean useExternalClock) {
        stopLyric();
        if (lines == null || lines.isEmpty()) return;
        this.timeline = new ArrayList<>(lines);
        this.currentLine = 0;
        this.logicalSentenceCount = 0;
        this.lastSpeakerTag = "";
        this.currentDuetSecondary = false;
        this.externalTimeMs = useExternalClock ? 0L : null;
        this.appliedExternalTimeMs = 0L;
        this.internalStartMs = SystemClock.uptimeMillis();
        this.hiddenOnPause = false;
        this.pauseRequested = false;
        this.pausedAtMs = null;
        this.running = true;
        startLoop();
        invalidate();
    }

    public void showSampleText(String sample) {
        stopLyric();
        this.fullText = sample;
        this.activeLineMode = resolveLineMode(sample);
        int[] pal = settings.resolveLinePalette(sample, false);
        this.activeTextColor = pal[0];
        this.activeStrokeColor = pal[1];
        this.activeGlowColor = pal[2];
        this.wrappedLines = wrapText(sample, getMaxTextWidth());
        this.charRevealTimesMs = null;
        initCharShakes();
        placeRandomly();
        this.charIndex = 0;
        this.charIntervalMs = 55L;
        this.charTimerActive = true;
        this.lastCharTickMs = SystemClock.uptimeMillis();
        this.running = true;
        startLoop();
        invalidate();
    }

    public void setExternalTime(long ms) {
        if (timeline.isEmpty()) return;
        boolean rewound = ms < appliedExternalTimeMs - 500L;
        if (rewound) {
            fadingLines.clear();
            externalTimeMs = ms;
            seekTo(ms - settings.lyricOffsetMs);
            appliedExternalTimeMs = ms;
            if (!running && !hiddenOnPause) {
                running = true;
                startLoop();
            }
            return;
        }
        externalTimeMs = ms;
        if (running && !hiddenOnPause && !pauseRequested) {
            checkLyricTime();
        }
    }

    public void switchToInternalClock(long startPosMs) {
        externalTimeMs = null;
        internalStartMs = SystemClock.uptimeMillis() - Math.max(0L, startPosMs);
        if (pausedAtMs != null) {
            pausedAtMs = SystemClock.uptimeMillis();
        }
    }

    public void setLyricOffsetMs(int offsetMs) {
        settings.lyricOffsetMs = offsetMs;
        if (!timeline.isEmpty() && running) {
            long elapsed = getElapsedMs();
            seekTo(elapsed);
            if (externalTimeMs != null) {
                appliedExternalTimeMs = externalTimeMs;
            }
        }
    }

    public void seekInternalMs(long ms) {
        internalStartMs = SystemClock.uptimeMillis() - Math.max(0L, ms);
        if (pausedAtMs != null) {
            pausedAtMs = SystemClock.uptimeMillis();
        }
        if (!timeline.isEmpty()) {
            fadingLines.clear();
            seekTo(ms - settings.lyricOffsetMs);
        }
    }

    public long getCurrentInternalMs() {
        if (externalTimeMs != null) return externalTimeMs;
        long base = pausedAtMs != null ? pausedAtMs : SystemClock.uptimeMillis();
        return Math.max(0L, base - internalStartMs);
    }

    public boolean isPaused() {
        return pauseRequested;
    }

    public void pauseLyric() {
        if (timeline.isEmpty() && fullText.isEmpty()) return;
        pauseRequested = true;
        if (settings.hideOnPause) {
            hiddenOnPause = true;
            charTimerActive = false;
            if (pausedAtMs == null) pausedAtMs = SystemClock.uptimeMillis();
            invalidate();
        } else {
            if (pausedAtMs == null && (!charTimerActive || fullText.isEmpty())) {
                pausedAtMs = SystemClock.uptimeMillis();
            }
        }
    }

    public void resumeLyric() {
        if (pausedAtMs != null) {
            internalStartMs += (SystemClock.uptimeMillis() - pausedAtMs);
            pausedAtMs = null;
        }
        pauseRequested = false;
        hiddenOnPause = false;
        if (!timeline.isEmpty() || !fullText.isEmpty()) {
            running = true;
            if (charRevealTimesMs == null && charIndex < totalChars) charTimerActive = true;
            startLoop();
        }
        invalidate();
    }

    public void stopLyric() {
        running = false;
        charTimerActive = false;
        handler.removeCallbacks(tickRunnable);
        timeline.clear();
        currentLine = 0;
        fullText = "";
        wrappedLines.clear();
        charRevealTimesMs = null;
        fadingLines.clear();
        previewSlots.clear();
        charIndex = 0;
        totalChars = 0;
        externalTimeMs = null;
        appliedExternalTimeMs = 0L;
        pausedAtMs = null;
        pauseRequested = false;
        hiddenOnPause = false;
        invalidate();
    }

    private void startLoop() {
        handler.removeCallbacks(tickRunnable);
        handler.post(tickRunnable);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        handler.removeCallbacks(tickRunnable);
    }

    private long getElapsedMs() {
        if (externalTimeMs != null) {
            return externalTimeMs - settings.lyricOffsetMs;
        }
        return SystemClock.uptimeMillis() - internalStartMs - settings.lyricOffsetMs;
    }

    private void checkLyricTime() {
        long elapsed = getElapsedMs();
        if (currentLine < timeline.size() && timeline.get(currentLine).timeMs <= elapsed) {
            int target = findLineIndex(elapsed);
            if (target > currentLine) {
                pushCurrentToFading(true);
                activateLine(target);
                currentLine = advancePastPair(target);
            } else {
                while (currentLine < timeline.size() && timeline.get(currentLine).timeMs <= elapsed) {
                    pushCurrentToFading(false);
                    activateLine(currentLine);
                    currentLine = advancePastPair(currentLine);
                }
            }
            if (externalTimeMs != null) {
                appliedExternalTimeMs = externalTimeMs;
            }
            invalidate();
        }
        if (currentLine >= timeline.size() && externalTimeMs != null) {
            appliedExternalTimeMs = externalTimeMs;
        }
    }

    private void seekTo(long elapsed) {
        fadingLines.clear();
        previewSlots.clear();
        fullText = "";
        wrappedLines.clear();
        charRevealTimesMs = null;
        charIndex = 0;
        totalChars = 0;
        if (timeline.isEmpty() || elapsed < timeline.get(0).timeMs) {
            currentLine = 0;
            invalidate();
            return;
        }
        int target = findLineIndex(elapsed);
        activateLine(target);
        currentLine = advancePastPair(target);
        invalidate();
    }

    private int findLineIndex(long elapsed) {
        int target = 0;
        for (int i = 0; i < timeline.size(); i++) {
            if (timeline.get(i).timeMs <= elapsed) target = i;
            else break;
        }
        return target;
    }

    private boolean isPairedLine(int idx) {
        return idx > 0 && timeline.get(idx).timeMs == timeline.get(idx - 1).timeMs;
    }

    private int advancePastPair(int idx) {
        while (idx + 1 < timeline.size() && timeline.get(idx + 1).timeMs == timeline.get(idx).timeMs) {
            idx++;
        }
        return idx + 1;
    }

    private String lineTextAt(int idx) {
        if (isPairedLine(idx)) idx--;
        String text = timeline.get(idx).text;
        if (idx + 1 < timeline.size() && timeline.get(idx + 1).timeMs == timeline.get(idx).timeMs) {
            text = text + "\n" + timeline.get(idx + 1).text;
        }
        return text;
    }

    private boolean resolveDuetSecondary(String lineText, int sentenceIndex) {
        if (LyricSettings.DUET_OFF.equals(settings.duetMode)) return false;
        if (LyricSettings.DUET_ALTERNATE.equals(settings.duetMode)) {
            return (sentenceIndex % 2) == 1;
        }
        // DUET_AUTO: detect parenthesized backing vocals or speaker prefix switches
        String firstLine = lineText.contains("\n") ? lineText.substring(0, lineText.indexOf('\n')).trim() : lineText.trim();
        if ((firstLine.startsWith("(") && firstLine.endsWith(")"))
                || (firstLine.startsWith("（") && firstLine.endsWith("）"))
                || firstLine.startsWith("「") || firstLine.startsWith("『")) {
            return true;
        }
        Matcher m = SPEAKER_PREFIX.matcher(firstLine);
        if (m.find()) {
            String tag = m.group(1);
            if (!tag.equals(lastSpeakerTag)) {
                if (!lastSpeakerTag.isEmpty()) {
                    currentDuetSecondary = !currentDuetSecondary;
                }
                lastSpeakerTag = tag;
            }
            return currentDuetSecondary;
        }
        return false;
    }

    private void pushCurrentToFading(boolean clearOlder) {
        if (fullText.isEmpty() || charIndex <= 0 || wrappedLines.isEmpty()) return;
        FadingLine fl = new FadingLine(
                wrappedLines, textSizePx, currentTypeface,
                posX, posY, angle,
                activeTextColor, activeStrokeColor, settings.strokeWidth,
                activeLineMode, settings.spacingPx, settings.shakeIntensity,
                settings.fadeSpeed, settings.riseSpeed,
                settings.glowEnabled, activeGlowColor, settings.glowSize, settings.glowAlpha,
                perspMatrix
        );
        if (clearOlder) {
            fadingLines.clear();
            fl.lingering = false;
        } else {
            fl.lingering = settings.lingerCount > 0;
        }
        fadingLines.add(fl);
        enforceLingerLimit();
    }

    private void enforceLingerLimit() {
        int maxLinger = Math.max(0, settings.lingerCount);
        int activeLinger = 0;
        for (FadingLine f : fadingLines) {
            if (f.lingering) activeLinger++;
        }
        if (activeLinger <= maxLinger) return;
        int toRelease = activeLinger - maxLinger;
        for (FadingLine f : fadingLines) {
            if (toRelease <= 0) break;
            if (f.lingering) {
                f.release();
                toRelease--;
            }
        }
    }

    private void activateLine(int idx) {
        if (isPairedLine(idx)) idx--;
        logicalSentenceCount++;
        LyricLine primary = timeline.get(idx);
        String lineText = lineTextAt(idx);
        activeLineMode = resolveLineMode(lineText);
        fullText = lineText;
        charIndex = 0;

        boolean useDuet = resolveDuetSecondary(lineText, logicalSentenceCount);
        int[] pal = settings.resolveLinePalette(lineText, useDuet);
        activeTextColor = pal[0];
        activeStrokeColor = pal[1];
        activeGlowColor = pal[2];

        PreviewSlot hit = null;
        Iterator<PreviewSlot> it = previewSlots.iterator();
        while (it.hasNext()) {
            PreviewSlot s = it.next();
            if (s.idx == idx) {
                hit = s;
                it.remove();
            } else if (s.idx < idx) {
                it.remove();
            }
        }

        if (hit != null) {
            wrappedLines = hit.rows;
            posX = hit.x;
            posY = hit.y;
            angle = hit.angle;
            perspMatrix = computePerspective(posX, posY);
            initCharShakes();
            if (!settings.previewKeepDim) {
                charIndex = totalChars;
            }
        } else {
            wrappedLines = wrapText(lineText, getMaxTextWidth());
            initCharShakes();
            placeRandomly();
        }

        ensurePreviewSlots(idx);

        // Build exact YRC word-timing schedule if available
        if (primary.hasWordTiming() && charIndex < totalChars) {
            charRevealTimesMs = buildYrcRevealSchedule(primary, wrappedLines);
            charTimerActive = false;
        } else {
            charRevealTimesMs = null;
            int nextIdx = advancePastPair(idx);
            long speed = 50L;
            if (nextIdx < timeline.size() && totalChars > 0) {
                long interval = timeline.get(nextIdx).timeMs - primary.timeMs;
                if (interval > settings.maxIntervalMs) {
                    speed = Math.max(25L, settings.maxDurationMs / totalChars);
                } else {
                    long usable = Math.max(300L, interval - settings.marginTimeMs);
                    speed = Math.max(25L, Math.min(120L, usable / totalChars));
                }
            }
            charIntervalMs = speed;
            lastCharTickMs = SystemClock.uptimeMillis();
            charTimerActive = charIndex < totalChars;
        }
    }

    /**
     * Maps each displayed character across wrappedLines to its exact millisecond reveal time
     * from NetEase YRC WordTiming tokens.
     */
    private long[] buildYrcRevealSchedule(LyricLine primary, List<String> rows) {
        List<Long> origTimes = new ArrayList<>();
        long minStart = primary.timeMs;
        long maxEnd = primary.timeMs + 1000L;
        for (LyricLine.WordTiming wt : primary.words) {
            int len = wt.text.length();
            if (len == 0) continue;
            maxEnd = Math.max(maxEnd, wt.startMs + wt.durationMs);
            for (int i = 0; i < len; i++) {
                long t = wt.startMs + (wt.durationMs * i) / len;
                origTimes.add(t);
            }
        }
        int total = 0;
        for (String r : rows) total += r.length();
        long[] schedule = new long[total];
        int origCount = origTimes.size();
        int transChars = Math.max(0, total - origCount);
        long totalSpan = Math.max(300L, maxEnd - minStart);

        for (int i = 0; i < total; i++) {
            if (i < origCount) {
                schedule[i] = origTimes.get(i);
            } else {
                // Paired translation line reveals proportionally across the same line duration
                int ti = i - origCount;
                schedule[i] = minStart + (totalSpan * ti) / Math.max(1, transChars);
            }
        }
        return schedule;
    }

    private void ensurePreviewSlots(int currentIdx) {
        if (settings.previewCount <= 0 || timeline.isEmpty()) {
            previewSlots.clear();
            return;
        }
        List<Integer> wantList = new ArrayList<>();
        int cursor = advancePastPair(currentIdx);
        while (wantList.size() < settings.previewCount && cursor < timeline.size()) {
            wantList.add(cursor);
            cursor = advancePastPair(cursor);
        }
        Set<Integer> wantSet = new HashSet<>(wantList);
        previewSlots.removeIf(s -> !wantSet.contains(s.idx));
        Set<Integer> existing = new HashSet<>();
        for (PreviewSlot s : previewSlots) existing.add(s.idx);
        int offset = 1;
        for (int idx : wantList) {
            if (!existing.contains(idx)) {
                spawnPreviewSlot(idx, logicalSentenceCount + offset);
            }
            offset++;
        }
    }

    private void spawnPreviewSlot(int idx, int futureSentenceIdx) {
        String text = lineTextAt(idx);
        List<String> rows = wrapText(text, getMaxTextWidth());
        if (rows.isEmpty()) return;
        float[] placed = findPlacement(rows, true);
        PreviewSlot slot = new PreviewSlot();
        slot.idx = idx;
        slot.rows = rows;
        slot.x = placed[0];
        slot.y = placed[1];
        slot.angle = placed[2];
        slot.perspMatrix = computePerspective(slot.x, slot.y);
        slot.bornMs = SystemClock.uptimeMillis();
        slot.lineMode = resolveLineMode(text);
        boolean duet = LyricSettings.DUET_ALTERNATE.equals(settings.duetMode) && (futureSentenceIdx % 2 == 1);
        int[] pal = settings.resolveLinePalette(text, duet);
        slot.textColor = pal[0];
        slot.strokeColor = pal[1];
        slot.glowColor = pal[2];
        previewSlots.add(slot);
    }

    private void initCharShakes() {
        int sum = 0;
        for (String l : wrappedLines) sum += l.length();
        totalChars = sum;
        shakeX = new float[sum];
        shakeY = new float[sum];
    }

    private String resolveLineMode(String text) {
        if (!LyricSettings.MODE_AUTO.equals(settings.renderMode)) {
            return settings.renderMode;
        }
        boolean hasCjk = false;
        boolean hasLatin = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if ((c >= 0x2E80 && c <= 0x9FFF) || (c >= 0xAC00 && c <= 0xD7AF) || (c >= 0xF900 && c <= 0xFAFF)) {
                hasCjk = true;
            } else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                hasLatin = true;
            }
        }
        if (hasCjk) return LyricSettings.MODE_CHINESE;
        return hasLatin ? LyricSettings.MODE_ENGLISH : LyricSettings.MODE_CHINESE;
    }

    private float measureLineWidth(String s) {
        if (s == null || s.isEmpty()) return 0f;
        float total = 0f;
        for (int i = 0; i < s.length(); i++) {
            total += fillPaint.measureText(s, i, i + 1);
        }
        return total + Math.max(0, s.length() - 1) * settings.spacingPx;
    }

    private float getMaxTextWidth() {
        int sw = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        return Math.max(200f, sw * 0.76f);
    }

    private List<String> wrapText(String text, float maxWidth) {
        List<String> result = new ArrayList<>();
        if (text == null || text.isEmpty()) return result;
        if (text.contains("\n")) {
            for (String part : text.split("\\n")) {
                result.addAll(wrapText(part, maxWidth));
            }
            return result;
        }
        if (measureLineWidth(text) <= maxWidth) {
            result.add(text);
            return result;
        }
        boolean hasSpaces = text.trim().contains(" ");
        if (hasSpaces) {
            String[] words = text.split(" ");
            StringBuilder cur = new StringBuilder();
            for (String word : words) {
                String cand = cur.length() == 0 ? word : cur + " " + word;
                if (measureLineWidth(cand) <= maxWidth) {
                    cur.setLength(0);
                    cur.append(cand);
                } else {
                    if (cur.length() > 0) result.add(cur.toString());
                    cur.setLength(0);
                    if (measureLineWidth(word) > maxWidth) {
                        for (int i = 0; i < word.length(); i++) {
                            char c = word.charAt(i);
                            if (measureLineWidth(cur.toString() + c) > maxWidth && cur.length() > 0) {
                                result.add(cur.toString());
                                cur.setLength(0);
                            }
                            cur.append(c);
                        }
                    } else {
                        cur.append(word);
                    }
                }
            }
            if (cur.length() > 0) result.add(cur.toString());
        } else {
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (measureLineWidth(cur.toString() + c) > maxWidth && cur.length() > 0) {
                    result.add(cur.toString());
                    cur.setLength(0);
                }
                cur.append(c);
            }
            if (cur.length() > 0) result.add(cur.toString());
        }
        return result;
    }

    private void placeRandomly() {
        float[] placed = findPlacement(wrappedLines, false);
        posX = placed[0];
        posY = placed[1];
        angle = placed[2];
        perspMatrix = computePerspective(posX, posY);
    }

    private float[] findPlacement(List<String> rows, boolean includeCurrentInCollision) {
        int sw = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        int sh = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        Paint.FontMetrics fm = fillPaint.getFontMetrics();
        float th = fm.descent - fm.ascent;
        float lineSpacing = th * 0.3f;
        float textW = 0f;
        for (String r : rows) textW = Math.max(textW, measureLineWidth(r));
        float textH = rows.size() * th + Math.max(0, rows.size() - 1) * lineSpacing;

        float margin = Math.max(36f, Math.min(sw, sh) * 0.04f);
        int span = Math.max(1, settings.angleMax - settings.angleMin + 1);
        float chosenAngle = settings.angleMin + rng.nextInt(span);

        float[] angleCandidates = new float[]{chosenAngle, 0f, 3f, -3f, 6f, -6f};
        List<RectF> occupied = collectOccupiedRects(includeCurrentInCollision);

        float fallbackX = margin, fallbackY = margin + th, fallbackA = chosenAngle;
        for (float ang : angleCandidates) {
            double rad = Math.toRadians(ang);
            float rotW = (float) (textW * Math.abs(Math.cos(rad)) + textH * Math.abs(Math.sin(rad)));
            float rotH = (float) (textW * Math.abs(Math.sin(rad)) + textH * Math.abs(Math.cos(rad)));

            float xMin = Math.max(margin, sw * settings.posXMin / 100f);
            float xMax = Math.min(sw * settings.posXMax / 100f, sw - rotW - margin);
            if (xMax <= xMin) {
                xMin = margin;
                xMax = Math.max(xMin + 1f, sw - rotW - margin);
            }
            float yMin = Math.max(margin + th, sh * settings.posYMin / 100f + th);
            float yMax = Math.min(sh * settings.posYMax / 100f, sh - rotH - margin);
            if (yMax <= yMin) {
                yMin = margin + th;
                yMax = Math.max(yMin + 1f, sh - rotH - margin);
            }

            for (int tries = 0; tries < 25; tries++) {
                float cx = xMin + rng.nextFloat() * Math.max(1f, xMax - xMin);
                float cy = yMin + rng.nextFloat() * Math.max(1f, yMax - yMin);
                if (tries == 0 && ang == chosenAngle) {
                    fallbackX = cx;
                    fallbackY = cy;
                    fallbackA = ang;
                }
                RectF cand = new RectF(cx - 12f, cy - th - 12f, cx + rotW + 12f, cy - th + rotH + 12f);
                boolean hit = false;
                for (RectF occ : occupied) {
                    if (RectF.intersects(cand, occ)) {
                        hit = true;
                        break;
                    }
                }
                if (!hit) {
                    return new float[]{cx, cy, ang};
                }
            }
        }
        return new float[]{fallbackX, fallbackY, fallbackA};
    }

    private List<RectF> collectOccupiedRects(boolean includeCurrent) {
        List<RectF> list = new ArrayList<>();
        Paint.FontMetrics fm = fillPaint.getFontMetrics();
        float th = fm.descent - fm.ascent;
        if (includeCurrent && !wrappedLines.isEmpty() && !fullText.isEmpty()) {
            list.add(approxRect(posX, posY, wrappedLines, angle, th));
        }
        for (PreviewSlot s : previewSlots) {
            list.add(approxRect(s.x, s.y, s.rows, s.angle, th));
        }
        for (FadingLine f : fadingLines) {
            list.add(approxRect(f.x, f.y, f.lines, f.angle, th));
        }
        return list;
    }

    private RectF approxRect(float x, float y, List<String> rows, float ang, float th) {
        float w = 0f;
        for (String r : rows) w = Math.max(w, measureLineWidth(r));
        float h = rows.size() * th * 1.3f;
        double rad = Math.toRadians(ang);
        float rotW = (float) (w * Math.abs(Math.cos(rad)) + h * Math.abs(Math.sin(rad)));
        float rotH = (float) (w * Math.abs(Math.sin(rad)) + h * Math.abs(Math.cos(rad)));
        return new RectF(x - 10f, y - th - 10f, x + rotW + 10f, y - th + rotH + 10f);
    }

    private Matrix computePerspective(float x, float y) {
        Matrix m = new Matrix();
        if (!settings.perspectiveEnabled) return m;
        int sw = getWidth() > 0 ? getWidth() : getResources().getDisplayMetrics().widthPixels;
        int sh = getHeight() > 0 ? getHeight() : getResources().getDisplayMetrics().heightPixels;
        float relX = (x - sw / 2f) / Math.max(1f, sw / 2f);
        float relY = (y - sh / 2f) / Math.max(1f, sh / 2f);
        float perspX = 0.00004f * relX;
        float perspY = 0.00018f * relY;
        float scaleX = 1.0f + 0.03f * Math.max(0f, relX);
        m.setValues(new float[]{
                scaleX, 0f, 0f,
                0f, 1f, 0f,
                perspX, perspY, 1f
        });
        return m;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (hiddenOnPause) return;
        float globalOpacity = Math.max(0f, Math.min(1f, settings.opacityPercent / 100f));
        if (globalOpacity <= 0f) return;

        for (FadingLine f : fadingLines) {
            f.draw(canvas, fillPaint, strokePaint, glowPaint, globalOpacity);
        }

        drawPreviewSlots(canvas, globalOpacity);

        if (charIndex <= 0 || wrappedLines.isEmpty()) return;

        fillPaint.setTextSize(textSizePx);
        fillPaint.setTypeface(currentTypeface);
        strokePaint.setTextSize(textSizePx);
        strokePaint.setTypeface(currentTypeface);
        glowPaint.setTextSize(textSizePx);
        glowPaint.setTypeface(currentTypeface);

        Paint.FontMetrics fm = fillPaint.getFontMetrics();
        float th = fm.descent - fm.ascent;
        float lineSpacing = th * 0.3f;
        double rad = Math.toRadians(angle);
        float cosA = (float) Math.cos(rad);
        float sinA = (float) Math.sin(rad);

        int effAlpha = Math.round(255 * globalOpacity);
        int textC = withAlpha(activeTextColor, effAlpha);
        int strokeC = withAlpha(activeStrokeColor, effAlpha);
        int glowC = withAlpha(activeGlowColor, Math.round(settings.glowAlpha * globalOpacity));

        canvas.save();
        if (settings.perspectiveEnabled && perspMatrix != null && !perspMatrix.isIdentity()) {
            canvas.concat(perspMatrix);
        }
        canvas.translate(posX, posY);

        int remaining = charIndex;
        int sIdx = 0;
        for (int li = 0; li < wrappedLines.size(); li++) {
            if (remaining <= 0) break;
            String lineText = wrappedLines.get(li);
            int showCount = Math.min(remaining, lineText.length());
            remaining -= showCount;
            float lineY = li * (th + lineSpacing);
            float cursor = 0f;

            for (int ci = 0; ci < showCount; ci++) {
                String ch = String.valueOf(lineText.charAt(ci));
                float sx = sIdx < shakeX.length ? shakeX[sIdx] : 0f;
                float sy = sIdx < shakeY.length ? shakeY[sIdx] : 0f;
                sIdx++;

                float cw = fillPaint.measureText(ch);
                float ox = cursor * cosA + sx;
                float oy = cursor * sinA + lineY + sy;

                if (settings.glowEnabled) {
                    glowPaint.setColor(glowC);
                    glowPaint.setStrokeWidth(settings.glowSize);
                    canvas.drawText(ch, ox, oy, glowPaint);
                }

                if (LyricSettings.MODE_CHINESE.equals(activeLineMode)) {
                    fillPaint.setColor(strokeC);
                    canvas.drawText(ch, ox + 3f, oy + 3f, fillPaint);
                    fillPaint.setColor(textC);
                    canvas.drawText(ch, ox, oy, fillPaint);
                } else {
                    strokePaint.setColor(strokeC);
                    strokePaint.setStrokeWidth(settings.strokeWidth * 2f);
                    canvas.drawText(ch, ox, oy, strokePaint);
                    fillPaint.setColor(textC);
                    canvas.drawText(ch, ox, oy, fillPaint);
                }
                cursor += cw + settings.spacingPx;
            }
            sIdx += (lineText.length() - showCount);
        }
        canvas.restore();
    }

    private void drawPreviewSlots(Canvas canvas, float globalOpacity) {
        if (previewSlots.isEmpty()) return;
        long now = SystemClock.uptimeMillis();
        Paint.FontMetrics fm = fillPaint.getFontMetrics();
        float th = fm.descent - fm.ascent;
        float lineSpacing = th * 0.3f;

        for (PreviewSlot slot : previewSlots) {
            float alphaFactor;
            int revealLimit;
            if (settings.previewKeepDim) {
                float fadeIn = Math.max(0f, Math.min(1f, (now - slot.bornMs) / (SLOT_FADE_IN_SEC * 1000f)));
                alphaFactor = 0.35f * fadeIn * globalOpacity;
                revealLimit = Integer.MAX_VALUE;
            } else {
                alphaFactor = globalOpacity;
                revealLimit = (int) ((now - slot.bornMs) / SLOT_REVEAL_MS);
                if (revealLimit <= 0) continue;
            }
            int effAlpha = Math.round(255 * alphaFactor);
            if (effAlpha <= 0) continue;

            canvas.save();
            if (settings.perspectiveEnabled && slot.perspMatrix != null && !slot.perspMatrix.isIdentity()) {
                canvas.concat(slot.perspMatrix);
            }
            canvas.translate(slot.x, slot.y);
            double rad = Math.toRadians(slot.angle);
            float cosA = (float) Math.cos(rad);
            float sinA = (float) Math.sin(rad);

            int textC = withAlpha(slot.textColor, effAlpha);
            int strokeC = withAlpha(slot.strokeColor, effAlpha);

            int rem = revealLimit;
            for (int li = 0; li < slot.rows.size(); li++) {
                if (rem <= 0) break;
                String row = slot.rows.get(li);
                int count = Math.min(rem, row.length());
                rem -= count;
                float lineY = li * (th + lineSpacing);
                float cursor = 0f;
                for (int ci = 0; ci < count; ci++) {
                    String ch = String.valueOf(row.charAt(ci));
                    float cw = fillPaint.measureText(ch);
                    float ox = cursor * cosA;
                    float oy = cursor * sinA + lineY;
                    if (LyricSettings.MODE_CHINESE.equals(slot.lineMode)) {
                        fillPaint.setColor(strokeC);
                        canvas.drawText(ch, ox + 3f, oy + 3f, fillPaint);
                        fillPaint.setColor(textC);
                        canvas.drawText(ch, ox, oy, fillPaint);
                    } else {
                        strokePaint.setColor(strokeC);
                        strokePaint.setStrokeWidth(settings.strokeWidth * 2f);
                        canvas.drawText(ch, ox, oy, strokePaint);
                        fillPaint.setColor(textC);
                        canvas.drawText(ch, ox, oy, fillPaint);
                    }
                    cursor += cw + settings.spacingPx;
                }
            }
            canvas.restore();
        }
    }

    private static int withAlpha(int color, int alpha) {
        int a = Math.max(0, Math.min(255, alpha));
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color));
    }
}
