package com.patrick.operfile.core;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Locale;

public final class TransferRate {
    private static final long WINDOW_MS = 3000;
    private static final long MINIMUM_MS = 500;

    private record Sample(long bytes, long millis) {
    }

    private final Deque<Sample> samples = new ArrayDeque<>();

    public void add(long bytesDone, long millis) {
        samples.addLast(new Sample(bytesDone, millis));
        while (samples.size() > 2 && millis - samples.getFirst().millis() > WINDOW_MS) {
            samples.removeFirst();
        }
    }

    public long bytesPerSecond() {
        if (samples.size() < 2) return 0;
        long elapsed = samples.getLast().millis() - samples.getFirst().millis();
        if (elapsed < MINIMUM_MS) return 0;
        return (samples.getLast().bytes() - samples.getFirst().bytes()) * 1000 / elapsed;
    }

    public long secondsLeft(long totalBytes) {
        long speed = bytesPerSecond();
        if (speed <= 0) return -1;
        return (totalBytes - samples.getLast().bytes() + speed - 1) / speed;
    }

    public String describe(long totalBytes) {
        long seconds = secondsLeft(totalBytes);
        if (seconds < 0) return "Menghitung...";
        String left = seconds < 60 ? seconds + " dtk"
                : seconds / 60 + " mnt " + seconds % 60 + " dtk";
        return String.format(Locale.forLanguageTag("id"), "%.1f MB/s · sisa %s",
                bytesPerSecond() / 1_000_000.0, left);
    }
}
