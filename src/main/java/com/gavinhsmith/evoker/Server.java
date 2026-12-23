package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/** Resolves and launches each server software. */
final class Server {
    /** A resolved server download. algo/hash are the upstream's own checksum, if it publishes one. */
    static final class Resolved extends Value {
        private final String build;
        private final String url;
        private final String algo;
        private final String hash;

        Resolved(String build, String url, String algo, String hash) {
            this.build = build;
            this.url = url;
            this.algo = algo;
            this.hash = hash;
        }

        String build() {
            return build;
        }

        String url() {
            return url;
        }

        String algo() {
            return algo;
        }

        String hash() {
            return hash;
        }

        @Override
        Object[] values() {
            return new Object[] {build, url, algo, hash};
        }
    }

    private final Http http;
    private final Apis apis;

    Server(Http http, Apis apis) {
        this.http = http;
        this.apis = apis;
    }

    /** The exact build (null for vanilla) and the server download for a game version and loader. */
    Resolved resolve(Manifest.Game game) {
        switch (game.loader()) {
            case "vanilla":
                return vanilla(game.version());
            case "paper":
                return paper(game.version(), game.build());
            case "purpur":
                return purpur(game.version(), game.build());
            case "fabric":
                return fabric(game.version(), game.build());
            case "quilt":
                return quilt(game.version(), game.build());
            case "neoforge":
                return neoforge(game.version(), game.build());
            case "spigot":
                return spigot(game.version(), game.build());
            default:
                throw new EvokerException("unknown loader: " + game.loader());
        }
    }

    /**
     * The jar evoker downloads: the server itself, or for quilt/neoforge/spigot the installer that builds it.
     * Fabric's launcher and the Quilt installer put vanilla into server.jar themselves.
     */
    static String jarName(String software) {
        switch (software) {
            case "fabric":
                return "fabric-server-launch.jar";
            case "quilt":
                return "quilt-installer.jar";
            case "neoforge":
                return "neoforge-installer.jar";
            case "spigot":
                return "BuildTools.jar";
            default:
                return "server.jar";
        }
    }

    static final String STAMP = ".evoker/installer.stamp";
    static final String INSTALLER_LOG = ".evoker/installer.log";
    static final String BUILDTOOLS_DIR = ".evoker/buildtools";

