package com.gavinhsmith.evoker;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Markdown of a pack's README.md and UPDATE.md as the simple HTML Swing shows: headings, paragraphs, lists, code,
 * emphasis and http(s) links. Images and HTML tags are left out: nothing in the text may load or run anything.
 */
final class Markdown {
    private static final Pattern CODE = Pattern.compile("`([^`]+)`");
    private static final Pattern ITEM = Pattern.compile("\\s*([-*+]|\\d+[.)])\\s+(.*)");

    /** The most characters of a line of a changelog. */
    private static final int LONGEST = 200;

    private Markdown() {}

    static String html(String markdown) {
        StringBuilder out = new StringBuilder();
        String open = ""; // the block being written: "", p, ul, ol or pre
        for (String line : markdown.replaceAll("(?s)<!--.*?-->", "").split("\\r?\\n")) {
            boolean fence = line.trim().startsWith("```");
            if (open.equals("pre")) {
                if (fence) open = block(out, open, "");
                else out.append(escape(line)).append('\n');
                continue;
            }
            Matcher item = ITEM.matcher(line);
            if (fence) {
                open = block(out, open, "pre");
            } else if (line.matches("\\s*([-*_])(\\s*\\1){2,}\\s*")) {
                open = block(out, open, "");
                out.append("<hr>");
            } else if (line.matches("#{1,6}\\s.*")) {
                open = block(out, open, "");
                int level = Math.min(line.length() - line.replaceFirst("#+", "").length() + 1, 4); // Swing's h1 is huge
                out.append("<h").append(level).append('>').append(inline(line.replaceAll("^#+\\s+|\\s+#+\\s*$", "")))
                        .append("</h").append(level).append('>');
            } else if (item.matches()) {
                String list = Character.isDigit(item.group(1).charAt(0)) ? "ol" : "ul";
                if (!open.equals(list)) open = block(out, open, list);
                out.append("<li>").append(inline(item.group(2)));
            } else {
                String text = inline(line.replaceFirst("^\\s*(>\\s?)+", ""));
                if (line.trim().isEmpty()) open = block(out, open, "");
                if (text.trim().isEmpty()) continue; // also a line of only images or tags
                if (open.isEmpty()) open = block(out, open, "p");
                out.append(text).append(line.endsWith("  ") || line.trim().startsWith("|") ? "<br>" : " ");
            }
        }
        block(out, open, "");
        return out.toString();
    }

    /**
     * The sentences and list items of a changelog as plain lines. Without what only makes sense on its page: headings,
     * tables, code blocks, images, HTML, lines that are just a link, credits GitHub adds, and commit ids.
     */
    static List<String> lines(String markdown) {
        List<String> lines = new ArrayList<>();
        boolean code = false;
        for (String line : markdown.replaceAll("(?s)<!--.*?-->", "").replaceAll("(?is)<h[1-6][^>]*>.*?</h[1-6]>", "\n")
                .replaceAll("(?i)<br ?/?>|</li>|</p>", "\n").split("\\r?\\n")) {
            if (line.trim().startsWith("```")) code = !code;
            line = line.replaceFirst("^\\s*(>\\s?)+", "").trim();
            if (code || line.startsWith("```") || line.startsWith("|") || line.matches("#{1,6}\\s.*|([-*_=])(\\s*\\1){2,}")) continue;
            Matcher item = ITEM.matcher(line);
            if (item.matches()) line = item.group(2);
            line = line.replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "").replaceAll("</?[a-zA-Z][^>]*>", "")
                    .replaceAll("\\[\\s*\\]\\([^)]*\\)", "").replaceFirst(" by @\\S+ in https?://\\S+$", "").trim();
            if (line.matches("(\\*\\*)?Full Changelog.*|@\\S+ made their first contribution.*|\\*\\*[^*]+\\*\\*:?|[^.]{0,40}:"
                    + "|\\[[^\\]]+\\]\\([^)]*\\)|<?https?://\\S+")) continue;
            line = line.replaceFirst("^\\[`?[0-9a-f]{7,40}`?\\]\\([^)]*\\)\\s*", "").replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1").replaceAll("\\*\\*(.+?)\\*\\*", "$1")
                    .replaceAll("\\*([^*\\s][^*]*)\\*", "$1").replaceAll("(?<!\\w)__(.+?)__(?!\\w)", "$1")
                    .replaceAll("(?<!\\w)_([^_]+)_(?!\\w)", "$1").trim();
            if (!line.isEmpty()) lines.add(line.length() <= LONGEST ? line : line.substring(0, LONGEST - 1).trim() + "\u2026");
        }
        return lines;
    }

    /** Ends the block that is open and starts next, "" for none. */
    private static String block(StringBuilder out, String open, String next) {
        if (!open.isEmpty()) out.append("</").append(open).append('>');
        if (!next.isEmpty()) out.append('<').append(next).append('>');
        return next;
    }

    private static String inline(String text) {
        StringBuilder out = new StringBuilder();
        Matcher code = CODE.matcher(text);
        int at = 0;
        while (code.find()) {
            out.append(prose(text.substring(at, code.start()))).append("<code>").append(escape(code.group(1))).append("</code>");
            at = code.end();
        }
        return out.append(prose(text.substring(at))).toString();
    }

    private static String prose(String text) {
        text = text.replaceAll("<(https?://[^>\\s]+)>", "[$1]($1)")
                .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "")
                .replaceAll("</?[a-zA-Z][^>]*>", "")
                .replaceAll("\\[\\s*\\]\\([^)]*\\)", ""); // the link around an image
        return escape(text)
                .replaceAll("\\*\\*(.+?)\\*\\*", "<b>$1</b>")
                .replaceAll("\\*([^*\\s][^*]*)\\*", "<i>$1</i>")
                .replaceAll("(?<!\\w)__(.+?)__(?!\\w)", "<b>$1</b>")
                .replaceAll("(?<!\\w)_([^_]+)_(?!\\w)", "<i>$1</i>")
                .replaceAll("\\[([^\\]]+)\\]\\((https?://[^\\s)]+)[^)]*\\)", "<a href=\"$2\">$1</a>")
                .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1");
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
