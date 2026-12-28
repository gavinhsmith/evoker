package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * A Modrinth modpack (.mrpack, https://support.modrinth.com/en/articles/8802351): a zip with an index and overrides.
 * Read for import, written for export.
 */
final class Mrpack extends Value {
    private final String name;
    private final String author;
    private final String description;
    private final String version;
    private final Manifest.Game game;
    private final List<PackFile> files;
    private final int overrides;

    /** author and description are null where the pack doesn't say. */
    Mrpack(String name, String author, String description, String version, Manifest.Game game, List<PackFile> files,
            int overrides) {
        this.name = name;
        this.author = author;
        this.description = description;
        this.version = version;
        this.game = game;
        this.files = files;
        this.overrides = overrides;
    }

    String name() {
        return name;
    }

    String author() {
        return author;
    }

    String description() {
        return description;
    }

    String version() {
        return version;
    }

    Manifest.Game game() {
        return game;
    }

    List<PackFile> files() {
        return files;
    }

    int overrides() {
        return overrides;
    }

    @Override
    Object[] values() {
        return new Object[] {name, author, description, version, game, files, overrides};
    }

    /** A file the pack downloads. client / server are its env: required, optional, unsupported, or unknown (packwiz). */
    static final class PackFile extends Value {
        private final String path;
        private final String sha512;
        private final String url;
        private final String client;
        private final String server;

        PackFile(String path, String sha512, String url, String client, String server) {
            this.path = path;
            this.sha512 = sha512;
            this.url = url;
            this.client = client;
            this.server = server;
        }

        String path() {
            return path;
        }

        String sha512() {
            return sha512;
        }

        String url() {
            return url;
        }

        String client() {
            return client;
        }

        String server() {
            return server;
        }

        @Override
        Object[] values() {
            return new Object[] {path, sha512, url, client, server};
        }
    }

    /** Reads modrinth.index.json, and counts the override files. */
    static Mrpack read(Path zip) {
        JsonNode index;
        int overrides = 0;
        try (ZipFile z = new ZipFile(zip.toFile())) {
            ZipEntry entry = z.getEntry("modrinth.index.json");
            if (entry == null) throw new EvokerException(zip.getFileName() + " is not a .mrpack (no modrinth.index.json)");
            try (InputStream in = z.getInputStream(entry)) {
                index = Json.MAPPER.readTree(in);
            }
            for (ZipEntry e : Collections.list(z.entries())) {
                if (!e.isDirectory() && e.getName().matches("(client-|server-)?overrides/.*")) overrides++;
            }
        } catch (IOException e) {
            throw new EvokerException("cannot read " + zip.getFileName() + ": " + e.getMessage(), e);
        }
        if (index.path("formatVersion").asInt() != 1 || !index.path("game").asText("").equals("minecraft")) {
            throw new EvokerException("unsupported .mrpack (formatVersion " + index.path("formatVersion").asInt() + ")");
        }

        JsonNode deps = index.path("dependencies");
        String version = deps.path("minecraft").asText(null);
        if (version == null) throw new EvokerException(".mrpack has no minecraft version");
        Manifest.Game game;
        if (deps.has("fabric-loader")) game = new Manifest.Game(version, "fabric", deps.path("fabric-loader").asText(""));
        else if (deps.has("quilt-loader")) game = new Manifest.Game(version, "quilt", deps.path("quilt-loader").asText(""));
        else if (deps.has("neoforge")) game = new Manifest.Game(version, "neoforge", deps.path("neoforge").asText(""));
        else if (deps.has("forge")) throw new EvokerException("Forge packs aren't supported (evoker runs neoforge, not forge)");
        else game = new Manifest.Game(version, "vanilla", null);

        List<PackFile> files = new ArrayList<>();
        for (JsonNode f : index.path("files")) {
            files.add(new PackFile(f.path("path").asText(""), f.path("hashes").path("sha512").asText(""),
                    f.path("downloads").path(0).asText(""), f.path("env").path("client").asText("required"),
                    f.path("env").path("server").asText("required")));
        }
        return new Mrpack(index.path("name").asText(""), null, index.path("summary").asText(null), index.path("versionId").asText(""),
                game, files, overrides);
    }

    /** Copies overrides/, client-overrides/ and server-overrides/ into a pack folder, as they are. */
    static void extractOverrides(Path zip, Path pack) {
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) {
                if (e.isDirectory() || !e.getName().matches("(client-|server-)?overrides/.*")) continue;
                Path target = Overrides.inside(pack, e.getName());
                Files.createDirectories(target.getParent());
                try (InputStream in = z.getInputStream(e)) {
                    Files.copy(in, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            throw new EvokerException("cannot extract " + zip.getFileName() + ": " + e.getMessage(), e);
        }
    }

    private static final class Index extends Value {
        private final int formatVersion;
        private final String game;
        private final String versionId;
        private final String name;
        private final String summary;
        private final List<IndexFile> files;
        private final Map<String, String> dependencies;

        Index(int formatVersion, String game, String versionId, String name, String summary, List<IndexFile> files,
                Map<String, String> dependencies) {
            this.formatVersion = formatVersion;
            this.game = game;
            this.versionId = versionId;
            this.name = name;
            this.summary = summary;
            this.files = files;
            this.dependencies = dependencies;
        }

        int formatVersion() {
            return formatVersion;
        }

        String game() {
            return game;
        }

        String versionId() {
            return versionId;
        }

        String name() {
            return name;
        }

        String summary() {
            return summary;
        }

        List<IndexFile> files() {
            return files;
        }

        Map<String, String> dependencies() {
            return dependencies;
        }

        @Override
        Object[] values() {
            return new Object[] {formatVersion, game, versionId, name, summary, files, dependencies};
        }
    }

    private static final class IndexFile extends Value {
        private final String path;
        private final Map<String, String> hashes;
        private final Map<String, String> env;
        private final List<String> downloads;
        private final long fileSize;

        IndexFile(String path, Map<String, String> hashes, Map<String, String> env, List<String> downloads,
                long fileSize) {
            this.path = path;
            this.hashes = hashes;
            this.env = env;
            this.downloads = downloads;
            this.fileSize = fileSize;
        }

        String path() {
            return path;
        }

        Map<String, String> hashes() {
            return hashes;
        }

        Map<String, String> env() {
            return env;
        }

        List<String> downloads() {
            return downloads;
        }

        long fileSize() {
            return fileSize;
        }

        @Override
        Object[] values() {
            return new Object[] {path, hashes, env, downloads, fileSize};
        }
    }

    /** mrpack / packwiz names for a loader's version; null for vanilla. */
    static String loaderKey(String loader, boolean packwiz) {
        switch (loader) {
            case "fabric":
                return packwiz ? "fabric" : "fabric-loader";
            case "quilt":
                return packwiz ? "quilt" : "quilt-loader";
            case "neoforge":
                return "neoforge";
            default:
                return null;
        }
    }

    /** The lock's entries a game folder holds (mods, resource packs, shaders): key → path. Warns about the rest. */
    static Map<String, String> exported(Lock lock) {
        TreeMap<String, String> paths = new TreeMap<>();
        Map<String, String> names = FileNames.of(lock);
        List<String> skipped = new ArrayList<>();
        lock.content().forEach((key, e) -> {
            String folder = PrismInstance.folder(e.type());
            if (folder == null) skipped.add(key);
            else paths.put(key, folder + "/" + names.get(key));
        });
        if (!skipped.isEmpty()) Main.warn("leaving out " + skipped + ": plugins and data packs have no place in a modpack");
        return paths;
    }

    /** A version for an exported pack: the start of evoker.lock's sha256, so it changes exactly when the lock does. */
    static String versionId(Path pack) {
        return Http.hash(pack.resolve(Lock.FILE), "SHA-256").substring("sha256:".length(), "sha256:".length() + 8);
    }

    /**
     * Writes the pack as a .mrpack: every file downloaded once (to temp) for the hashes and size the index needs, and
     * checked against the lock; the override folders as they are (the .mrpack uses the same names).
     */
    static void write(Http http, Path pack, Manifest manifest, Lock lock, Path out, Path temp) {
        List<IndexFile> files = new ArrayList<>();
        for (Map.Entry<String, String> exported : exported(lock).entrySet()) {
            String key = exported.getKey();
            Lock.Entry e = lock.content().get(key);
            Main.step("hashing " + key);
            Http.Fetched f = http.download(e.url(), temp, Http.algo(e.hash()));
            try {
                if (!e.hash().equals(f.hash())) {
                    throw new EvokerException(key + ": download does not match " + Lock.FILE + " (upstream file changed?)");
                }
                Map<String, String> hashes = new LinkedHashMap<>();
                hashes.put("sha1", f.sha1());
                hashes.put("sha512", Http.hash(f.file(), "SHA-512").substring("sha512:".length()));
                Map<String, String> env = new LinkedHashMap<>();
                env.put("client", !e.sides().contains("client") ? "unsupported"
                        : Boolean.TRUE.equals(e.optional()) ? "optional" : "required");
                env.put("server", e.sides().contains("server") ? "required" : "unsupported");
                files.add(new IndexFile(exported.getValue(), hashes, env, listOf(e.url()), Files.size(f.file())));
            } catch (IOException ex) {
                throw new EvokerException("cannot read " + f.file() + ": " + ex.getMessage(), ex);
            } finally {
                Http.deleteQuietly(f.file());
            }
        }
        Map<String, String> dependencies = new LinkedHashMap<>();
        dependencies.put("minecraft", lock.game().version());
        String loader = loaderKey(lock.game().loader(), false);
        if (loader != null) dependencies.put(loader, lock.game().build());

        TreeMap<String, byte[]> entries = new TreeMap<>();
        Index index = new Index(1, "minecraft", versionId(pack), manifest.name(), manifest.description(), files, dependencies);
        entries.put("modrinth.index.json", (Json.string(index) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        lock.overrideFiles().keySet().forEach(path -> entries.put(path, Main.read(Overrides.inside(pack, path))));
        Main.writeZip(out, entries);
    }
}
