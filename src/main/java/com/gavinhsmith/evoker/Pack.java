package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.beans.ConstructorProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** A published pack, as servers and clients fetch it: evoker.json, evoker.lock, and maybe an icon and messages. */
final class Pack extends Value {
    private final Manifest manifest;
    private final Lock lock;

    Pack(Manifest manifest, Lock lock) {
        this.manifest = manifest;
        this.lock = lock;
    }

    Manifest manifest() {
        return manifest;
    }

    Lock lock() {
        return lock;
    }

    @Override
    Object[] values() {
        return new Object[] {manifest, lock};
    }

    /** Where a pack comes from: a pack URL or a local pack folder; either may be a .zip of the pack folder. */
    static final class Source extends Value {
        private final String url;
        private final String path;

        @ConstructorProperties({"url", "path"})
        Source(String url, String path) {
            this.url = url;
            this.path = path;
        }

        String url() {
            return url;
        }

        String path() {
            return path;
        }

        @Override
        Object[] values() {
            return new Object[] {url, path};
        }

        /** A URL or path ending in evoker.json means its folder. */
        static Source of(String url, String path) {
            if (url != null) {
                if (url.endsWith(".zip")) return new Source(url, null);
                if (url.endsWith("/" + Manifest.FILE)) url = url.substring(0, url.length() - Manifest.FILE.length());
                return new Source(url.endsWith("/") ? url : url + "/", null);
            }
            Path p = Paths.get(path).toAbsolutePath().normalize();
            if (path.endsWith(".zip")) return new Source(null, p.toString());
            if (p.getFileName() != null && p.getFileName().toString().equals(Manifest.FILE)) p = p.getParent();
            return new Source(null, p.toString());
        }

        boolean isZip() {
            return toString().endsWith(".zip");
        }

        /**
         * The zip: the local file, or the URL's, downloaded once per run. With an etag, null when the server answers
         * that the zip hasn't changed since.
         */
        private Zip zip(Http http, String etag) {
            Zip zip = http.zips.get(toString());
            if (zip != null) return zip;
            if (url != null) {
                Http.Fetched f = http.download(url, tempDir(), null, etag, Progress.Download.NONE);
                if (f == null) return null;
                zip = new Zip(f.file(), Http.hash("SHA-256", f.sha256()), f.etag());
            } else {
                if (!Files.isRegularFile(Paths.get(path))) throw new EvokerException("no pack zip at " + path);
                zip = new Zip(Paths.get(path), Http.hash(Paths.get(path), "SHA-256"), null);
            }
            http.zips.put(toString(), zip);
            return zip;
        }

        /** This source as a folder to read files from: a zip is unpacked once per run. */
        Source local(Http http) {
            if (!isZip()) return this;
            return new Source(null, http.unpacked.computeIfAbsent(toString(), k -> unzip(zip(http, null).file(), this).toString()));
        }

        /**
         * Unpacks a zipped pack into a temp folder and returns the folder holding evoker.json: the zip's root, or its
         * one top folder (as in GitHub's source zips).
         */
        private static Path unzip(Path zip, Source source) {
            Path root = tempDir();
            try (ZipFile z = new ZipFile(zip.toFile())) {
                for (ZipEntry e : Collections.list(z.entries())) {
                    if (e.isDirectory()) continue;
                    Path target = Overrides.inside(root, e.getName());
                    Files.createDirectories(target.getParent());
                    try (InputStream in = z.getInputStream(e)) {
                        Files.copy(in, target);
                    }
                }
                if (Files.exists(root.resolve(Manifest.FILE))) return root;
                try (Stream<Path> top = Files.list(root)) {
                    List<Path> dirs = top.collect(Collectors.toList());
                    if (dirs.size() == 1 && Files.exists(dirs.get(0).resolve(Manifest.FILE))) return dirs.get(0);
                }
                throw new EvokerException("no " + Manifest.FILE + " in " + source);
            } catch (IOException e) {
                throw new EvokerException("cannot unpack " + source + ": " + e.getMessage(), e);
            }
        }

