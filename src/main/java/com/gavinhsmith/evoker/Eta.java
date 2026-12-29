package com.gavinhsmith.evoker;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * How long an install's downloads still take, from how fast they were in the last seconds and how big the files are
 * that are still coming. A file of unknown size counts as an average one. Not thread-safe: its {@link Progress} is.
 */
final class Eta {
    /** The speed is the average over this long, so it doesn't jump around, and is shown once it covers SETTLED. */
    private static final long WINDOW = TimeUnit.SECONDS.toNanos(10), SETTLED = TimeUnit.SECONDS.toNanos(3);
    private static final long SAMPLE = TimeUnit.MILLISECONDS.toNanos(250);

    private static final class File {
        private long read, length = -1;
        private boolean done;
    }

    private final LongSupplier nanos;
    private final Map<String, File> files = new HashMap<>();
    /** {when, how many bytes there were}, oldest first. */
    private final ArrayDeque<long[]> samples = new ArrayDeque<>();
    private long received;
    private int done;
    /** The minutes last said (rounded up), or 0. */
    private double said;

    Eta(LongSupplier nanos) {
        this.nanos = nanos;
    }

    /** A file that is going to be downloaded, or what the server says its length is (else -1). */
    void expect(String name, long length) {
        File file = files.computeIfAbsent(name, n -> new File());
        if (length >= 0 && file.read == 0 && !file.done) file.length = length;
    }

    /** Whether name is one of the expected files. */
    boolean knows(String name) {
        return files.containsKey(name);
    }

    /** read bytes of a file are there, of length (-1 if unknown); less than before when it started over. */
    void bytes(String name, long before, long read, long length) {
        received += read >= before ? read - before : read;
        sample();
        File file = files.get(name);
        if (file == null) return;
        file.read = read;
        if (length >= 0) file.length = length;
    }

    /** A file is there, or given up on. */
    void done(String name) {
        File file = files.get(name);
        if (file == null || file.done) return;
        file.done = true;
        file.length = file.read;
        done++;
    }

    int files() {
        return files.size();
    }

    int done() {
        return done;
    }

    /** How much of the expected files' bytes is there, 0 to 1. */
    double part() {
        double read = 0, left = left();
        for (File file : files.values()) read += file.read;
        return read + left == 0 ? files.isEmpty() ? 0 : (double) done / files.size() : read / (read + left);
    }

    /** ", about 2 minutes left", or "" when there is nothing to go by (yet), or no download moves. */
    String text() {
        sample();
        long[] oldest = samples.peekFirst(), newest = samples.peekLast();
        double left = left();
        if (left <= 0 || newest[0] - oldest[0] < SETTLED || newest[1] == oldest[1]) {
            said = 0;
            return "";
        }
        double seconds = left * (newest[0] - oldest[0]) / (newest[1] - oldest[1]) / 1e9;
        // Around a full minute it would go back and forth, so it has to be clearly past it.
        double margin = Math.min(30, seconds / 10);
        if (said == 0 || seconds > said * 60 + margin || seconds < (said - 1) * 60 - margin) said = Math.ceil(seconds / 60);
        double minutes = said;
        if (minutes == 1) return ", less than a minute left";
        if (minutes < 90) return ", about " + (long) minutes + " minutes left";
        double hours = Math.ceil(minutes / 60);
        return hours > 24 ? ", more than a day left" : ", about " + (long) hours + " hours left";
    }

    /** The bytes still to come, or 0 when no size is known. */
    private double left() {
        double known = 0, left = 0;
        int sized = 0, unsized = 0;
        for (File file : files.values()) {
            if (file.length < 0) {
                unsized++;
                left -= file.read;
            } else if (!file.done || file.length > 0) { // not one that was given up on
                sized++;
                known += file.length;
                left += Math.max(0, file.length - file.read);
            }
        }
        return sized == 0 ? 0 : Math.max(0, left + unsized * (known / sized));
    }

    private void sample() {
        long now = nanos.getAsLong();
        long[] last = samples.peekLast();
        if (last != null && now - last[0] < SAMPLE) {
            last[1] = received;
            return;
        }
        samples.add(new long[] {now, received});
        while (now - samples.peekFirst()[0] > WINDOW) samples.removeFirst();
    }
}
