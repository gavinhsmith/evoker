package com.gavinhsmith.evoker;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;

/** Puts files into a server folder, and sets the few things evoker writes outside them (eula.txt, resource-pack). */
final class Installer {
    private final Path dir;
    private final Http http;
    private final Progress progress;

    /** As many as Prism; more hardly helps, and upstreams limit requests. */
    static final int AT_ONCE = 6;
    private static final int SIZES_AT_ONCE = 4;

    /** How much longer an install may take, in all, because upstreams limit requests. */
    private static final long PATIENCE = TimeUnit.SECONDS.toNanos(30);

    /** Downloads that run ahead of the fetch that asks for them, by URL and hash. */
    private final Map<String, FutureTask<Http.Fetched>> ahead = new LinkedHashMap<>();
    /** Hashes of files on disk, so a file isn't read twice. */
    private final Map<Path, String> hashes = new HashMap<>();
    private Long limitedSince;
    /** Entries that are expected, by label: their URLs, to ask how big the files are. Not the pack's configs: small. */
    private final Map<String, String> unsized = Collections.synchronizedMap(new LinkedHashMap<>());

    Installer(Path dir, Http http) {
        this(dir, http, Progress.NONE);
    }

    Installer(Path dir, Http http, Progress progress) {
        this.dir = dir;
        this.http = http;
        this.progress = progress;
    }

    /** Downloads the entry ahead of place, unless a file place would use is there; once start is called. */
    void expect(String key, Lock.Entry entry, Path folder, String name, Placed placed) {
        try {
            for (Path file : new Path[] {Overrides.inside(folder, name), Overrides.inside(folder, FileNames.plain(key, entry)),
                    placed.previous(key, entry, folder)}) {
                if (file == null || !Files.exists(file) || !holds(file, entry)) continue;
                progress.next();
                return;
            }
        } catch (EvokerException e) {
            progress.next(); // unreadable: place says so
            return;
        }
        String label = label(key, entry);
        expect(label, entry.url(), folder, entry.hash());
        if (progress == Progress.NONE) return;
        progress.expect(label, -1);
        unsized.put(label, entry.url());
    }

    /** Downloads url ahead of the fetch for it, into a temp file in folder; once start is called. */
    void expect(String label, String url, Path folder, String hash) {
        FutureTask<Http.Fetched> task = new FutureTask<>(() -> {
            try {
                return download(label, url, folder, hash == null ? "SHA-256" : Http.algo(hash));
            } finally {
                progress.next();
            }
        });
        if (ahead.putIfAbsent(url + " " + hash, task) != null) progress.next(); // twice in the pack
    }

    /** Starts what is expected, AT_ONCE at a time. */
    void start() {
        if (ahead.isEmpty()) return;
        int threads = Math.min(AT_ONCE, ahead.size());
        progress.atOnce(threads);
        List<String> waiting = new ArrayList<>(unsized.keySet()); // in the order they are downloaded
        ExecutorService pool = Http.threads(threads);
        ahead.values().forEach(pool::execute);
        pool.shutdown(); // once they are done
        if (waiting.size() > threads) sizes(waiting.subList(threads, waiting.size())); // the first ones say so themselves
    }

    /** Drops downloads that nothing asked for after all. */
    void finish() {
        unsized.clear();
        for (FutureTask<Http.Fetched> task : ahead.values()) {
            if (task.cancel(false)) continue;
            try {
                Http.deleteQuietly(result(task).file());
            } catch (EvokerException e) {
                // nothing there
            }
        }
        ahead.clear();
    }

