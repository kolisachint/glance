package io.glance.tv;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Safety net for the :home process (home screen and screensaver): each crash is recorded, and on the 3rd within 5 min
 * the home screen goes back to the TV's original one (requested from the main process) and the app leaves a notice.
 * Files: files/home-crashes.txt (the count) and files/home-last-crash.txt (the last crash, for the safe screen and
 * `adb shell content call --uri content://io.glance.tv.recovery --method last_crash`).
 */
final class Watchdog {
    private Watchdog() {}

    private static final long WINDOW = 5 * 60_000L;
    private static final int LIMIT = 3;
    private static final int MAX_CHARS = 8000;   // the last-crash file
    private static final int MAX_FRAMES = 40;
    private static boolean installed;

    static synchronized void install(Context c) {
        if (installed) return;
        installed = true;
        final Context app = c.getApplicationContext();
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try {
                saveLastCrash(app, thread, error, System.currentTimeMillis());
            } catch (Throwable ignored) {
            }
            try {
                if (record(app, System.currentTimeMillis()) >= LIMIT) HomeMode.requestRevertHome(app);
            } catch (Throwable ignored) {
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }

    /** Our home screen crashed too often just now: don't retry (avoids a crash loop while the original comes back). */
    static boolean crashedTooOften(Context c) {
        return recent(c, System.currentTimeMillis()).size() >= LIMIT;
    }

    /**
     * Starts the count over: after Glance mode is turned back on, or from the safe screen's "Try Glance again". Only the
     * count is deleted; the last crash stays (lastCrash).
     */
    static void clear(Context c) {
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    /** The last crash in full (time, thread, exception and stack, causes too), or null when none was recorded. Never throws. */
    static String lastCrash(Context c) {
        try {
            File f = lastCrashFile(c);
            return f.exists() ? readText(f) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** The first line of lastCrash: the exception, its message and the first frame of ours, or null. Never throws. */
    static String lastCrashSummary(Context c) {
        try {
            String text = lastCrash(c);
            if (text == null || text.isEmpty()) return null;
            int end = text.indexOf('\n');
            return end < 0 ? text : text.substring(0, end);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void saveLastCrash(Context c, Thread thread, Throwable error, long now) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append(summary(error)).append('\n');
        sb.append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date(now)))
                .append(", thread ").append(thread == null ? "?" : thread.getName()).append('\n');
        int frames = 0;
        Throwable t = error;
        for (int depth = 0; t != null && depth < 8; depth++) {
            sb.append(depth == 0 ? "" : "Caused by: ").append(t).append('\n');
            for (StackTraceElement e : t.getStackTrace()) {
                if (frames++ >= MAX_FRAMES) break;
                sb.append("\tat ").append(e).append('\n');
            }
            if (frames >= MAX_FRAMES) break;
            t = t.getCause();
        }
        String text = sb.length() > MAX_CHARS ? sb.substring(0, MAX_CHARS) + "\n..." : sb.toString();
        try (FileOutputStream out = new FileOutputStream(lastCrashFile(c))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    /** One line: the exception, its message, and the first frame of ours (io.glance.tv) in it or its causes. */
    private static String summary(Throwable error) {
        StringBuilder sb = new StringBuilder(error.getClass().getName());
        String message = error.getMessage();
        if (message != null) sb.append(": ").append(message.replace('\n', ' '));
        Throwable t = error;
        for (int depth = 0; t != null && depth < 8; depth++) {
            for (StackTraceElement e : t.getStackTrace()) {
                if (e.getClassName().startsWith("io.glance.tv.")) return sb.append(" at ").append(e).toString();
            }
            t = t.getCause();
        }
        return sb.toString();
    }

    private static int record(Context c, long now) throws IOException {
        List<Long> list = recent(c, now);
        list.add(now);
        StringBuilder sb = new StringBuilder();
        for (long at : list) sb.append(at).append('\n');
        try (FileOutputStream out = new FileOutputStream(file(c))) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
        return list.size();
    }

    private static List<Long> recent(Context c, long now) {
        List<Long> list = new ArrayList<>();
        File f = file(c);
        if (!f.exists()) return list;
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] data = new byte[(int) Math.min(f.length(), 4096)];
            int read = in.read(data);
            if (read <= 0) return list;
            for (String line : new String(data, 0, read, StandardCharsets.UTF_8).split("\n")) {
                try {
                    long at = Long.parseLong(line.trim());
                    if (now - at < WINDOW && at <= now) list.add(at);
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException ignored) {
        }
        return list;
    }

    private static String readText(File f) throws IOException {
        byte[] data = new byte[(int) Math.min(f.length(), 64 * 1024)];
        int read = 0;
        try (FileInputStream in = new FileInputStream(f)) {
            while (read < data.length) {
                int n = in.read(data, read, data.length - read);
                if (n < 0) break;
                read += n;
            }
        }
        return new String(data, 0, read, StandardCharsets.UTF_8);
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "home-crashes.txt");
    }

    private static File lastCrashFile(Context c) {
        return new File(c.getFilesDir(), "home-last-crash.txt");
    }
}