        /** A temp folder, deleted when evoker exits. */
        static Path tempDir() {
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
    static final class Icon extends Value {
        private final byte[] data;
        private final String extension;

        Icon(byte[] data, String extension) {
            this.data = data;
            this.extension = extension;
        }

        byte[] data() {
            return data;
        }

        String extension() {
            return extension;
        }

        @Override
        Object[] values() {
            return new Object[] {data, extension};
        }
    }

    /** A zipped pack: its local file, SHA-256 (lock format) and, for a URL, the server's ETag (or null). */
    static final class Zip extends Value {
        private final Path file;
        private final String sha256;
        private final String etag;

        @ConstructorProperties({"file", "sha256", "etag"})
        Zip(Path file, String sha256, String etag) {
            this.file = file;
            this.sha256 = sha256;
            this.etag = etag;
        }

        Path file() {
            return file;
        }

        String sha256() {
            return sha256;
        }

        String etag() {
            return etag;
        }

        @Override
        Object[] values() {
            return new Object[] {file, sha256, etag};
        }
    }

    /** Where an install keeps the hash and ETag of the zip its pack came from. */
    static final String ZIP_STATE = "pack-zip.json";

    /**
     * fetch, for an update of what is installed in state: a zipped pack that hasn't changed since it was installed
     * (the server answers so to its ETag, or its hash is the same) is the installed pack, and isn't unpacked.
     */
    static Pack fetch(Http http, Source source, Path state) {
        Path saved = state.resolve(ZIP_STATE);
        if (source.isZip() && Files.exists(saved) && Files.exists(state.resolve(Lock.FILE))) {
            Zip before;
            try {
                before = Json.MAPPER.readValue(saved.toFile(), Zip.class);
            } catch (IOException e) {
                return fetch(http, source);
            }
            Zip now = source.zip(http, before.etag());
            if (now == null || now.sha256().equals(before.sha256())) return new Pack(Manifest.read(state), Lock.read(state));
        }
        return fetch(http, source);
    }

    /** Remembers the zip this run read the pack from, once its lock is in state (see fetch). */
    static void saveZip(Http http, Source source, Path state) {
        Zip zip = http.zips.get(source.toString());
        if (zip != null) DataFixer.write(state.resolve(ZIP_STATE), new Zip(null, zip.sha256(), zip.etag()));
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
        Path pack = Paths.get(source.path());
        if (!Files.exists(pack.resolve(Lock.FILE))) throw new EvokerException("the pack in " + pack + " has no " + Lock.FILE);
        return new Pack(Manifest.read(pack), Lock.read(pack));
    }

    /** What players read, in Markdown: the first before the pack is installed, the second with an update. */
    static final String README = "README.md", UPDATE = "UPDATE.md";

    /** The files of a pack besides evoker.json, evoker.lock and its overrides; all optional. */
    static final List<String> EXTRAS = listOf("icon.png", "icon.jpg", README, UPDATE);

    /** README or UPDATE next to evoker.json, or null: missing, empty or, with a warning, unreadable. */
    static String text(Http http, Source source, String name) {
        try {
            byte[] data = file(http, source.local(http), name);
            String text = data == null ? "" : new String(data, StandardCharsets.UTF_8).trim();
            return text.isEmpty() ? null : text;
        } catch (EvokerException e) {
            Main.warn("cannot read the pack's " + name + " (" + e.getMessage() + ")");
            return null;
        }
    }

    /** The bytes of a file next to evoker.json, or null if there is none. */
    private static byte[] file(Http http, Source source, String name) {
        if (source.url() != null) return http.bytesOrNull(source.url() + name);
        Path file = Paths.get(source.path(), name);
        try {
            return Files.exists(file) ? Files.readAllBytes(file) : null;
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** icon.png or icon.jpg next to evoker.json, or null. */
    static Icon icon(Http http, Source source) {
        source = source.local(http);
        for (String extension : listOf("png", "jpg")) {
            byte[] data = file(http, source, "icon." + extension);
            if (data != null) return new Icon(data, extension);
        }
        return null;
    }
}