    private static Http.Fetched result(FutureTask<Http.Fetched> task) {
        try {
            return task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EvokerException("interrupted", e);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof EvokerException) throw (EvokerException) e.getCause();
            throw new EvokerException("download failed: " + e.getCause(), e.getCause());
        }
    }

    /** Tells progress how big the files are that wait for their download, for the time left. Goes on without it. */
    private void sizes(List<String> waiting) {
        ExecutorService pool = Http.threads(SIZES_AT_ONCE);
        waiting.forEach(label -> pool.execute(() -> {
            String url = unsized.remove(label);
            if (url == null) return; // its download has started, or nobody wants to know anymore
            try {
                long length = http.length(url);
                if (length >= 0) progress.expect(label, length);
            } catch (RateLimitedException e) {
                unsized.clear(); // leave what the upstream allows to the downloads
            } catch (RuntimeException e) {
                // an average one, then
            }
        }));
        pool.shutdown();
    }

    private Http.Fetched download(String label, String url, Path folder, String algo) {
        unsized.remove(label);
        Main.step("downloading " + label);
        try (Progress.Download download = progress.file(label)) {
            while (true) {
                try {
                    return http.download(url, folder, algo, null, download);
                } catch (RateLimitedException e) {
                    pause(e);
                }
            }
        }
    }

    /** Waits as long as a busy upstream asks; or throws e, when that would keep the install waiting too long. */
    private void pause(RateLimitedException e) {
        long seconds = Math.max(1, e.seconds), waited;
        synchronized (this) {
            if (limitedSince == null) {
                limitedSince = System.nanoTime();
                if (TimeUnit.SECONDS.toNanos(seconds) <= PATIENCE) Main.warn(e.getMessage() + "; trying again");
            }
            waited = System.nanoTime() - limitedSince;
        }
        if (waited + TimeUnit.SECONDS.toNanos(seconds) > PATIENCE) throw e;
        try {
            TimeUnit.SECONDS.sleep(seconds);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new EvokerException("interrupted", interrupted);
        }
    }

    /** Http.hash, remembered until this installer replaces the file. */
    String hash(Path file, String algo) {
        String known = hashes.get(file);
        if (known == null || !known.startsWith(Http.hash(algo, ""))) hashes.put(file, known = Http.hash(file, algo));
        return known;
    }

    private static String label(String key, Lock.Entry entry) {
        return entry.version() == null ? key : key + " " + entry.version();
    }

    /**
     * Makes target hold the file at url, and returns its hash (lock format).
     * <p>
     * With a hash: a matching file on disk is kept without downloading, and a download that doesn't match
     * (the upstream file changed) is never installed: a warning, and whatever is there stays. Without one,
     * whatever url serves is installed and its sha256 returned, for the caller to pin.
     */
    String fetch(String label, String url, Path target, String hash) {
        String algo = hash == null ? "SHA-256" : Http.algo(hash);
        if (hash != null && Files.exists(target) && hash.equals(hash(target, algo))) return hash;
        FutureTask<Http.Fetched> task = ahead.remove(url + " " + hash);
        Http.Fetched fetched = task == null ? download(label, url, target.getParent(), algo) : result(task);
        try {
            if (hash != null && !hash.equals(fetched.hash())) {
                Main.warn(label + ": download does not match " + Lock.FILE + " (upstream file changed?), "
                        + (Files.exists(target) ? "keeping the existing file" : "not installing it"));
                return hash;
            }
            hashes.remove(target);
            Files.move(fetched.file(), target, StandardCopyOption.REPLACE_EXISTING);
            return fetched.hash();
        } catch (IOException e) {
            throw new EvokerException("cannot write " + target + ": " + e.getMessage(), e);
        } finally {
            Http.deleteQuietly(fetched.file());
        }
    }

    /** Where a server keeps entries of a type. Resource packs aren't stored (server.properties points at their URL): null. */
    Path folder(String type, String levelName) {
        switch (type) {
            case "mod":
                return dir.resolve("mods");
            case "plugin":
                return dir.resolve("plugins");
            case "datapack":
                return dir.resolve(levelName).resolve("datapacks");
            default:
                return null;
        }
    }

    /** What installing entries needs to know about the files that are there. */
    static final class Placed {
        private final Path dir;
        private final Set<String> before;
        private final Map<String, String> oldNames;
        /** The files that hold the entries now, relative to the folder: what to remember as evoker's. */
        final Set<String> files = new TreeSet<>();
        /** File name → key, for messages. */
        final Map<String, String> keys = new HashMap<>();

        /** before: the files evoker installed earlier, for the entries in installed. */
        Placed(Path dir, Collection<String> before, Lock installed) {
            this.dir = dir;
            this.before = new HashSet<>(before);
            this.oldNames = FileNames.of(installed);
        }

        private String relative(Path path) {
            return dir.relativize(path).toString().replace('\\', '/');
        }

        private boolean ours(Path path) {
            return before.contains(relative(path));
        }

        /** Where the entry is now, or null: under its name then, or the one older evokers gave it. */
        private Path previous(String key, Lock.Entry entry, Path folder) {
            for (String name : new String[] {oldNames.get(key), FileNames.plain(key, entry)}) {
                if (name == null) continue;
                Path path = Overrides.inside(folder, name);
                if (ours(path) && !files.contains(relative(path)) && Files.exists(path)) return path;
            }
            return null;
        }
    }

    /**
     * Makes folder hold the entry, as name, and returns its file. A file evoker has under another name is renamed, or
     * replaced once the new one is there: if that can't be downloaded, the old one stays. A different file with that
     * name that isn't evoker's is left alone, and the entry gets its plain name.
     */
    Path place(String key, Lock.Entry entry, Path folder, String name, Placed placed, BiConsumer<String, String> renamed) {
        Path target = Overrides.inside(folder, name), plain = Overrides.inside(folder, FileNames.plain(key, entry));
        if (!target.equals(plain) && !placed.ours(target) && Files.exists(target) && !holds(target, entry)) {
            Main.warn(target + " is there already and isn't evoker's; installing " + key + " as " + plain.getFileName());
            target = plain;
        }
        Path previous = placed.previous(key, entry, folder);
        try {
            if (previous != null && !Files.exists(target) && holds(previous, entry)) {
                hashes.remove(previous);
                Files.move(previous, target);
            } else {
                fetch(label(key, entry), entry.url(), target, entry.hash());
            }
        } catch (EvokerException | IOException e) {
            Main.warn(e.getMessage() + "; keeping what is installed");
        }
        Path now = previous != null && !Files.exists(target) ? previous : target;
        if (previous != null && !previous.equals(now)) renamed.accept(previous.getFileName().toString(), now.getFileName().toString());
        placed.files.add(placed.relative(now));
        placed.keys.put(now.getFileName().toString(), key);
        return now;
    }

    private boolean holds(Path file, Lock.Entry entry) {
        return entry.hash() != null && entry.hash().equals(hash(file, Http.algo(entry.hash())));
    }

    /** The world folder, from server.properties (Minecraft's default is "world"). */
    String levelName() {
        String name = load().getProperty("level-name", "").trim();
        return name.isEmpty() ? "world" : name;
    }

    void delete(String label, Path file) {
        try {
            if (Files.deleteIfExists(file)) Main.log("deleted " + dir.relativize(file) + " (" + label + ")");
        } catch (IOException e) {
            Main.warn("cannot delete " + file + ": " + e.getMessage());
        }
    }

    /** Sets the given keys in server.properties, leaving every other key alone. Writes only on change. */
    void properties(Map<String, String> wanted) {
        Properties props = load();
        if (wanted.entrySet().stream().allMatch(e -> e.getValue().equals(props.getProperty(e.getKey())))) return;
        wanted.forEach(props::setProperty);
        Path file = dir.resolve("server.properties");
        try (OutputStream out = Files.newOutputStream(file)) {
            props.store(out, "Minecraft server properties");
        } catch (IOException e) {
            throw new EvokerException("cannot update " + file + ": " + e.getMessage(), e);
        }
    }

    private Properties load() {
        Path file = dir.resolve("server.properties");
        Properties props = new Properties();
        if (!Files.exists(file)) return props;
        try (InputStream in = Files.newInputStream(file)) {
            props.load(in);
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
        return props;
    }

    boolean eulaAccepted() {
        Path file = dir.resolve("eula.txt");
        try {
            return Files.exists(file) && Compat.readString(file).contains("eula=true");
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    void acceptEula() {
        Path file = dir.resolve("eula.txt");
        try {
            Compat.writeString(file, "# Accepted with evoker server install (https://aka.ms/MinecraftEULA)\n"
                    + "# evoker only writes this file. You, the server owner, remain responsible for following the\n"
                    + "# Minecraft EULA and the Minecraft Usage Guidelines (https://www.minecraft.net/en-us/usage-guidelines).\n"
                    + "eula=true\n");
        } catch (IOException e) {
            throw new EvokerException("cannot write " + file + ": " + e.getMessage(), e);
        }
    }
}
