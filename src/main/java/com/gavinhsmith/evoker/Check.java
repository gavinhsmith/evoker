package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * evoker check: what is wrong with the pack in a folder, before it is published. It changes nothing, and offline it
 * looks at the pack's files only. An error is something players would get broken, or not as the author wrote it.
 * Given a published pack, it checks that one, and whether it is the pack in the folder.
 */
final class Check {
    /** key is the content entry it is about, or null; file is null when it is about a download. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    static final class Problem extends Value {
        private final String level;
        private final String file;
        private final String key;
        private final String message;

        Problem(String level, String file, String key, String message) {
            this.level = level;
            this.file = file;
            this.key = key;
            this.message = message;
        }

        boolean error() {
            return level.equals("error");
        }

        String message() {
            return message;
        }

        /** "evoker.json: modrinth:iris: ..." */
        String text() {
            return (file == null ? "" : file + ": ") + (key == null ? "" : key + ": ") + message;
        }

        @Override
        Object[] values() {
            return new Object[] {level, file, key, message};
        }
    }

    // What evoker.json may hold; SchemaTest compares these with the schema.
    static final List<String> PACK = listOf("$schema", "format", "name", "author", "description", "side", "game", "jvm", "content");
    static final List<String> GAME = listOf("version", "loader", "build");
    static final List<String> JVM = listOf("client", "server");
    static final List<String> JVM_SIDE = listOf("memory", "args");
    static final List<String> ENTRY = listOf("version", "side", "optional", "group", "type", "force", "exclude");
    static final List<String> URL_ENTRY = listOf("url", "type", "side", "optional", "group");
    private static final List<String> SOURCES = listOf("modrinth", "hangar", "url");

    private final Path dir;
    private final List<Problem> problems = new ArrayList<>();
    /** The pack's files in an older format. */
    private final List<String> old = new ArrayList<>();
    private Manifest manifest;
    private Lock lock;
    private boolean online;
    /** The published pack this is about; null for the one in a folder. */
    private Pack.Source source;
    private String fix = "run evoker lock";
    /** Why the published pack wasn't compared with the folder's, or null. */
    private String note;

    private Check(Path dir) {
        this.dir = dir;
    }

    /** Checks the pack in dir; with http, also its downloads. */
    static Check run(Path dir, Http http) {
        Check check = new Check(dir);
        check.run(http, () -> check.overrides(Overrides.hashes(dir)));
        return check;
    }

    /**
     * Checks a published pack, as evoker would install it, with http; and its downloads if online. A pack with the
     * same name in here is compared with it.
     */
    static Check run(Pack.Source source, Http http, boolean online, Path here) {
        Pack.Source local = source.local(http);
        Check check = new Check(local.url() == null ? Paths.get(local.path()) : download(local, http));
        check.source = source;
        check.fix = "run evoker lock and publish it again";
        if (source.url() != null && Http.unencrypted(source.url())) {
            check.warning(null, null, source.url() + " isn't encrypted (http://): someone on a player's network could change the pack");
        }
        check.run(online ? http : null, () -> {
            if (local.url() == null) check.overrides(Overrides.hashes(check.dir));
            else check.published(local, http);
        });
        check.compare(here, local, http);
        return check;
    }

    private void run(Http http, Runnable overrides) {
        manifest();
        lock();
        overrides.run();
        if (!old.isEmpty()) warning(String.join(" and ", old), null, "from an older evoker; run evoker migrate to update the format");
        online = http != null;
        if (http != null && lock != null) links(http);
    }

    List<Problem> problems() {
        return problems;
    }

    boolean failed() {
        return problems.stream().anyMatch(Problem::error);
    }

    private void error(String file, String key, String message) {
        problems.add(new Problem("error", file, key, message));
    }

    private void warning(String file, String key, String message) {
        problems.add(new Problem("warning", file, key, message));
    }

    /** name's JSON in the current format; or null, with a problem. */
    private JsonNode read(String name) {
        Path file = dir.resolve(name);
        try {
            JsonNode json = Json.MAPPER.readTree(file.toFile());
            try {
                Json.MAPPER.reader().with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION).readTree(Files.readAllBytes(file));
            } catch (IOException e) {
                error(name, null, Json.message(e) + "; only the last one counts");
            }
            JsonNode fixed = DataFixer.fix(name, json);
            if (json.path("format").asInt(0) != DataFixer.FORMAT) old.add(name);
            return fixed;
        } catch (IOException e) {
            error(name, null, "invalid JSON: " + Json.message(e));
        } catch (EvokerException e) {
            error(name, null, without(name, e));
        }
        return null;
    }

    /** e's message without the file it names at the start: a problem says so already. */
    private static String without(String name, EvokerException e) {
        String message = e.getMessage();
        for (String start : new String[] {"invalid " + name + ": ", name + " "}) {
            if (message.startsWith(start)) message = message.substring(start.length());
        }
        return message;
    }

    // --- evoker.json ---

    private void manifest() {
        if (!Files.exists(dir.resolve(Manifest.FILE))) {
            throw new EvokerException("no " + Manifest.FILE + " in " + dir + " (run evoker create)");
        }
        JsonNode json = read(Manifest.FILE);
        if (json == null) return;
        keys(null, "", json, PACK);
        keys(null, "game.", json.path("game"), GAME);
        keys(null, "jvm.", json.path("jvm"), JVM);
        for (String side : JVM) keys(null, "jvm." + side + ".", json.path("jvm").path(side), JVM_SIDE);
        boolean valid = true;
        Set<String> seen = new TreeSet<>();
        for (Map.Entry<String, JsonNode> e : json.path("content").properties()) {
            String key = Manifest.key(e.getKey());
            if (!seen.add(key)) error(Manifest.FILE, key, "is there twice, with and without \"modrinth:\"; only the last one counts");
            valid &= entry(key, e.getValue());
        }
        if (!valid) return; // reading it all would only repeat the first of these
        try {
            manifest = Manifest.of(json, Manifest.FILE);
        } catch (EvokerException e) {
            error(Manifest.FILE, null, without(Manifest.FILE, e));
            return;
        }
        manifest.content().forEach((key, c) -> {
            if (c.side() == null || !Manifest.sides(Manifest.sides(c.side()), manifest.sides()).isEmpty()) return;
            error(Manifest.FILE, key, "runs only on the " + c.side() + ", and this is a " + manifest.side() + " pack");
        });
    }

    /** Whether evoker can read the entry. */
    private boolean entry(String key, JsonNode json) {
        String source = Resolver.source(key);
        if (!SOURCES.contains(source)) {
            error(Manifest.FILE, key, "unknown source \"" + source + "\"; one of " + String.join(", ", SOURCES)
                    + (source.equals("curseforge") ? " (evoker add curseforge:" + Resolver.ref(key) + " says how to add it)" : ""));
        }
        boolean url = source.equals("url");
        if (!json.isTextual() && !json.isObject()) {
            error(Manifest.FILE, key, "must be " + (url ? "an object with \"url\" and \"type\"" : "a version, like \"latest\", or an object"));
            return false;
        }
        keys(key, "", json, url ? URL_ENTRY : ENTRY);
        for (String flag : new String[] {"optional", "force"}) {
            if (json.has(flag) && !json.path(flag).isBoolean()) error(Manifest.FILE, key, "\"" + flag + "\" must be true or false, without quotes");
        }
        try {
            Manifest.Content content = Manifest.Content.of(json);
            if (url) {
                new UrlSource().resolve(Resolver.ref(key), content, null, null);
                if (!content.url().startsWith("https://") && !content.url().startsWith("http://")) {
                    error(Manifest.FILE, key, content.url() + " is not an http(s) URL");
                }
            } else if (content.version() == null && SOURCES.contains(source)) {
                error(Manifest.FILE, key, "needs a \"version\", like \"latest\"");
            }
            return true;
        } catch (EvokerException e) {
            error(Manifest.FILE, key, without(key, e));
            return false;
        }
    }

    /** Reports json's keys that aren't known: evoker ignores them, so what the author wrote doesn't happen. */
    private void keys(String entry, String path, JsonNode json, List<String> known) {
        for (Map.Entry<String, JsonNode> e : json.properties()) {
            String key = e.getKey();
            if (known.contains(key)) continue;
            String meant = known.stream().filter(k -> !json.has(k) && close(key, k)).findFirst().orElse(null);
            error(Manifest.FILE, entry, "\"" + path + key + "\" isn't a key evoker knows, so it does nothing"
                    + (meant == null ? "" : "; did you mean \"" + path + meant + "\"?"));
        }
    }

    /** Whether two edits at most (one in a short word) turn a into b: a letter more, less, changed, or two swapped. */
    static boolean close(String a, String b) {
        a = a.toLowerCase(java.util.Locale.ROOT);
        b = b.toLowerCase(java.util.Locale.ROOT);
        int most = Math.min(a.length(), b.length()) < 5 ? 1 : 2;
        if (Math.abs(a.length() - b.length()) > most) return false;
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            for (int j = 0; j <= b.length(); j++) {
                if (i == 0 || j == 0) {
                    d[i][j] = i + j;
                    continue;
                }
                int change = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + change);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()] <= most;
    }

    // --- evoker.lock ---

    private void lock() {
        if (!Files.exists(dir.resolve(Lock.FILE))) {
            error(Lock.FILE, null, source == null ? "is missing; " + fix : "isn't published, so nobody can install the pack");
            return;
        }
        JsonNode json = read(Lock.FILE);
        if (json == null) return;
        try {
            lock = Lock.of(json, Lock.FILE);
        } catch (EvokerException e) {
            error(Lock.FILE, null, without(Lock.FILE, e));
            return;
        }
        lock.content().forEach((key, e) -> {
            if (e.url() == null || e.hash() == null || e.type() == null || e.sides() == null) {
                error(Lock.FILE, key, "is incomplete; run evoker update");
            } else if (Http.unencrypted(e.url())) {
                warning(Lock.FILE, key, "downloads over plain http, which isn't encrypted");
            }
        });
        if (manifest == null || problems.stream().anyMatch(p -> Lock.FILE.equals(p.file) && p.error())) return;

        Lock.Game have = lock.game();
        if (Main.stale(manifest, lock)) {
            Manifest.Game want = manifest.game();
            boolean server = manifest.sides().contains("server");
            error(Lock.FILE, null, "is out of date: " + (have != null && server != (lock.server() != null)
                    ? "it has " + (server ? "no" : "a") + " server, and this is a " + manifest.side() + " pack"
                    : "it is for " + (have == null ? "no game version" : game(have.loader(), have.version(), have.build()))
                            + ", not " + game(want.loader(), want.version(), want.build().equals("latest") ? null : want.build()))
                    + "; " + fix);
        }
        Set<String> reported = new TreeSet<>();
        manifest.content().forEach((key, wanted) -> {
            Lock.Entry e = lock.content().get(key);
            if (e != null && Resolver.satisfies(e, wanted, manifest)) return;
            reported.add(key);
            error(Lock.FILE, key, (e == null ? "isn't locked yet" : "changed in " + Manifest.FILE + " since it was locked")
                    + "; " + fix);
        });
        Map<String, Lock.Entry> kept = Resolver.prune(lock.content(), manifest.content().keySet());
        lock.content().keySet().forEach(key -> {
            if (!kept.containsKey(key)) error(Lock.FILE, key, "is still locked, but nothing in " + Manifest.FILE + " needs it; " + fix);
        });
        if (!reported.isEmpty()) return; // what those need may change the rest
        try {
            Resolver.finish(kept, manifest).forEach((key, e) -> {
                if (!e.equals(kept.get(key))) error(Lock.FILE, key, "has another side or group than in " + Manifest.FILE + "; " + fix);
            });
        } catch (EvokerException e) {
            error(Manifest.FILE, null, e.getMessage());
        }
    }

    private static String game(String loader, String version, String build) {
        return loader + " " + version + (build == null ? "" : " build " + build);
    }

    // --- override folders ---

    /** files are those in the override folders, with their hashes. */
    private void overrides(Map<String, String> files) {
        files.keySet().forEach(path -> {
            String refused = Overrides.refusal(path);
            if (refused != null) warning(path, null, refused);
        });
        if (lock == null) return;
        Map<String, String> locked = lock.overrideFiles();
        List<String> added = new ArrayList<>(), changed = new ArrayList<>(), gone = new ArrayList<>();
        files.forEach((path, hash) -> {
            if (!locked.containsKey(path)) added.add(path);
            else if (!hash.equals(locked.get(path))) changed.add(path);
        });
        locked.keySet().stream().filter(path -> !files.containsKey(path)).forEach(gone::add);
        overrides(added, "new", "not locked yet");
        overrides(changed, "changed", "not as locked");
        overrides(gone, "missing", "still locked");
    }

    private void overrides(List<String> paths, String what, String so) {
        if (paths.isEmpty()) return;
        error(Lock.FILE, null, paths.size() + " " + what + " override file" + (paths.size() == 1 ? "" : "s") + ", " + so + ": "
                + Main.some(paths) + "; " + fix);
    }

    // --- a published pack ---

    /** evoker.json and evoker.lock of a pack URL in a temp folder. */
    private static Path download(Pack.Source source, Http http) {
        Path dir = Pack.Source.tempDir();
        for (String name : listOf(Manifest.FILE, Lock.FILE)) {
            byte[] data = http.bytesOrNull(source.url() + name);
            if (data == null && name.equals(Manifest.FILE)) throw new EvokerException("no " + Manifest.FILE + " at " + source.url());
            try {
                if (data != null) Files.write(dir.resolve(name), data);
            } catch (IOException e) {
                throw new EvokerException("cannot write " + dir.resolve(name) + ": " + e.getMessage(), e);
            }
        }
        return dir;
    }

    /** Downloads the override files the lock names, which a pack URL can't list, and compares them with it. */
    private void published(Pack.Source source, Http http) {
        if (lock == null) return;
        ExecutorService pool = Http.threads(Installer.AT_ONCE);
        Map<String, Future<String>> hashes = new TreeMap<>();
        lock.overrideFiles().keySet().forEach(path -> hashes.put(path, pool.submit(() -> {
            Http.Fetched file = http.download(source.url() + Overrides.encode(path), dir, "SHA-256", null, Progress.Download.NONE);
            Http.deleteQuietly(file.file());
            return file.hash();
        })));
        pool.shutdown();
        List<String> changed = new ArrayList<>(), gone = new ArrayList<>();
        String why = null;
        int done = 0;
        for (Map.Entry<String, Future<String>> e : hashes.entrySet()) {
            Terminal.status("comparing the override files " + ++done + "/" + hashes.size());
            try {
                if (!e.getValue().get().equals(lock.overrideFiles().get(e.getKey()))) changed.add(e.getKey());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new EvokerException("interrupted", interrupted);
            } catch (ExecutionException failed) {
                gone.add(e.getKey());
                if (why == null) why = failed.getCause().getMessage();
            }
        }
        Terminal.clear();
        overrides(changed, "changed", "not as locked (does Git change their line endings?)");
        if (!gone.isEmpty()) {
            error(Lock.FILE, null, count(gone.size(), "override file") + " can't be downloaded: " + Main.some(gone) + " (" + why + ")");
        }
    }

    /** Warns about what differs from the pack in here, if that is one with the same name. */
    private void compare(Path here, Pack.Source published, Http http) {
        if (manifest == null || lock == null || !Files.exists(here.resolve(Manifest.FILE)) || !Files.exists(here.resolve(Lock.FILE))) return;
        if (here.toAbsolutePath().normalize().toString().equals(source.path())) return;
        Check mine = new Check(here);
        mine.manifest();
        mine.lock();
        if (mine.manifest == null || mine.lock == null) {
            note = "not compared with the pack in this folder, which has errors: see evoker check";
            return;
        }
        if (!mine.manifest.name().equals(manifest.name())) {
            note = "not compared with this folder, which has another pack: " + mine.manifest.name();
            return;
        }
        String differs = "isn't the same as in this folder";
        if (!mine.manifest.equals(manifest)) warning(Manifest.FILE, null, differs);
        List<String> changes = Main.changeLines(lock, mine.lock, mine.manifest);
        if (!changes.isEmpty()) warning(Lock.FILE, null, differs + ", which has " + Main.some(changes));
        else if (!new Lock(lock.game(), lock.server(), lock.content()).equals(new Lock(mine.lock.game(), mine.lock.server(), mine.lock.content()))) {
            warning(Lock.FILE, null, differs);
        }
        Map<String, String> theirs = lock.overrideFiles(), ours = Overrides.hashes(here);
        Set<String> paths = new TreeSet<>(theirs.keySet());
        paths.addAll(ours.keySet());
        paths.removeIf(path -> Objects.equals(theirs.get(path), ours.get(path)));
        if (!paths.isEmpty()) {
            warning(null, null, count(paths.size(), "override file") + (paths.size() == 1 ? " isn't" : " aren't") + " the same as in this folder: "
                    + Main.some(new ArrayList<>(paths)));
        }
        for (String name : Pack.EXTRAS) {
            byte[] is = Pack.file(http, published, name), was = Pack.file(http, Pack.Source.of(null, here.toString()), name);
            if (was != null && is == null) warning(name, null, "isn't published, but is in this folder");
            else if (was == null && is != null) warning(name, null, "is published, but isn't in this folder");
            else if (!same(is, was, name)) warning(name, null, differs);
        }
    }

    private static boolean same(byte[] a, byte[] b, String name) {
        if (!name.endsWith(".md") || a == null || b == null) return Arrays.equals(a, b);
        return new String(a, StandardCharsets.UTF_8).replace("\r\n", "\n").equals(new String(b, StandardCharsets.UTF_8).replace("\r\n", "\n"));
    }

    private static String count(int n, String what) {
        return n + " " + what + (n == 1 ? "" : "s");
    }

    // --- downloads ---

    /** Asks for every download, a few at a time, without downloading it. */
    private void links(Http http) {
        Map<String, Set<String>> byUrl = new LinkedHashMap<>(); // url → the entries it is for, "" for the server
        if (lock.server() != null && lock.server().url() != null) {
            byUrl.computeIfAbsent(lock.server().url(), u -> new LinkedHashSet<>()).add("");
        }
        lock.content().forEach((key, e) -> {
            if (e.url() != null) byUrl.computeIfAbsent(e.url(), u -> new LinkedHashSet<>()).add(key);
        });
        ExecutorService pool = Http.threads(Installer.AT_ONCE);
        Map<String, Future<Integer>> asked = new LinkedHashMap<>();
        byUrl.keySet().forEach(url -> asked.put(url, pool.submit(() -> http.status(url))));
        pool.shutdown();
        Map<String, List<String>> unreachable = new TreeMap<>(), limited = new TreeMap<>(); // host → its entries
        int done = 0;
        for (Map.Entry<String, Future<Integer>> e : asked.entrySet()) {
            Terminal.status("checking links " + ++done + "/" + asked.size());
            String url = e.getKey();
            List<String> names = byUrl.get(url).stream().map(key -> key.isEmpty() ? "the server" : key).collect(Collectors.toList());
            try {
                int status = e.getValue().get();
                if (status >= 200 && status < 300) continue;
                for (String key : byUrl.get(url)) {
                    error(null, key.isEmpty() ? null : key, (key.isEmpty() ? "the server's download " : "its download ") + url
                            + " returned HTTP " + status);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new EvokerException("interrupted", interrupted);
            } catch (ExecutionException failed) {
                boolean busy = failed.getCause() instanceof RateLimitedException;
                (busy ? limited : unreachable).computeIfAbsent(host(url), h -> new ArrayList<>()).addAll(names);
            }
        }
        Terminal.clear();
        unreachable.forEach((host, keys) -> error(null, null, "can't reach " + host + ", for " + Main.some(keys)));
        limited.forEach((host, keys) -> warning(null, null, host + " is limiting requests, so these weren't checked: " + Main.some(keys)));
    }

    private static String host(String url) {
        try {
            return Compat.orElse(URI.create(url).getHost(), url);
        } catch (IllegalArgumentException e) {
            return url;
        }
    }

    // --- what the command prints ---

    String text() {
        StringBuilder out = new StringBuilder();
        if (manifest != null) {
            int entries = lock == null ? manifest.content().size() : lock.content().size();
            int files = lock == null ? 0 : lock.overrideFiles().size();
            out.append(Terminal.bold(manifest.name())).append(" (").append(manifest.side()).append("): ")
                    .append(game(manifest.game().loader(), manifest.game().version(), null)).append(", ")
                    .append(entries).append(entries == 1 ? " entry" : " entries")
                    .append(files == 0 ? "" : ", " + count(files, "override file")).append("\n")
                    .append(source == null ? "" : "published at " + source + "\n").append("\n");
        }
        for (Problem p : problems) {
            out.append(p.error() ? Terminal.red("error") + "    " : Terminal.yellow("warning") + "  ").append(p.text()).append("\n");
        }
        long errors = problems.stream().filter(Problem::error).count(), warnings = problems.size() - errors;
        if (!problems.isEmpty()) out.append("\n");
        List<String> counts = new ArrayList<>();
        if (errors > 0) counts.add(errors + (errors == 1 ? " error" : " errors"));
        if (warnings > 0) counts.add(warnings + (warnings == 1 ? " warning" : " warnings"));
        out.append(counts.isEmpty() ? Terminal.green("no problems found") : String.join(", ", counts));
        if (!online) out.append(Terminal.dim(" (downloads weren't checked; --online does)"));
        if (note != null) out.append("\n").append(note);
        return out.toString();
    }

    String json() {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("format", 1);
        json.put("pack", source == null ? null : source.toString());
        json.put("online", online);
        json.put("problems", problems);
        return Json.string(json);
    }
}
