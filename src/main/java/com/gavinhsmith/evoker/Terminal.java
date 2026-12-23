package com.gavinhsmith.evoker;

import java.io.Console;
import java.util.Locale;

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
    static void out(String line) {
        clear();
        System.out.println(line);
    }

    static void err(String line) {
        clear();
        System.err.println(line);
    }

    /** Replaces the last line with what is going on now, until the next output. Only on a terminal. */
    static void status(String text) {
        if (!live) return;
        String line = text.length() > WIDTH ? text.substring(0, WIDTH - 3) + "..." : text;
        System.out.print("\r\033[K" + dim(line));
        System.out.flush();
        status = true;
    }

    /** Removes the status, if there is one. */
    static void clear() {
        if (!status) return;
        status = false;
        System.out.print("\r\033[K");
        System.out.flush();
    }

    /** Shows how downloading name goes, on a terminal. */
    static Progress download(String name) {
        if (!live) return Progress.NONE;
        Downloads progress = new Downloads();
        progress.file(name);
        return progress;
    }

    /** Shows how installing a pack's files goes, on a terminal, and sums it up at the end. */
    static Progress install() {
        return live ? new Downloads() : Progress.NONE;
    }

    private static final class Downloads implements Progress {
        private int total, current, downloaded;
        private long size, before, shown;
        private String name = "";

        @Override
        public void total(int files) {
            total = files;
        }

        @Override
        public void next() {
            current++;
        }

        @Override
        public void file(String name) {
            this.name = name;
            before = 0;
            shown = 0;
            status(counter() + name);
        }

        @Override
        public void bytes(long read, long length) {
            if (before == 0) downloaded++;
            size += read - before;
            before = read;
            long now = System.nanoTime();
            if (shown != 0 && now - shown < 100_000_000) return;
            shown = now;
            String done = length > 0 ? String.format("%3d%% of %s", read * 100 / length, amount(length)) : amount(read);
            status(counter() + done + "  " + name);
        }

        private String counter() {
            if (total == 0 || current == 0) return "downloading ";
            return String.format("[%" + String.valueOf(total).length() + "d/%d] ", current, total);
        }

        @Override
        public void close() {
            clear();
            if (downloaded > 0) Main.log("downloaded " + downloaded + (downloaded == 1 ? " file" : " files") + " (" + amount(size) + ")");
        }
    }

    static String amount(long bytes) {
        return bytes < 1_000_000 ? (bytes + 999) / 1000 + " kB" : String.format(Locale.ROOT, "%.1f MB", bytes / 1e6);
    }
}
