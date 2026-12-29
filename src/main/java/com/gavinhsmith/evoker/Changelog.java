package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.setOf;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * evoker changelog: what changed between a published pack and the one in a folder, or would with an update, with what upstream says about each
 * update: as text for the author, or as a draft of UPDATE.md for players. Dependencies are only counted.
 */
final class Changelog {
    /** The most lines about one update in the terminal. */
    private static final int MOST = 10;

    /** What authors write under every version, which says nothing about this one. */
    private static final Pattern BOILERPLATE = Pattern.compile("(?i).*\\b(back-?ups?|back up|issue tracker|report (any|all|bugs|issues|them)|discord|patreon|ko-?fi)\\b.*");

    /** An entry that was added, removed or updated, and what upstream says about the versions since, newest first. */
    private static final class Item {
        final String change, from, to;
        String name, about = "", link;
        final Map<String, List<String>> notes = new LinkedHashMap<>();

        Item(Main.Change change) {
            this.change = change.change();
            this.from = change.from();
            this.to = change.to();
            this.name = change.key().substring(change.key().indexOf(':') + 1);
        }
    }

    private final Lock before;
    private final Lock after;
    private final Main.GameChange game;
    private final List<Item> items = new ArrayList<>();
    private int libraries;
    private int overrides;

    private Changelog(Lock before, Lock after) {
        this.before = before;
        this.after = after;
        this.game = Main.gameChange(before, after);
    }

