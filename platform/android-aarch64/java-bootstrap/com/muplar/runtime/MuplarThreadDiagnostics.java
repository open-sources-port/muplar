package com.muplar.runtime;

import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/** Opt-in, bounded thread census using the existing main looper only. */
final class MuplarThreadDiagnostics {
    private static final String PREFIX = "[Muplar/Threads] ";
    private static final long INTERVAL_MS = 10_000;
    private static final int MAX_THREADS = 128;
    private static final int MAX_FRAMES = 8;
    private static final int MAX_NAME_CHARS = 160;
    private static final int MAX_FRAME_CHARS = 512;
    private static boolean installed;
    private static long nextSnapshot;
    private static Handler handler;
    private static final Runnable periodic = new Runnable() {
        @Override public void run() {
            snapshotSafely();
            scheduleNext();
        }
    };

    private MuplarThreadDiagnostics() {}

    /** Emit immediately, including before Application.onCreate or Looper.loop. */
    static synchronized void install() {
        try {
            if (!"1".equals(System.getenv("MUPLAR_DEBUG_THREADS")) || installed) return;
            installed = true;
            snapshotSafely();
            Looper main = Looper.getMainLooper();
            if (main == null) {
                error("install", "main-looper-unavailable");
                return;
            }
            handler = new Handler(main);
            scheduleNext();
        } catch (Throwable failure) {
            error("install", failure.getClass().getName());
        }
    }

    private static void scheduleNext() {
        try {
            Handler current = handler;
            if (current != null && !current.postDelayed(periodic, INTERVAL_MS)) {
                error("schedule", "main-looper-rejected");
            }
        } catch (Throwable failure) {
            error("schedule", failure.getClass().getName());
        }
    }

    private static synchronized void snapshotSafely() {
        try {
            snapshot(++nextSnapshot);
        } catch (Throwable failure) {
            error("snapshot", failure.getClass().getName());
        }
    }

    private static void snapshot(long id) {
        long wallTime = System.currentTimeMillis();
        long uptime = SystemClock.uptimeMillis();
        Map<Thread, StackTraceElement[]> traces = Thread.getAllStackTraces();
        List<Map.Entry<Thread, StackTraceElement[]>> threads =
            new ArrayList<>(traces.entrySet());
        Collections.sort(threads, new Comparator<Map.Entry<Thread, StackTraceElement[]>>() {
            @Override public int compare(Map.Entry<Thread, StackTraceElement[]> left,
                                         Map.Entry<Thread, StackTraceElement[]> right) {
                int names = left.getKey().getName().compareTo(right.getKey().getName());
                return names != 0 ? names : Long.compare(left.getKey().getId(), right.getKey().getId());
            }
        });
        Integer nativeTasks = taskCount();
        int reported = Math.min(threads.size(), MAX_THREADS);
        System.out.println(PREFIX + "snapshot {\"id\":" + id
            + ",\"wall_time_ms\":" + wallTime + ",\"uptime_ms\":" + uptime
            + ",\"java_thread_count\":" + threads.size()
            + ",\"proc_task_count\":" + (nativeTasks == null ? "null" : nativeTasks)
            + ",\"reported_threads\":" + reported
            + ",\"truncated\":" + (threads.size() > MAX_THREADS) + "}");
        for (int index = 0; index < reported; ++index) {
            Map.Entry<Thread, StackTraceElement[]> entry = threads.get(index);
            Thread thread = entry.getKey();
            StackTraceElement[] stack = entry.getValue();
            int frames = stack == null ? 0 : Math.min(stack.length, MAX_FRAMES);
            String name = thread.getName();
            System.out.println(PREFIX + "thread {\"snapshot_id\":" + id
                + ",\"id\":" + thread.getId() + ",\"name\":" + quote(name, MAX_NAME_CHARS)
                + ",\"name_truncated\":" + (name.length() > MAX_NAME_CHARS)
                + ",\"state\":" + quote(thread.getState().name(), 32)
                + ",\"reported_frames\":" + frames
                + ",\"stack_truncated\":" + (stack != null && stack.length > MAX_FRAMES) + "}");
            for (int frame = 0; frame < frames; ++frame) {
                System.out.println(PREFIX + "frame {\"snapshot_id\":" + id
                    + ",\"thread_id\":" + thread.getId() + ",\"index\":" + frame
                    + ",\"at\":" + quote(stack[frame].toString(), MAX_FRAME_CHARS) + "}");
            }
        }
        System.out.println(PREFIX + "snapshot_end {\"id\":" + id
            + ",\"reported_threads\":" + reported + "}");
    }

    /** Count only; never print task directory names or arbitrary file contents. */
    private static Integer taskCount() {
        try {
            String[] tasks = new File("/proc/self/task").list();
            return tasks == null ? null : tasks.length;
        } catch (Throwable unavailable) {
            return null;
        }
    }

    private static String quote(String value, int limit) {
        StringBuilder result = new StringBuilder("\"");
        int length = Math.min(value.length(), limit);
        for (int index = 0; index < length; ++index) {
            char ch = value.charAt(index);
            if (ch == '"' || ch == '\\') result.append('\\').append(ch);
            else if (ch < 0x20) {
                result.append("\\u00");
                result.append(Character.forDigit(ch >> 4, 16));
                result.append(Character.forDigit(ch & 15, 16));
            } else result.append(ch);
        }
        return result.append('"').toString();
    }

    private static void error(String stage, String type) {
        try {
            System.err.println(PREFIX + "error {\"stage\":" + quote(stage, 32)
                + ",\"type\":" + quote(type, 160) + "}");
        } catch (Throwable ignored) {
            // A diagnostic must never terminate the main looper or allocate a worker.
        }
    }
}