    /**
     * For installer-based software, runs the installer unless the stamp file says this exact
     * software/version/build (and installer, identified by installerHash) is already installed.
     * Other software needs nothing.
     */
    static void runInstaller(Path dir, String software, String version, String build, String installerHash,
                             String java) {
        Path cwd = dir;
        List<String> args;
        switch (software) {
            case "quilt":
                args = listOf("install", "server", version, build, "--download-server", "--install-dir=.");
                break;
            case "neoforge":
                args = listOf("--installServer", ".");
                break;
            case "spigot":
                // BuildTools clones and compiles in its own folder, then writes server.jar into the server folder.
                cwd = dir.resolve(BUILDTOOLS_DIR);
                args = listOf("--rev", build, "--compile", "spigot", "--output-dir",
                        dir.toAbsolutePath().toString(), "--final-name", "server.jar", "--nogui");
                break;
            default:
                args = null;
                break;
        }
        if (args == null) return;
        String stamp = software + " " + version + " " + build + " " + installerHash;
        Path stampFile = dir.resolve(STAMP);
        try {
            if (Files.exists(stampFile) && Compat.readString(stampFile).equals(stamp)) return;
            Files.createDirectories(cwd);
            List<String> command = new ArrayList<>(listOf(java, "-jar", dir.resolve(jarName(software)).toAbsolutePath().toString()));
            command.addAll(args);
            Main.log("running the " + software + " installer (output also saved to " + INSTALLER_LOG + ")"
                    + (software.equals("spigot") ? "; building spigot takes several minutes" : ""));
            Process p = new ProcessBuilder(command).directory(cwd.toFile()).redirectErrorStream(true).start();
            p.getOutputStream().close(); // installers need no input
            // Show the output live and keep a copy for after it scrolls away.
            try (InputStream in = p.getInputStream(); OutputStream log = Files.newOutputStream(dir.resolve(INSTALLER_LOG))) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) {
                    System.out.write(buf, 0, n);
                    System.out.flush();
                    log.write(buf, 0, n);
                }
            }
            int exit = p.waitFor();
            if (exit != 0) {
                throw new EvokerException(software + " installer failed (exit " + exit + "); see " + INSTALLER_LOG);
            }
            Compat.writeString(stampFile, stamp);
        } catch (IOException e) {
            throw new EvokerException("cannot run the " + software + " installer: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EvokerException("interrupted", e);
        }
    }

    static List<String> command(String software, String build, String java, List<String> jvmArgs, Path dir) {
        List<String> command = new ArrayList<>();
        command.add(java);
        command.addAll(jvmArgs);
        switch (software) {
            case "quilt":
                command.addAll(listOf("-jar", "quilt-server-launch.jar"));
                break;
            case "neoforge": {
                // What NeoForge's own run.sh / run.bat do.
                if (Files.exists(dir.resolve("user_jvm_args.txt"))) command.add("@user_jvm_args.txt");
                String args = System.getProperty("os.name").startsWith("Windows") ? "win_args.txt" : "unix_args.txt";
                command.add("@libraries/net/neoforged/neoforge/" + build + "/" + args);
                break;
            }
            case "spigot":
                command.addAll(listOf("-jar", "server.jar"));
                break;
            default:
                command.addAll(listOf("-jar", jarName(software)));
                break;
        }
        command.add("nogui");
        return command;
    }

    /** The newest Minecraft release, e.g. for evoker create. */
    String latestRelease() {
        return http.json(apis.mojang() + "/mc/game/version_manifest_v2.json").path("latest").path("release").asText("");
    }

    private Resolved vanilla(String version) {
        JsonNode manifest = http.json(apis.mojang() + "/mc/game/version_manifest_v2.json");
        for (JsonNode v : manifest.path("versions")) {
            if (v.path("id").asText("").equals(version)) {
                JsonNode server = http.json(v.path("url").asText("")).path("downloads").path("server");
                if (server.isMissingNode()) throw new EvokerException("vanilla " + version + " has no server jar");
                return new Resolved(null, server.path("url").asText(""), "SHA-1", server.path("sha1").asText(""));
            }
        }
        throw new EvokerException("unknown Minecraft version: " + version);
    }

    private Resolved paper(String version, String build) {
        String base = apis.paper() + "/v3/projects/paper/versions/" + version + "/builds";
        JsonNode chosen;
        if (build.equals("latest")) {
            JsonNode builds = http.jsonOrNull(base);
            if (builds == null || builds.isEmpty()) throw new EvokerException("paper has no builds for " + version);
            chosen = builds.get(0);
            for (JsonNode b : builds) {
                String channel = b.path("channel").asText("");
                if (channel.equals("STABLE") || channel.equals("RECOMMENDED")) {
                    chosen = b;
                    break;
                }
            }
        } else {
            chosen = http.jsonOrNull(base + "/" + build);
            if (chosen == null) throw new EvokerException("paper has no build " + build + " for " + version);
        }
        JsonNode download = chosen.path("downloads").path("server:default");
        return new Resolved(chosen.path("id").asText(""), download.path("url").asText(""),
                "SHA-256", download.path("checksums").path("sha256").asText(""));
    }

    private Resolved purpur(String version, String build) {
        String base = apis.purpur() + "/v2/purpur/" + version;
        if (build.equals("latest")) {
            JsonNode info = http.jsonOrNull(base);
            if (info == null) throw new EvokerException("purpur has no builds for " + version);
            build = info.path("builds").path("latest").asText("");
        }
        JsonNode info = http.jsonOrNull(base + "/" + build);
        if (info == null) throw new EvokerException("purpur has no build " + build + " for " + version);
        return new Resolved(build, base + "/" + build + "/download", "MD5", info.path("md5").asText(""));
    }

    private Resolved fabric(String version, String loader) {
        String base = apis.fabric() + "/v2/versions";
        if (loader.equals("latest")) {
            JsonNode loaders = http.json(base + "/loader/" + version);
            if (loaders.isEmpty()) throw new EvokerException("fabric has no loader for " + version);
            loader = stableOrFirst(loaders.valueStream().map(l -> l.path("loader")).collect(Collectors.toList())).path("version").asText("");
        }
        String installer = stableOrFirst(http.json(base + "/installer").valueStream().collect(Collectors.toList())).path("version").asText("");
        // Fabric publishes no checksum for the launcher jar; evoker's own sha256 still pins it.
        return new Resolved(loader, base + "/loader/" + version + "/" + loader + "/" + installer + "/server/jar",
                null, null);
    }

    /** Quilt: the loader version, installed by the Quilt installer (which also fetches vanilla). */
    private Resolved quilt(String version, String loader) {
        String base = apis.quilt() + "/v3/versions";
        Set<String> available = new HashSet<>();
        http.json(base + "/loader/" + version).forEach(l -> available.add(l.path("loader").path("version").asText("")));
        if (available.isEmpty()) throw new EvokerException("quilt has no loader for " + version);
        if (loader.equals("latest")) {
            // The per-version list is unordered; the global list is newest first.
            String newest = null;
            for (JsonNode l : http.json(base + "/loader")) {
                String v = l.path("version").asText("");
                if (!available.contains(v)) continue;
                if (newest == null) newest = v;
                if (!v.contains("-")) {
                    newest = v;
                    break;
                }
            }
            loader = newest != null ? newest : available.iterator().next();
        }
        // Quilt meta's installer "hashes" don't match the published jar (checked 2026-10), so they aren't verified;
        // evoker's own sha256 still pins the installer in the lock.
        JsonNode installer = http.json(base + "/installer").get(0);
        return new Resolved(loader, installer.path("url").asText(""), null, null);
    }

    /** NeoForge: versions are named after the game version (1.21.4 → 21.4.x, 26.1 → 26.1.0.x). */
    private Resolved neoforge(String version, String build) {
        if (build.equals("latest")) {
            String prefix = neoforgePrefix(version) + ".";
            String newest = null, newestStable = null;
            for (JsonNode v : http.json(apis.neoforge() + "/api/maven/versions/releases/net/neoforged/neoforge")
                    .path("versions")) {
                String name = v.asText("");
                if (!name.startsWith(prefix)) continue;
                newest = name; // oldest first, so the last match is the newest
                if (!name.contains("-")) newestStable = name;
            }
            if (newest == null) throw new EvokerException("neoforge has no version for " + version);
            build = newestStable != null ? newestStable : newest;
        }
        // ponytail: no upstream checksum fetched; evoker's own sha256 still pins the installer
        return new Resolved(build, apis.neoforge() + "/releases/net/neoforged/neoforge/" + build + "/neoforge-"
                + build + "-installer.jar", null, null);
    }

    /** Spigot: build is the Spigot build number (BuildTools --rev); evoker locks the BuildTools jar that builds it. */
    private Resolved spigot(String version, String build) {
        if (build.equals("latest")) {
            JsonNode info = http.jsonOrNull(apis.spigot() + "/versions/" + version + ".json");
            if (info == null) throw new EvokerException("spigot has no build for " + version);
            build = info.path("name").asText("");
        }
        for (JsonNode asset : http.json(apis.github() + "/repos/SpigotMC/BuildTools/releases/latest").path("assets")) {
            if (!asset.path("name").asText("").equals("BuildTools.jar")) continue;
            String digest = asset.path("digest").asText("");
            boolean sha256 = digest.startsWith("sha256:");
            return new Resolved(build, asset.path("browser_download_url").asText(""), sha256 ? "SHA-256" : null,
                    sha256 ? digest.substring("sha256:".length()) : null);
        }
        throw new EvokerException("the newest SpigotMC BuildTools release has no BuildTools.jar");
    }

    /** Is this a BuildTools URL from before it moved from SpigotMC's Jenkins to GitHub? Those don't exist anymore. */
    static boolean isGone(String url) {
        return url.contains("/jenkins/job/BuildTools/");
    }

    static String neoforgePrefix(String version) {
        String v = version.startsWith("1.") ? version.substring(2) : version;
        boolean old = version.startsWith("1.");
        long dots = v.chars().filter(c -> c == '.').count();
        if (old && dots == 0) return v + ".0";
        if (!old && dots == 1) return v + ".0";
        return v;
    }

    private static JsonNode stableOrFirst(List<JsonNode> list) {
        return list.stream().filter(n -> n.path("stable").asBoolean()).findFirst().orElse(list.get(0));
    }
}