    /** Compares published with the pack here, whose override files have these hashes. */
    static Changelog of(Pack published, Pack here, Map<String, String> overrides, Map<String, Source> sources) {
        Changelog log = new Changelog(published.lock(), here.lock());
        Set<String> versions = setOf(published.manifest().game().version(), here.manifest().game().version());
        String loader = here.manifest().game().loader();
        ExecutorService pool = Http.threads(Installer.AT_ONCE);
        Map<Item, Future<Source.Releases>> asked = new LinkedHashMap<>();
        Map<Item, Lock.Entry[]> locked = new LinkedHashMap<>();
        Map<String, Map<String, Item>> bySource = new LinkedHashMap<>(); // source → slug → item
        for (Main.Change c : Main.changes(log.before, log.after, here.manifest(), setOf())) {
            Lock.Entry was = log.before.content().get(c.key()), is = log.after.content().get(c.key());
            if (!(is == null ? published : here).manifest().content().containsKey(c.key())) {
                log.libraries++;
                continue;
            }
            Item item = new Item(c);
            log.items.add(item);
            bySource.computeIfAbsent(c.key().substring(0, c.key().indexOf(':')), s -> new LinkedHashMap<>()).put(item.name, item);
            if (!c.change().equals("updated")) continue;
            int colon = c.key().indexOf(':');
            Source source = sources.get(c.key().substring(0, colon));
            locked.put(item, new Lock.Entry[] {was, is});
            asked.put(item, pool.submit(() -> source.releases(c.key().substring(colon + 1), is, loader, versions)));
        }
        pool.shutdown();
        List<String> failed = new ArrayList<>();
        String why = null;
        try {
            bySource.forEach((source, bySlug) -> sources.get(source).about(bySlug.keySet()).forEach((slug, about) -> {
                Item item = bySlug.get(slug);
                item.name = Compat.orElse(plain(about.title()), slug);
                item.about = plain(about.description());
            }));
        } catch (EvokerException e) {
            Main.warn("can't look up the names of what changed (" + e.getMessage() + ")");
        }
        log.items.sort((a, b) -> a.name.compareToIgnoreCase(b.name));
        int done = 0;
        for (Map.Entry<Item, Future<Source.Releases>> e : asked.entrySet()) {
            Terminal.status("reading changelogs " + ++done + "/" + asked.size());
            try {
                Source.Releases releases = e.getValue().get();
                if (releases == null) continue;
                e.getKey().link = releases.link();
                Lock.Entry[] ends = locked.get(e.getKey());
                Set<String> seen = new HashSet<>(); // one version per game version often has the same text
                for (Source.Release r : between(releases.newestFirst(), ends[0].versionId(), ends[1].versionId())) {
                    List<String> lines = Markdown.lines(r.changelog());
                    if (lines.isEmpty() || !seen.add(String.join("\n", lines))) continue;
                    e.getKey().notes.computeIfAbsent(r.version(), v -> new ArrayList<>()).addAll(lines);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new EvokerException("interrupted", interrupted);
            } catch (ExecutionException x) {
                failed.add(e.getKey().name);
                if (why == null) why = x.getCause().getMessage();
            }
        }
        Terminal.clear();
        if (!failed.isEmpty()) Main.warn("no changelogs for " + Main.some(failed) + " (" + why + ")");

        Set<String> paths = new TreeSet<>(log.before.overrideFiles().keySet());
        paths.addAll(overrides.keySet());
        paths.removeIf(path -> overrides.getOrDefault(path, "").equals(log.before.overrideFiles().get(path)));
        log.overrides = paths.size();
        return log;
    }

    /**
     * The versions after from, up to to. Between releases, betas are left out. Only to if from isn't there (gone, or too
     * long ago), and none if to is the older one.
     */
    static List<Source.Release> between(List<Source.Release> newestFirst, String from, String to) {
        List<String> ids = newestFirst.stream().map(Source.Release::id).collect(Collectors.toList());
        int last = ids.indexOf(to), first = ids.indexOf(from);
        if (last < 0 || first >= 0 && first < last) return listOf();
        Source.Release newest = newestFirst.get(last);
        return newestFirst.subList(last, first < 0 ? last + 1 : first).stream()
                .filter(r -> r == newest || r.stable() || !newest.stable()).collect(Collectors.toList());
    }

    boolean isEmpty() {
        return game == null && items.isEmpty() && libraries == 0 && overrides == 0;
    }

    private List<Item> items(String change) {
        return items.stream().filter(i -> i.change.equals(change)).collect(Collectors.toList());
    }

    /** For the terminal, below title ("Since the published pack"). */
    String text(String title) {
        List<String> counts = new ArrayList<>();
        for (String change : listOf("added", "updated", "removed")) {
            if (!items(change).isEmpty()) counts.add(items(change).size() + " " + change);
        }
        if (libraries > 0) counts.add(count(libraries, "dependency", "dependencies") + " changed");
        if (overrides > 0) counts.add(count(overrides, "override file", "override files") + " changed");
        StringBuilder out = new StringBuilder(title).append(": ")
                .append(counts.isEmpty() ? "another game or loader version" : String.join(", ", counts)).append('\n');
        if (game != null) {
            out.append("\n").append(Terminal.bold("game")).append("  ").append(game.from() == null ? "" : Main.label(game.from()) + " -> ")
                    .append(Main.label(game.to())).append('\n');
        }
        for (Item i : items("added")) {
            out.append('\n').append(Terminal.green("+ " + i.name)).append(i.to == null ? "" : " " + i.to).append('\n');
            if (!i.about.isEmpty()) out.append("    ").append(i.about).append('\n');
        }
        for (Item i : items("updated")) {
            out.append('\n').append(Terminal.cyan("~ " + i.name)).append(i.to == null ? "  (the file changed)" : " " + i.from + " -> " + i.to)
                    .append('\n');
            int width = i.notes.size() < 2 ? 0 : i.notes.keySet().stream().mapToInt(String::length).max().orElse(0) + 2;
            int left = MOST;
            for (Map.Entry<String, List<String>> version : i.notes.entrySet()) {
                String label = width == 0 ? "" : version.getKey();
                for (String line : version.getValue()) {
                    if (left-- <= 0) break;
                    out.append("    ").append(Terminal.dim(pad(label, width))).append(line).append('\n');
                    label = "";
                }
            }
            if (i.link != null && (left < 0 || i.notes.isEmpty())) {
                out.append("    ").append(Terminal.dim((left < 0 ? "more: " : "no text: ") + i.link)).append('\n');
            }
        }
        if (!items("removed").isEmpty()) out.append('\n');
        for (Item i : items("removed")) out.append(Terminal.red("- " + i.name)).append('\n');
        return out.toString().trim();
    }

    private static String pad(String text, int width) {
        return width == 0 ? "" : String.format("%-" + width + "s", text);
    }

    /** A draft of UPDATE.md, for what players would notice; "" if that is nothing. */
    String draft() {
        StringBuilder out = new StringBuilder();
        if (game != null && (game.from() == null || !game.from().version().equals(game.to().version()))) {
            out.append("Now for Minecraft ").append(game.to().version()).append(".\n\n");
        }
        section(out, "New", items("added").stream()
                .map(i -> "- **" + i.name + "**" + (i.about.isEmpty() ? "" : ": " + i.about)).collect(Collectors.toList()));
        section(out, "Removed", items("removed").stream().map(i -> "- " + i.name).collect(Collectors.toList()));
        List<String> updated = new ArrayList<>(), others = new ArrayList<>();
        for (Item i : items("updated")) {
            List<String> lines = i.notes.values().stream().flatMap(List::stream).collect(Collectors.toList());
            String first = lines.stream().filter(line -> says(line, i.name)).findFirst().orElse(null);
            if (first == null) others.add(i.name);
            else updated.add("- **" + i.name + "**: " + first + (lines.size() > 1 ? " ([more](" + i.link + "))" : ""));
        }
        if (libraries > 0) others.add(count(libraries, "library", "libraries"));
        if (!others.isEmpty()) {
            String last = others.remove(others.size() - 1);
            updated.add((updated.isEmpty() ? "" : "\nAlso: ") + (others.isEmpty() ? "" : String.join(", ", others) + " and ") + last + ".");
        }
        section(out, "Updated", updated);
        return out.toString().trim() + (out.length() == 0 ? "" : "\n");
    }

    /** Does a line say what changed, and not only which version this is, or what is under every version? */
    private static boolean says(String line, String name) {
        return !BOILERPLATE.matcher(line).matches()
                && !line.matches("(?i)" + Pattern.quote(name) + " v?\\d\\S*( (for|is out|has been released|released)\\b.*)?");
    }

    private static void section(StringBuilder out, String title, List<String> lines) {
        if (!lines.isEmpty()) out.append("## ").append(title).append("\n\n").append(String.join("\n", lines)).append("\n\n");
    }

    private static String plain(String text) {
        return String.join(" ", Markdown.lines(text));
    }

    private static String count(int n, String one, String more) {
        return n + " " + (n == 1 ? one : more);
    }
}
