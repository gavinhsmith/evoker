package com.gavinhsmith.evoker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import tools.jackson.databind.JsonNode;

/**
 * A Modrinth modpack (.mrpack, https://support.modrinth.com/en/articles/8802351): a zip with an index and overrides.
 * Read for import, written for export.
 */
record Mrpack(String name, String version, Manifest.Game game, List<PackFile> files, int overrides) {
    /** A file the pack downloads. client / server are its env: required, optional, unsupported, or unknown (packwiz). */
    record PackFile(String path, String sha512, String url, String client, String server) {}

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
            for (var it = z.entries().asIterator(); it.hasNext(); ) {
                ZipEntry e = it.next();
                if (!e.isDirectory() && e.getName().matches("(client-|server-)?overrides/.*")) overrides++;
            }
        } catch (IOException e) {
            throw new EvokerException("cannot read " + zip.getFileName() + ": " + e.getMessage(), e);
        }
        if (index.path("formatVersion").asInt() != 1 || !index.path("game").asString().equals("minecraft")) {
            throw new EvokerException("unsupported .mrpack (formatVersion " + index.path("formatVersion").asInt() + ")");
        }

        JsonNode deps = index.path("dependencies");
        String version = deps.path("minecraft").asString(null);
        if (version == null) throw new EvokerException(".mrpack has no minecraft version");
        Manifest.Game game;
        if (deps.has("fabric-loader")) game = new Manifest.Game(version, "fabric", deps.path("fabric-loader").asString());
        else if (deps.has("quilt-loader")) game = new Manifest.Game(version, "quilt", deps.path("quilt-loader").asString());
        else if (deps.has("neoforge")) game = new Manifest.Game(version, "neoforge", deps.path("neoforge").asString());
        else if (deps.has("forge")) throw new EvokerException("Forge packs aren't supported (evoker runs neoforge, not forge)");
        else game = new Manifest.Game(version, "vanilla", null);

        var files = new ArrayList<PackFile>();
        for (JsonNode f : index.path("files")) {
            files.add(new PackFile(f.path("path").asString(), f.path("hashes").path("sha512").asString(),
                    f.path("downloads").path(0).asString(), f.path("env").path("client").asString("required"),
                    f.path("env").path("server").asString("required")));
        }
        return new Mrpack(index.path("name").asString(), index.path("versionId").asString(), game, files, overrides);
    }

    /** Copies overrides/, client-overrides/ and server-overrides/ into a pack folder, as they are. */
    static void extractOverrides(Path zip, Path pack) {
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (var it = z.entries().asIterator(); it.hasNext(); ) {
                ZipEntry e = it.next();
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

    private record Index(int formatVersion, String game, String versionId, String name, List<IndexFile> files,
                         Map<String, String> dependencies) {}

    private record IndexFile(String path, Map<String, String> hashes, Map<String, String> env, List<String> downloads,
                             long fileSize) {}

    /** mrpack / packwiz names for a loader's version; null for vanilla. */
    static String loaderKey(String loader, boolean packwiz) {
        return switch (loader) {
            case "fabric" -> packwiz ? "fabric" : "fabric-loader";
            case "quilt" -> packwiz ? "quilt" : "quilt-loader";
            case "neoforge" -> "neoforge";
            default -> null;
        };
    }

    /** The lock's entries a game folder holds (mods, resource packs, shaders): key → path. Warns about the rest. */
    static Map<String, String> exported(Lock lock) {
        var paths = new TreeMap<String, String>();
        var skipped = new ArrayList<String>();
        lock.content().forEach((key, e) -> {
            String path = PrismInstance.gamePath(key, e);
            if (path == null) skipped.add(key);
            else paths.put(key, path);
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
        var files = new ArrayList<IndexFile>();
        for (var exported : exported(lock).entrySet()) {
            String key = exported.getKey();
            Lock.Entry e = lock.content().get(key);
            Main.log("hashing " + key);
            Http.Fetched f = http.download(e.url(), temp, Http.algo(e.hash()));
            try {
                if (!e.hash().equals(f.hash())) {
                    throw new EvokerException(key + ": download does not match " + Lock.FILE + " (upstream file changed?)");
                }
                var hashes = new LinkedHashMap<String, String>();
                hashes.put("sha1", f.sha1());
                hashes.put("sha512", Http.hash(f.file(), "SHA-512").substring("sha512:".length()));
                var env = new LinkedHashMap<String, String>();
                env.put("client", !e.sides().contains("client") ? "unsupported"
                        : Boolean.TRUE.equals(e.optional()) ? "optional" : "required");
                env.put("server", e.sides().contains("server") ? "required" : "unsupported");
                files.add(new IndexFile(exported.getValue(), hashes, env, List.of(e.url()), Files.size(f.file())));
            } catch (IOException ex) {
                throw new EvokerException("cannot read " + f.file() + ": " + ex.getMessage(), ex);
            } finally {
                Http.deleteQuietly(f.file());
            }
        }
        var dependencies = new LinkedHashMap<String, String>();
        dependencies.put("minecraft", lock.game().version());
        String loader = loaderKey(lock.game().loader(), false);
        if (loader != null) dependencies.put(loader, lock.game().build());

        var entries = new TreeMap<String, byte[]>();
        var index = new Index(1, "minecraft", versionId(pack), manifest.name(), files, dependencies);
        entries.put("modrinth.index.json", (Json.MAPPER.writeValueAsString(index) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        lock.overrideFiles().keySet().forEach(path -> entries.put(path, Main.read(Overrides.inside(pack, path))));
        Main.writeZip(out, entries);
    }
}
