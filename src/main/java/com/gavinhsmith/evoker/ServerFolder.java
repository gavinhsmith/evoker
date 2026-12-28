package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.setOf;
import static com.gavinhsmith.evoker.Compat.mapOf;

import java.beans.ConstructorProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** A folder a pack is installed into as a server: installing, updating and running it. evoker's state is in .evoker/. */
final class ServerFolder {
    static final String STATE = ".evoker";

    /**
     * What evoker installed: the server jar (pinned by hash), every file it owns, and the override files it put
     * there with their hashes (all relative to the folder).
     */
    static final class Installed extends Value {
        private final Lock.Server server;
        private final List<String> files;
        private final Map<String, String> overrides;

        @ConstructorProperties({"server", "files", "overrides"})
        Installed(Lock.Server server, List<String> files, Map<String, String> overrides) {
            files = files == null ? listOf() : Compat.copyOf(files);
            overrides = overrides == null ? mapOf() : Compat.copyOf(overrides);
            this.server = server;
            this.files = files;
            this.overrides = overrides;
        }

        Lock.Server server() {
            return server;
        }

        List<String> files() {
            return files;
        }

        Map<String, String> overrides() {
            return overrides;
        }

        @Override
        Object[] values() {
            return new Object[] {server, files, overrides};
        }
    }

    private final Path dir;
    private final Path state;
    private final Http http;
    private final Installer installer;

    ServerFolder(Path dir, Http http) {
        this.dir = dir;
        this.state = dir.resolve(STATE);
        this.http = http;
        this.installer = new Installer(dir, http);
        DataFixer.upgrade(state);
    }

    /** server install: the pack's server and server-side content into this folder, then the EULA question. */
    void install(Pack.Source source, boolean acceptEula) {
        if (Files.exists(dir.resolve(Manifest.FILE))) {
            throw new EvokerException(dir + " is a pack folder; install the server into another folder"
                    + " (evoker server install " + dir + ")");
        }
        Pack.Source existing = source();
        if (existing != null && !existing.equals(source)) {
            throw new EvokerException("this folder already has a pack installed from " + existing);
        }
        Pack pack = Pack.fetch(http, source);
        if (!pack.manifest().sides().contains("server")) {
            throw new EvokerException(pack.manifest().name() + " is a client pack; it can't be installed as a server");
        }
        DataFixer.write(state.resolve("source.json"), source);
        apply(pack);
        if (acceptEula) {
            installer.acceptEula();
        } else if (!installer.eulaAccepted()) {
            if (Main.ask("Do you accept the Minecraft EULA (https://aka.ms/MinecraftEULA)?")) {
                installer.acceptEula();
            } else {
                Main.warn("the Minecraft EULA isn't accepted, so the server won't start: run evoker server install"
                        + " again with --accept-eula, or set eula=true in eula.txt");
            }
        }
        Main.log("installed " + pack.manifest().name() + "; start it with: evoker server start");
    }

    /**
     * server sync: fetches the pack again and applies the difference (or with dryRun, prints it). If the pack
     * can't be fetched, warns and keeps what is installed.
     */
    void sync(boolean dryRun, String output) {
        Pack.Source source = requireSource();
        Pack pack;
        try {
            pack = Pack.fetch(http, source, state);
        } catch (EvokerException e) {
            Main.warn("cannot fetch the pack (" + e.getMessage() + "); keeping what is installed");
            return;
        }
        Lock before = serverSide(installedLock());
        Manifest noPins = pack.manifest().withContent(mapOf());
        if (dryRun) {
            Main.printChanges(before, serverSide(pack.lock()), noPins, setOf(), output);
            if (output.equals("text")) Main.dryRun();
            return;
        }
        apply(pack);
        Main.printChanges(before, serverSide(pack.lock()), noPins, setOf(), "text");
    }

    /**
     * Puts the locked server and every server-side entry in place, deletes files evoker installed that are no
     * longer in the pack, and records it all. A content file that can't be downloaded keeps what is there.
     */
    private void apply(Pack pack) {
        try (Progress progress = Terminal.install()) {
            apply(pack, progress);
        }
    }

