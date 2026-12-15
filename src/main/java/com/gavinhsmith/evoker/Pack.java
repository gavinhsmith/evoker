package com.gavinhsmith.evoker;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import tools.jackson.databind.JsonNode;

/** A published pack, as servers and clients fetch it: evoker.json, evoker.lock and maybe an icon. */
record Pack(Manifest manifest, Lock lock) {
    /** Where a pack comes from: a pack URL or a local pack folder; either may be a .zip of the pack folder. */
    record Source(String url, String path) {
        /** A URL or path ending in evoker.json means its folder. */
        static Source of(String url, String path) {
            if (url != null) {
                if (url.endsWith(".zip")) return new Source(url, null);
                if (url.endsWith("/" + Manifest.FILE)) url = url.substring(0, url.length() - Manifest.FILE.length());
                return new Source(url.endsWith("/") ? url : url + "/", null);
            }
            Path p = Path.of(path).toAbsolutePath().normalize();
            if (path.endsWith(".zip")) return new Source(null, p.toString());
            if (p.getFileName() != null && p.getFileName().toString().equals(Manifest.FILE)) p = p.getParent();
            return new Source(null, p.toString());
        }

        boolean zip() {
            return toString().endsWith(".zip");
        }

        /** The zip's file: the local zip, or the URL's, downloaded once per run. */
        private Path zipFile(Http http) {
            return http.zips.computeIfAbsent(toString(), k -> {
                if (url != null) return http.download(url, tempDir(), null).file();
                if (!Files.isRegularFile(Path.of(path))) throw new EvokerException("no pack zip at " + path);
                return Path.of(path);
            });
        }

        /** This source as a folder to read files from: a zip is unpacked once per run. */
        Source local(Http http) {
            if (!zip()) return this;
            return new Source(null, http.unpacked.computeIfAbsent(toString(), k -> unzip(zipFile(http), this).toString()));
        }

        /**
         * Unpacks a zipped pack into a temp folder and returns the folder holding evoker.json: the zip's root, or its
         * one top folder (as in GitHub's source zips).
         */
        private static Path unzip(Path zip, Source source) {
            Path root = tempDir();
            try (ZipFile z = new ZipFile(zip.toFile())) {
                for (var it = z.entries().asIterator(); it.hasNext(); ) {
                    var e = it.next();
                    if (e.isDirectory()) continue;
                    Path target = Overrides.inside(root, e.getName());
                    Files.createDirectories(target.getParent());
                    try (var in = z.getInputStream(e)) {
                        Files.copy(in, target);
                    }
                }
                if (Files.exists(root.resolve(Manifest.FILE))) return root;
                try (Stream<Path> top = Files.list(root)) {
                    List<Path> dirs = top.toList();
                    if (dirs.size() == 1 && Files.exists(dirs.get(0).resolve(Manifest.FILE))) return dirs.get(0);
                }
                throw new EvokerException("no " + Manifest.FILE + " in " + source);
            } catch (IOException e) {
                throw new EvokerException("cannot unpack " + source + ": " + e.getMessage(), e);
            }
        }

        /** A temp folder, deleted when evoker exits. */
        private static Path tempDir() {
            try {
                Path dir = Files.createTempDirectory("evoker-pack-");
                Runtime.getRuntime().addShutdownHook(new Thread(() -> deleteTree(dir)));
                return dir;
            } catch (IOException e) {
                throw new EvokerException("cannot create a temp folder: " + e.getMessage(), e);
            }
        }

        private static void deleteTree(Path dir) {
            try (Stream<Path> files = Files.walk(dir)) {
                files.sorted(Comparator.reverseOrder()).forEach(Http::deleteQuietly);
            } catch (IOException ignored) {
                // a temp folder; the OS cleans it up eventually
            }
        }

        @Override
        public String toString() {
            return url != null ? url : path;
        }
    }

    /** A pack icon: its bytes and extension. */
    record Icon(byte[] data, String extension) {}

    /** Where an install keeps the SHA-256 of the zip its pack came from. */
    static final String ZIP_HASH = "pack-zip.sha256";

    /**
     * fetch, for an update of what is installed in state: a zipped pack whose hash hasn't changed since it was
     * installed is the installed pack, and isn't unpacked.
     */
    static Pack fetch(Http http, Source source, Path state) {
        if (source.zip()) {
            String hash = Http.hash(source.zipFile(http), "SHA-256");
            try {
                if (Files.exists(state.resolve(Lock.FILE)) && hash.equals(Files.readString(state.resolve(ZIP_HASH)).strip())) {
                    return new Pack(Manifest.read(state), Lock.read(state));
                }
            } catch (IOException e) {
                // no hash saved yet: unpack it
            }
        }
        return fetch(http, source);
    }

    /** Remembers the hash of the zip this run read the pack from, once its lock is in state (see fetch). */
    static void saveZipHash(Http http, Source source, Path state) {
        Path zip = http.zips.get(source.toString());
        if (zip == null) return;
        try {
            Files.writeString(state.resolve(ZIP_HASH), Http.hash(zip, "SHA-256") + "\n");
        } catch (IOException e) {
            throw new EvokerException("cannot write " + state.resolve(ZIP_HASH) + ": " + e.getMessage(), e);
        }
    }

    /** Fetches evoker.json and evoker.lock; a pack without a lock can't be installed. */
    static Pack fetch(Http http, Source source) {
        source = source.local(http);
        if (source.url() != null) {
            JsonNode manifest = http.jsonOrNull(source.url() + Manifest.FILE);
            if (manifest == null) throw new EvokerException("no " + Manifest.FILE + " at " + source.url());
            JsonNode lock = http.jsonOrNull(source.url() + Lock.FILE);
            if (lock == null) throw new EvokerException("the pack at " + source.url() + " has no " + Lock.FILE);
            return new Pack(Manifest.of(manifest, source.url() + Manifest.FILE), Lock.of(lock, source.url() + Lock.FILE));
        }
        Path pack = Path.of(source.path());
        if (!Files.exists(pack.resolve(Lock.FILE))) throw new EvokerException("the pack in " + pack + " has no " + Lock.FILE);
        return new Pack(Manifest.read(pack), Lock.read(pack));
    }

    /** icon.png or icon.jpg next to evoker.json, or null. */
    static Icon icon(Http http, Source source) {
        source = source.local(http);
        for (String extension : List.of("png", "jpg")) {
            byte[] data;
            if (source.url() != null) {
                data = http.bytesOrNull(source.url() + "icon." + extension);
            } else {
                Path file = Path.of(source.path(), "icon." + extension);
                try {
                    data = Files.exists(file) ? Files.readAllBytes(file) : null;
                } catch (IOException e) {
                    throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
                }
            }
            if (data != null) return new Icon(data, extension);
        }
        return null;
    }
}
