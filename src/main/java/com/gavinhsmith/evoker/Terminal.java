package com.gavinhsmith.evoker;

import java.io.Console;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * How evoker's output looks. For a person at a terminal: colors, and a last line that shows what is going on and goes
 * away again. Everywhere else (Prism's log, systemd, a pipe): plain lines that say they are evoker's.
 */
final class Terminal {
    /** Whether someone is watching a terminal that understands escape codes, and whether to color for them. */
    static boolean live = console() != null && understandsAnsi(System.getProperty("os.name"));
    static boolean colors = live && (System.getenv("NO_COLOR") == null || System.getenv("NO_COLOR").isEmpty());

    /** Its width is unknown to Java; a status that wraps could not be erased. */
    private static final int WIDTH = 79;

    private static boolean status;

    private Terminal() {}

    /** The console, or null unless both input and output are one (Java 22 to 24 return one regardless). */
    static Console console() {
        Console console = System.console();
        if (console == null) return null;
        try {
            return (Boolean) Console.class.getMethod("isTerminal").invoke(console) ? console : null;
        } catch (ReflectiveOperationException e) {
            return console; // before Java 22
        }
    }

    /** Windows' old console window shows escape codes as text; Windows Terminal and the others say who they are. */
    private static boolean understandsAnsi(String os) {
        if (os.startsWith("Windows")) return System.getenv("WT_SESSION") != null || "ON".equals(System.getenv("ConEmuANSI"));
        String term = System.getenv("TERM");
        return term != null && !term.equals("dumb");
    }

    static String bold(String text) {
        return style("1", text);
    }

    static String dim(String text) {
        return style("2", text);
    }

    static String red(String text) {
        return style("31", text);
    }

    static String green(String text) {
        return style("32", text);
    }

    static String yellow(String text) {
        return style("33", text);
    }

    static String cyan(String text) {
        return style("36", text);
    }

    private static String style(String code, String text) {
        return colors && !text.isEmpty() ? "\033[" + code + "m" + text + "\033[0m" : text;
    }

    /** A line that stays. */
    static synchronized void out(String line) {
        clear();
        System.out.println(line);
    }

    static synchronized void err(String line) {
        clear();
        System.err.println(line);
    }

    /** Replaces the last line with what is going on now, until the next output. Only on a terminal. */
    static synchronized void status(String text) {
        if (!live) return;
        String line = text.length() > WIDTH ? text.substring(0, WIDTH - 3) + "..." : text;
        System.out.print("\r\033[K" + dim(line));
        System.out.flush();
        status = true;
    }

    /** Removes the status, if there is one. */
    static synchronized void clear() {
        if (!status) return;
        status = false;
        System.out.print("\r\033[K");
        System.out.flush();
    }

    /** Shows how installing a pack's files goes, on a terminal, and sums it up at the end. */
    static Progress install() {
        return live ? new Downloads() : Progress.NONE;
    }

    private static final class Downloads implements Progress {
        private final List<One> running = new ArrayList<>();
        private int total, done, downloaded;
        private long size, shown;

        @Override
        public synchronized void total(int files) {
            total = files;
        }

        @Override
        public synchronized void next() {
            done++;
        }

        @Override
        public synchronized Download file(String name) {
            One one = new One(name);
            running.add(one);
            shown = 0;
            show();
            return one;
        }

        private void show() {
            String counter = total < 2 ? "downloading " : String.format("[%" + String.valueOf(total).length() + "d/%d] ", done, total);
            if (running.size() == 1) status(counter + running.get(0));
            else status(counter + amount(size) + "  " + running.stream().map(one -> one.name).collect(Collectors.joining(", ")));
        }

        @Override
        public synchronized void close() {
            clear();
            if (downloaded > 0) Main.log("downloaded " + downloaded + (downloaded == 1 ? " file" : " files") + " (" + amount(size) + ")");
        }

        private final class One implements Download {
            private final String name;
            private long read, length;

            One(String name) {
                this.name = name;
            }

            @Override
            public void bytes(long read, long length) {
                synchronized (Downloads.this) {
                    if (this.read == 0) downloaded++;
                    size += read - this.read;
                    this.read = read;
                    this.length = length;
                    long now = System.nanoTime();
                    if (shown != 0 && now - shown < 100_000_000) return;
                    shown = now;
                    show();
                }
            }

            @Override
            public void close() {
                synchronized (Downloads.this) {
                    running.remove(this);
                    if (!running.isEmpty()) show();
                }
            }

            @Override
            public String toString() {
                if (read == 0) return name;
                return (length > 0 ? String.format("%3d%% of %s", read * 100 / length, amount(length)) : amount(read)) + "  " + name;
            }
        }
    }

    static String amount(long bytes) {
        return bytes < 1_000_000 ? (bytes + 999) / 1000 + " kB" : String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }
}
