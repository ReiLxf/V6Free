package com.ustb.v6free;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 简单但完整的事件日志：同时写文件与 Logcat，方便故障后复盘。 */
public final class AppLog {
    private static final String TAG = "USTB-V6";
    private static final int MAX_BYTES = 1 << 20; // 1 MiB 内轮转一次
    private static final Object LOCK = new Object();
    private static File logFile;

    private AppLog() {}

    public static void init(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "logs");
        if (!dir.exists() && !dir.mkdirs()) {
            Log.w(TAG, "mkdir logs failed");
        }
        logFile = new File(dir, "v6free.log");
    }

    public static File file() {
        return logFile;
    }

    public static void i(String msg) {
        write("INFO", msg);
    }

    public static void w(String msg) {
        write("WARN", msg);
    }

    public static void e(String msg, Throwable t) {
        String extra = t == null ? "" : "\n" + Log.getStackTraceString(t);
        write("ERROR", msg + extra);
    }

    public static void e(String msg) {
        write("ERROR", msg);
    }

    private static void write(String level, String msg) {
        if (logFile == null) {
            Log.d(TAG, msg);
            return;
        }
        String line = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
                .format(new Date()) + " [" + level + "] " + msg;
        Log.d(TAG, line);
        synchronized (LOCK) {
            try {
                if (logFile.length() > MAX_BYTES) {
                    File old = new File(logFile.getParentFile(), "v6free.old.log");
                    boolean ignored = logFile.renameTo(old);
                    if (!ignored) {
                        logFile.delete();
                    }
                }
                try (BufferedWriter w = new BufferedWriter(new OutputStreamWriter(
                        new FileOutputStream(logFile, true), StandardCharsets.UTF_8))) {
                    w.write(line);
                    w.newLine();
                }
            } catch (IOException ex) {
                Log.e(TAG, "log write failed", ex);
            }
        }
    }

    public static List<String> tail(int maxLines) {
        synchronized (LOCK) {
            File f = logFile;
            if (f == null || !f.exists()) {
                return Collections.emptyList();
            }
            List<String> lines = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(
                    new java.io.InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
                String s;
                while ((s = r.readLine()) != null) {
                    lines.add(s);
                    if (lines.size() > maxLines * 4) {
                        lines.remove(0);
                    }
                }
            } catch (IOException ignored) {
            }
            if (lines.size() > maxLines) {
                return new ArrayList<>(lines.subList(lines.size() - maxLines, lines.size()));
            }
            return lines;
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            if (logFile != null) {
                logFile.delete();
            }
        }
    }
}
