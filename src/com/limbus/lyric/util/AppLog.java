package com.limbus.lyric.util;

import android.util.Log;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

public class AppLog {
    private static final String TAG = "LimbusLyric";
    private static final int MAX_LINES = 200;
    private static final ArrayDeque<String> BUFFER = new ArrayDeque<>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.US);

    public static synchronized void i(String msg) {
        Log.i(TAG, msg);
        append("I", msg);
    }

    public static synchronized void w(String msg) {
        Log.w(TAG, msg);
        append("W", msg);
    }

    public static synchronized void e(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        append("E", msg + (t != null ? " | " + t.getClass().getSimpleName() + ": " + t.getMessage() : ""));
    }

    private static void append(String level, String msg) {
        String line = FMT.format(new Date()) + " [" + level + "] " + msg;
        if (BUFFER.size() >= MAX_LINES) {
            BUFFER.removeFirst();
        }
        BUFFER.addLast(line);
    }

    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (String s : BUFFER) {
            sb.append(s).append('\n');
        }
        return sb.toString();
    }

    public static synchronized void clear() {
        BUFFER.clear();
    }
}
