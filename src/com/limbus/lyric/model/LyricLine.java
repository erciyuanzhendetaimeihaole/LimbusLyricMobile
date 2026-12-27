package com.limbus.lyric.model;

import java.util.Collections;
import java.util.List;

public class LyricLine {
    public static class WordTiming {
        public final long startMs;
        public final long durationMs;
        public final String text;

        public WordTiming(long startMs, long durationMs, String text) {
            this.startMs = startMs;
            this.durationMs = Math.max(1L, durationMs);
            this.text = text == null ? "" : text;
        }
    }

    public final long timeMs;
    public final String text;
    public final List<WordTiming> words;

    public LyricLine(long timeMs, String text) {
        this(timeMs, text, null);
    }

    public LyricLine(long timeMs, String text, List<WordTiming> words) {
        this.timeMs = timeMs;
        this.text = text == null ? "" : text;
        this.words = (words == null || words.isEmpty())
                ? Collections.emptyList()
                : Collections.unmodifiableList(words);
    }

    public boolean hasWordTiming() {
        return !words.isEmpty();
    }
}