    private void apply(Pack pack, Progress progress) {
        Installer installer = new Installer(dir, http, progress);
        Lock lock = pack.lock();
        if (lock.game() == null || lock.server() == null) {
            throw new EvokerException("the pack's " + Lock.FILE + " has no server; its author needs to run evoker update");
        }
        Installed before = installed();
        Lock.Game game = lock.game();
        Set<String> files = new TreeSet<>();

        String jar = Server.jarName(game.loader());
        String label = game.loader() + " " + game.version() + (game.build() == null ? "" : " build " + game.build());
        String pin = lock.server().hash();
        // Upstreams without a checksum: pin the first download of this URL.
        if (pin == null && before.server() != null && lock.server().url().equals(before.server().url())) {
            pin = before.server().hash();
        }
        String hash = installer.fetch(label, lock.server().url(), dir.resolve(jar), pin);
        files.add(jar);
        Server.runInstaller(dir, game.loader(), game.version(), game.build(), hash, Config.server(dir).string("java"));

        progress.total(serverSide(lock).content().size() + Overrides.forSide(lock.overrideFiles(), "server").size());
        String levelName = installer.levelName();
        String resourcePack = null;
        Map<String, String> names = FileNames.of(lock);
        Installer.Placed placed = new Installer.Placed(dir, before.files(), installedLock());
        serverSide(lock).content().forEach((key, entry) -> {
            Path folder = installer.folder(entry.type(), levelName);
            if (folder == null) progress.next();
            else installer.expect(key, entry, folder, names.get(key), placed);
        });
        installer.start();
        for (Map.Entry<String, Lock.Entry> e : lock.content().entrySet()) {
            String key = e.getKey();
            Lock.Entry entry = e.getValue();
            if (!entry.sides().contains("server")) continue;
            if (entry.type().equals("resourcepack")) {
                if (resourcePack == null) {
                    resourcePack = key;
                    installer.properties(mapOf("resource-pack", entry.url(),
                            "resource-pack-sha1", Compat.orElse(entry.sha1(), "")));
                } else {
                    Main.warn("server.properties holds one resource pack; using " + resourcePack + ", not " + key);
                }
                continue;
            }
            Path folder = installer.folder(entry.type(), levelName);
            if (folder != null) installer.place(key, entry, folder, names.get(key), placed, (from, to) -> { });
        }
        installer.finish();
        files.addAll(placed.files);
        for (String old : before.files()) {
            if (!files.contains(old)) installer.delete("no longer in the pack", dir.resolve(old));
        }

        ModIds.warnAboutDuplicates(dir.resolve("mods"), game.loader(), placed.keys);
        Map<String, String> overrides = Overrides.apply(dir, "server", lock.overrideFiles(), before.overrides(),
                requireSource(), http, progress);
        DataFixer.write(state.resolve("installed.json"), new Installed(new Lock.Server(lock.server().url(), hash),
                Compat.copyOf(files), overrides));
        pack.manifest().write(state);
        lock.write(state);
        Pack.saveZip(http, requireSource(), state);
    }

    /** server start: syncs (unless syncOnStart is off; never blocking), then runs the server; its exit code. */
    int start() {
        requireSource();
        Main.log("evoker " + Main.VERSION); // for the server's log: a running server keeps the evoker it started with
        if (Config.server(dir).bool("syncOnStart")) {
            try {
                sync(false, "text");
            } catch (EvokerException e) {
                Main.warn(e.getMessage() + "; starting with what is installed");
            }
        }
        List<String> command = command();
        Main.log("starting " + String.join(" ", command));
        Process process;
        try {
            process = new ProcessBuilder(command).directory(dir.toFile()).inheritIO().start();
        } catch (IOException e) {
            throw new EvokerException("cannot start the server: " + e.getMessage(), e);
        }
        // Ctrl+C reaches the server too (same console), so on shutdown just wait for it to save and exit.
        // On Unix also forward a plain SIGTERM (e.g. from systemd); Windows' destroy() is a hard kill, so skip it there.
        Thread hook = new Thread(() -> {
            if (!process.isAlive()) return;
            if (!System.getProperty("os.name").startsWith("Windows")) process.destroy();
            try {
                process.waitFor();
            } catch (InterruptedException ignored) {
                // JVM is exiting anyway
            }
        });
        Runtime.getRuntime().addShutdownHook(hook);
        try {
            return process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new EvokerException("interrupted", e);
        } finally {
            try {
                Runtime.getRuntime().removeShutdownHook(hook);
            } catch (IllegalStateException shuttingDown) {
                // the hook is already running
            }
        }
    }

    /** The launch command for what is installed, from this server's settings and the pack's "jvm". Offline. */
    List<String> command() {
        Lock lock = installedLock();
        if (lock.game() == null) throw new EvokerException("nothing is installed here yet (run evoker server install)");
        Config config = Config.server(dir);
        return Server.command(lock.game().loader(), lock.game().build(), config.string("java"),
                Jvm.serverArgs(Jvm.of(Manifest.read(state), "server"), config.string("memory"),
                        config.isSet("jvmArgs") ? config.strings("jvmArgs") : null), dir);
    }

    private Pack.Source source() {
        return read("source.json", Pack.Source.class);
    }

    private Pack.Source requireSource() {
        Pack.Source source = source();
        if (source == null) throw new EvokerException("no pack is installed in " + dir + " (run evoker server install)");
        return source;
    }

    private Installed installed() {
        Installed installed = read("installed.json", Installed.class);
        return installed != null ? installed : new Installed(null, null, null);
    }

    private Lock installedLock() {
        return Files.exists(state.resolve(Lock.FILE)) ? Lock.read(state) : Lock.empty();
    }

    private <T> T read(String name, Class<T> type) {
        Path file = state.resolve(name);
        if (!Files.exists(file)) return null;
        try {
            return Json.MAPPER.readValue(file.toFile(), type);
        } catch (IOException e) {
            throw new EvokerException("invalid " + file + ": " + Json.message(e), e);
        }
    }

    /** The lock with only server-side entries. */
    private static Lock serverSide(Lock lock) {
        TreeMap<String, Lock.Entry> content = new TreeMap<>();
        lock.content().forEach((key, e) -> {
            if (e.sides() != null && e.sides().contains("server")) content.put(key, e);
        });
        return new Lock(lock.game(), lock.server(), content);
    }
}
