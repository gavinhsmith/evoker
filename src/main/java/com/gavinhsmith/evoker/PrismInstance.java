package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.setOf;
import static com.gavinhsmith.evoker.Compat.mapOf;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.beans.ConstructorProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** A Prism Launcher instance a pack is installed into: creating it, client content, optional choices. */
final class PrismInstance {
    static final String STATE = ".evoker";

    /** In an exported instance's .evoker/: its own evoker.jar, and when that last looked for a newer evoker. */
    static final String JAR = "evoker.jar";
    static final String SELF_UPDATE = "self-update.json";

    /** The pre-launch command of an exported instance: its own evoker.jar, wherever Prism keeps the instance. */
    static final String BUNDLED_COMMAND = "\"$INST_JAVA\" -jar \"$INST_DIR/" + STATE + "/" + JAR
            + "\" client sync \"$INST_DIR\"";

    /**
     * When an exported instance's evoker.jar last looked for a newer evoker (an ISO-8601 instant, or null), and the
     * channel it follows: "beta" or "release", set when it is exported, or null to go by what it is (see SelfUpdate).
     */
    static final class SelfUpdateCheck extends Value {
        private final String checked;
        private final String channel;

        @ConstructorProperties({"checked", "channel"})
        SelfUpdateCheck(String checked, String channel) {
            this.checked = checked;
            this.channel = channel;
        }

        SelfUpdateCheck(String checked) {
            this(checked, null);
        }

        String checked() {
            return checked;
        }

        String channel() {
            return channel;
        }

        @Override
        Object[] values() {
            return new Object[] {checked, channel};
        }
    }

    /** What the player chose before a launch; OPTIONS: change the optional entries, then update (if there is one) and play. */
    enum Answer { UPDATE, OPTIONS, PLAY, EXIT }

    /** Files evoker installed, and the override files with their hashes, relative to the instance's game folder. */
    static final class Installed extends Value {
        private final List<String> files;
        private final Map<String, String> overrides;

        @ConstructorProperties({"files", "overrides"})
        Installed(List<String> files, Map<String, String> overrides) {
            files = files == null ? listOf() : Compat.copyOf(files);
            overrides = overrides == null ? mapOf() : Compat.copyOf(overrides);
            this.files = files;
            this.overrides = overrides;
        }

        List<String> files() {
            return files;
        }

        Map<String, String> overrides() {
            return overrides;
        }

        @Override
        Object[] values() {
            return new Object[] {files, overrides};
        }
    }

    /** The optional entries the player chose. */
    static final class Options extends Value {
        private final List<String> chosen;

        @ConstructorProperties({"chosen"})
        Options(List<String> chosen) {
            chosen = chosen == null ? listOf() : Compat.copyOf(chosen);
            this.chosen = chosen;
        }

        List<String> chosen() {
            return chosen;
        }

        @Override
        Object[] values() {
            return new Object[] {chosen};
        }
    }

    /** Where Prism keeps instances and icons. */
    static final class Folders extends Value {
        private final Path instances;
        private final Path icons;

        Folders(Path instances, Path icons) {
            this.instances = instances;
            this.icons = icons;
        }

        Path instances() {
            return instances;
        }

        Path icons() {
            return icons;
        }

        @Override
        Object[] values() {
            return new Object[] {instances, icons};
        }
    }

    private final Path dir;
    private final Path game;
    private final Path state;
    private final Http http;

    PrismInstance(Path dir, Http http) {
        this.dir = dir;
        this.game = gameFolder(dir);
        this.state = dir.resolve(STATE);
        this.http = http;
        DataFixer.upgrade(state);
    }

    /** Prism names the game folder minecraft/; instances from older launchers use .minecraft/. */
    static Path gameFolder(Path dir) {
        return Files.isDirectory(dir.resolve(".minecraft")) && !Files.isDirectory(dir.resolve("minecraft"))
                ? dir.resolve(".minecraft") : dir.resolve("minecraft");
    }

    /** The user's instanceDir setting, or Prism's own settings in its usual data folder. */
    static Folders folders() {
        String configured = Config.user().string("instanceDir");
        if (!configured.isEmpty()) {
            Path instances = Paths.get(configured).toAbsolutePath();
            if (!Files.isDirectory(instances)) {
                throw new EvokerException("instanceDir " + instances + " doesn't exist; change it with evoker config instanceDir <path>");
            }
            return new Folders(instances, instances.getParent().resolve("icons"));
        }
        for (Path data : dataDirs()) {
            if (Files.isDirectory(data)) return folders(data);
        }
        throw new EvokerException("Prism Launcher's folder wasn't found; tell evoker where its instances are:"
                + " evoker config instanceDir <path>");
    }

    /** InstanceDir and IconsDir from prismlauncher.cfg, relative to Prism's data folder unless absolute. */
    static Folders folders(Path data) {
        Map<String, String> cfg = readIni(data.resolve("prismlauncher.cfg"));
        return new Folders(data.resolve(cfg.getOrDefault("InstanceDir", "instances")),
                data.resolve(cfg.getOrDefault("IconsDir", "icons")));
    }

    /** Prism's usual data folders on this OS. */
    private static List<Path> dataDirs() {
        String home = System.getProperty("user.home"), os = System.getProperty("os.name");
        if (os.startsWith("Windows")) {
            String appData = System.getenv("APPDATA");
            return listOf((appData != null ? Paths.get(appData) : Paths.get(home, "AppData", "Roaming")).resolve("PrismLauncher"));
        }
        if (os.startsWith("Mac")) return listOf(Paths.get(home, "Library", "Application Support", "PrismLauncher"));
        String xdg = System.getenv("XDG_DATA_HOME");
        return listOf((xdg != null && !xdg.isEmpty() ? Paths.get(xdg) : Paths.get(home, ".local", "share")).resolve("PrismLauncher"),
                Paths.get(home, ".var", "app", "org.prismlauncher.PrismLauncher", "data", "PrismLauncher"));
    }

    /** install <pack>: a new instance for the pack, without its content; the first launch downloads that (see sync). */
    static void install(Http http, Pack.Source source) {
        Pack pack = Pack.fetch(http, source);
        String name = pack.manifest().name();
        if (!pack.manifest().sides().contains("client")) {
            throw new EvokerException(name + " is a server pack; install it with evoker server install");
        }
        if (pack.lock().game() == null) throw new EvokerException("the pack's " + Lock.FILE + " has no game version");
        Folders folders = folders();
        String folder = folderName(name);
        Path dir = folders.instances().resolve(folder);
        for (int n = 2; Files.exists(dir); n++) {
            if (source.equals(new PrismInstance(dir, http).source())) {
                throw new EvokerException(name + " is already installed in " + dir + " (update it with evoker client sync)");
            }
            dir = folders.instances().resolve(folder + " (" + n + ")");
        }

        PrismInstance instance = new PrismInstance(dir, http);
        String iconKey = "default";
        Pack.Icon icon = Pack.icon(http, source);
        if (icon != null) {
            iconKey = "evoker-" + dir.getFileName();
            write(folders.icons().resolve(iconKey + "." + icon.extension()), icon.data());
        }
        instance.create(name, pack.lock().game(), iconKey, Jvm.of(pack.manifest(), "client"));
        DataFixer.write(instance.state.resolve("source.json"), source);
        Main.log("created a Prism instance for " + name + " (" + dir + "); launch it in Prism Launcher to download the pack");
    }

    /**
     * client sync <pack>, also what Prism runs before every launch: fetches the pack, installs what changed and
     * returns 0, or, when the instance's game or loader version had to change, returns 1 so Prism stops this launch
     * (it read the versions before running us). Never blocks a launch otherwise: if the pack can't be fetched or a
     * file can't be downloaded, what is installed stays.
     */
    static int sync(Http http, String github, String ref) {
        return sync(http, github, ref, (pack, readme) -> !Dialogs.available() || Dialogs.welcome(pack, readme),
                new AskToUpdate() {
                    @Override
                    public Answer ask(String pack, String message, List<String> changes, boolean optional) {
                        return askToUpdate(pack, message, changes, optional);
                    }

                    @Override
                    public Answer upToDate(String pack, boolean optional) {
                        return askToLaunch(pack, optional);
                    }

                    @Override
                    public boolean updateEvoker(String pack, String from, String to) {
                        return !Dialogs.available() || Dialogs.updateEvoker(pack, from, to);
                    }

                    @Override
                    public Set<String> choose(String pack, List<Dialogs.Choice> choices) {
                        return Dialogs.choose(pack, choices);
                    }
                });
    }

    /**
     * sync, with askToUpdate deciding what happens when the pack changed (update, play the installed version, or stop
     * the launch) and when it didn't. An instance that has nothing installed yet (on its
     * first launch) asks askToInstall (the pack, its README.md or null) instead, false stopping the launch, which also stops if the pack
     * can't be fetched.
     */
    static int sync(Http http, String github, String ref, BiPredicate<Manifest, String> askToInstall, AskToUpdate askToUpdate) {
        PrismInstance instance = find(http, ref);
        instance.hook();
        if (SelfUpdate.isBeta(Main.VERSION)) {
            Main.warn("this is a beta of evoker (" + Main.VERSION + "), and may have bugs; evoker self-update --release goes back"
                    + " to the newest release");
        }
        if (instance.selfUpdate(http, github, Main.jar(), Main.VERSION, false, askToUpdate)) return 1;
        Pack installed = Files.exists(instance.state.resolve(Lock.FILE)) ? instance.installedPack() : null;
        Pack pack;
        boolean checked = true;
        try {
            pack = Pack.fetch(http, instance.source(), instance.state);
        } catch (EvokerException e) {
            // The pack moved to a newer evoker's format: an exported instance updates its evoker.
            if (e instanceof DataFixer.NewerFormat
                    && instance.selfUpdate(http, github, Main.jar(), Main.VERSION, true, askToUpdate)) return 1;
            if (installed == null) {
                return instance.stop("cannot download the pack (" + e.getMessage() + "). Check your connection and press"
                        + " Launch again.");
            }
            Main.warn("cannot fetch the pack (" + e.getMessage() + "); launching with what is installed");
            pack = installed;
            checked = false;
        }
        boolean fresh = installed == null;
        if (fresh && !askToInstall.test(pack.manifest(), Pack.text(http, instance.source(), Pack.README))) {
            Main.log("launch cancelled; nothing was installed, and the next launch asks again");
            return 1;
        }
        String message = fresh ? instance.message() : null;
        if (fresh) installed = new Pack(pack.manifest().withContent(mapOf()), Lock.empty());
        // Earlier answers stay; optional entries that are new in this version of the pack are asked about.
        Set<String> known = new TreeSet<>();
        installed.lock().content().forEach((key, e) -> {
            if (Boolean.TRUE.equals(e.optional())) known.add(key);
        });
        Set<String> chosen = new TreeSet<>(instance.options().chosen());
        // Installed now counts as chosen: an entry that was required and became optional starts out kept. Not one the
        // player said no to, which is there because another needs it.
        wanted(installed.lock(), installed.manifest().content().keySet(), chosen).stream()
                .filter(key -> !known.contains(key)).forEach(chosen::add);
        Lock before = only(installed.lock(), wanted(installed.lock(), installed.manifest().content().keySet(), chosen));
        Set<String> asked = null;
        if (!fresh && checked) {
            String name = pack.manifest().name();
            List<String> changes = updates(installed, pack, chosen, known);
            boolean update = !changes.isEmpty(), optional = !toggles(pack.lock()).isEmpty();
            if (update) message = instance.message();
            Answer answer;
            do {
                answer = update ? askToUpdate.ask(name, message, changes, optional) : askToUpdate.upToDate(name, optional);
                if (answer == Answer.OPTIONS) asked = choose(pack, chosen, askToUpdate);
            } while (answer == Answer.OPTIONS && asked == null); // cancelled: back to the first window
            if (answer == Answer.EXIT) {
                Main.log("launch cancelled" + (update ? "; the update is offered again on the next launch" : ""));
                return 1;
            }
            if (update && answer == Answer.PLAY) {
                message = null;
                Main.log("playing the installed version; the update is offered again on the next launch");
                pack = installed;
            }
        }
        if (asked == null) asked = instance.ask(pack, chosen, known);
        instance.apply(pack, asked);
        // Not when playing the installed version: a zip that counts as installed isn't looked at again.
        if (pack != installed) Pack.saveZip(http, instance.source(), instance.state);
        instance.seen(message);
        Main.printChanges(before, only(pack.lock(), wanted(pack.lock(), pack.manifest().content().keySet(), asked)),
                pack.manifest(), setOf(), "text");

        Lock.Game game = pack.lock().game();
        if (instance.components(game)) {
            String relaunch = pack.manifest().name() + " was updated to Minecraft " + game.version()
                    + (loaderUid(game.loader()) == null ? "" : " (" + game.loader() + " " + game.build() + ")")
                    + ". Press Launch again.";
            Main.log(relaunch);
            // Under Prism: guard the change while the player reads the message.
            Thread guard = null;
            if (System.getenv("INST_ID") != null) {
                guard = new Thread(() -> instance.guardComponents(game));
                guard.start();
            }
            if (Dialogs.available()) Dialogs.message(pack.manifest().name(), relaunch);
            if (guard != null) {
                try {
                    guard.join();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return 1;
        }
        return 0;
    }

    /**
     * What a player gets from moving installed to pack, one line each: the game, what they'd install (their chosen
     * optional entries, new optional entries they'd be asked about, and what those need) and the client configs.
     * Empty when nothing they play with changed.
     */
    static List<String> updates(Pack installed, Pack pack, Set<String> chosen, Set<String> known) {
        Set<String> offered = new TreeSet<>(chosen);
        for (List<String> toggle : toggles(pack.lock())) {
            if (!Boolean.FALSE.equals(answer(toggle, chosen, known))) offered.addAll(toggle);
        }
        Lock before = only(installed.lock(), wanted(installed.lock(), installed.manifest().content().keySet(), chosen));
        Lock after = only(pack.lock(), wanted(pack.lock(), pack.manifest().content().keySet(), offered));
        List<String> lines = new ArrayList<>(Main.changeLines(before, after, pack.manifest()));
        Lock.Game a = before.game(), b = after.game();
        if (a != null && b != null && !a.loader().equals(b.loader())) lines.add("loader: " + a.loader() + " -> " + b.loader());
        if (!clientOverrides(before).equals(clientOverrides(after))) lines.add("config files changed");
        Jvm.Options jvm = Jvm.of(pack.manifest(), "client");
        if (!jvm.isEmpty() && !jvm.equals(Jvm.of(installed.manifest(), "client"))) {
            lines.add("suggested Java settings: " + jvm.describe() + " (yours to set in Prism: Edit, Settings, Java)");
        }
        return lines;
    }

    /** The lock's client override files with their hashes. */
    private static Map<String, String> clientOverrides(Lock lock) {
        TreeMap<String, String> files = new TreeMap<>();
        Overrides.forSide(lock.overrideFiles(), "client").values().forEach(p -> files.put(p, lock.overrideFiles().get(p)));
        return files;
    }

    /** The lock with only the entries keys names. */
    private static Lock only(Lock lock, Set<String> keys) {
        TreeMap<String, Lock.Entry> content = new TreeMap<>(lock.content());
        content.keySet().retainAll(keys);
        return new Lock(lock.game(), lock.server(), content, lock.overrides());
    }

    /**
     * Asks the player in a window when Prism runs us; elsewhere (a console, or no display) updates without asking,
     * as running sync yourself means you want the update.
     */
    private static Answer askToUpdate(String pack, String message, List<String> changes, boolean optional) {
        if (!Dialogs.available()) {
            if (message != null) Main.log("a message from the pack:\n" + message);
            return Answer.UPDATE;
        }
        String note = "Servers may require the newest version to join.";
        return optional
                ? answer(Dialogs.update(pack, message, changes, note, "Update", "Optional resources", "Play current", "Exit"),
                        Answer.UPDATE, Answer.OPTIONS, Answer.PLAY)
                : answer(Dialogs.update(pack, message, changes, note, "Update", "Play current", "Exit"),
                        Answer.UPDATE, Answer.PLAY);
    }

    /** Says that everything is up to date, and launches by itself after a moment. Only when Prism runs us. */
    private static Answer askToLaunch(String pack, boolean optional) {
        if (!Dialogs.available()) return Answer.PLAY;
        return optional ? answer(Dialogs.upToDate(pack, "Launch", "Optional resources", "Quit"), Answer.PLAY, Answer.OPTIONS)
                : answer(Dialogs.upToDate(pack, "Launch", "Quit"), Answer.PLAY);
    }

    /** What the button at index stands for; the last button, and closing the window (-1), stop the launch. */
    private static Answer answer(int index, Answer... answers) {
        return index >= 0 && index < answers.length ? answers[index] : Answer.EXIT;
    }

    /** What to do before a launch. */
    interface AskToUpdate {
        /** The pack changed; message is what its author says about it, or null. optional: it has optional entries. */
        Answer ask(String pack, String message, List<String> changes, boolean optional);

        /** Nothing the player has changed: PLAY, OPTIONS or EXIT. */
        default Answer upToDate(String pack, boolean optional) {
            return Answer.PLAY;
        }

        /** There is a newer evoker for the instance: whether to update to it now; if not, the launch stops. */
        default boolean updateEvoker(String pack, String from, String to) {
            return true;
        }

        /** After OPTIONS: the keys of the choices to install, or null to go back. */
        default Set<String> choose(String pack, List<Dialogs.Choice> choices) {
            return null;
        }
    }

    /** Every optional entry and group of the pack, asked about again; null if the player cancelled. */
    private static Set<String> choose(Pack pack, Set<String> previous, AskToUpdate player) {
        Collection<List<String>> toggles = toggles(pack.lock());
        Set<String> yes = player.choose(pack.manifest().name(), toggles.stream()
                .map(toggle -> choice(pack.lock(), toggle, previous)).collect(Collectors.toList()));
        if (yes == null) return null;
        return toggles.stream().filter(toggle -> yes.contains(toggle.get(0))).flatMap(List::stream)
                .collect(Collectors.toCollection(TreeSet::new));
    }

    /** The pack's UPDATE.md, or null if there is none or the player had it with an earlier version. */
    private String message() {
        String message = Pack.text(http, source(), Pack.UPDATE);
        try {
            Path last = state.resolve(Pack.UPDATE);
            return message != null && Files.exists(last) && message.equals(Compat.readString(last)) ? null : message;
        } catch (IOException e) {
            return message;
        }
    }

    /** Remembers that message (null: nothing) came with the version installed now. */
    private void seen(String message) {
        if (message != null) write(state.resolve(Pack.UPDATE), message.getBytes(StandardCharsets.UTF_8));
    }

    /** Stops this launch with message (also in a window under Prism): returns the exit code that does it. */
    private int stop(String message) {
        Main.log(message);
        if (Dialogs.available()) Dialogs.message(name(), message);
        return 1;
    }

    /** What Prism calls the instance. */
    private String name() {
        return Compat.orElse(readIni(dir.resolve("instance.cfg")).get("name"), dir.getFileName().toString());
    }

    /** The icon of the instance in dir, or null if it is one of Prism's own. */
    static Path icon(Path dir) {
        String key = readIni(dir.resolve("instance.cfg")).get("iconKey");
        if (key == null) return null;
        List<Path> folders = new ArrayList<>(listOf(dir.toAbsolutePath().resolve("../../icons").normalize()));
        try {
            folders.add(folders().icons());
        } catch (EvokerException e) {
            // Prism's folder isn't where it usually is; its icons are most likely next to its instances
        }
        for (Path folder : folders) {
            for (String extension : listOf("png", "jpg")) {
                Path file = folder.resolve(key + "." + extension);
                if (Files.isRegularFile(file)) return file.toAbsolutePath().normalize();
            }
        }
        return null;
    }

    /** The instance's own evoker.jar (an exported instance), or null when it runs an installed evoker. */
    Path bundledJar() {
        Path jar = state.resolve(JAR);
        return Files.isRegularFile(jar) ? jar : null;
    }

    /**
     * Updates the instance's own evoker.jar to the newest release, when that is the evoker running (running, at
     * version): looks at most once a day, or now if force (the pack needs a newer evoker). Never fails: a failed
     * update is a warning. True when this launch has to stop: evoker was updated, and the next launch runs the new
     * one, or the player didn't want to update now, and is asked again then.
     */
    boolean selfUpdate(Http http, String github, Path running, String version, boolean force, AskToUpdate player) {
        Path jar = bundledJar();
        if (jar == null || !sameFile(jar, running)) return false;
        SelfUpdateCheck last = read(SELF_UPDATE, SelfUpdateCheck.class);
        String channel = last == null || last.channel() == null ? "" : last.channel();
        boolean beta = SelfUpdate.betaChannel(channel, version);
        String keep = beta ? "beta" : channel.isEmpty() ? null : channel; // a beta stays on betas past a release
        if (!force && last != null && last.checked() != null) {
            try {
                if (java.time.Instant.parse(last.checked()).isAfter(java.time.Instant.now().minus(java.time.Duration.ofDays(1)))) {
                    return false;
                }
            } catch (java.time.format.DateTimeParseException e) {
                // look now, and write it again
            }
        }
        // Recorded first, so a failing check also waits a day.
        DataFixer.write(state.resolve(SELF_UPDATE), new SelfUpdateCheck(java.time.Instant.now().toString(), keep));
        try {
            boolean[] declined = {false};
            String[] newest = {null};
            boolean updated = SelfUpdate.run(http, github, jar, version, beta, null, latest -> {
                Main.log("evoker needs an update: " + version + " -> " + latest);
                newest[0] = latest;
                declined[0] = !player.updateEvoker(name(), version, latest);
                if (declined[0]) return null;
                return Dialogs.available() ? new Dialogs.ProgressWindow(name()) : Terminal.install();
            });
            if (updated) stop("evoker was updated to " + newest[0] + ". Press Launch again.");
            if (declined[0]) {
                Main.log("launch cancelled; the evoker update is offered again on the next launch");
                DataFixer.write(state.resolve(SELF_UPDATE), new SelfUpdateCheck(null, keep));
            }
            return updated || declined[0];
        } catch (EvokerException e) {
            Main.warn("cannot update evoker (" + e.getMessage() + "); keeping evoker " + version);
            return false;
        }
    }

    private static boolean sameFile(Path a, Path b) {
        try {
            return Files.isSameFile(a, b);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * export prism: the pack as a Prism instance zip whose content downloads on its first launch: instance.cfg (its
     * pre-launch command runs the instance's own copy of jar), mmc-pack.json, the icon (Prism imports
     * {@code <iconKey>.<ext>} from the instance folder) and .evoker/ with the jar and source, where the pack is
     * fetched from. The instance is the zip's root.
     */
    static SortedMap<String, byte[]> export(Manifest manifest, Lock lock, Pack.Source source, Pack.Icon icon, Path jar) {
        if (!manifest.sides().contains("client")) {
            throw new EvokerException(manifest.name() + " is a server pack; players can't install it in Prism");
        }
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")) {
            throw new EvokerException("export prism puts a copy of evoker.jar in the instance, but evoker isn't running"
                    + " from a jar (" + jar + "); download a release from " + SelfUpdate.DOWNLOAD);
        }
        TreeMap<String, byte[]> entries = new TreeMap<>();
        String iconKey = "default";
        if (icon != null) {
            iconKey = "evoker-" + folderName(manifest.name());
            entries.put(iconKey + "." + icon.extension(), icon.data());
        }
        entries.put("instance.cfg", instanceCfg(manifest.name(), iconKey, BUNDLED_COMMAND, Jvm.of(manifest, "client")));
        entries.put("mmc-pack.json", (Json.string(mmcPack(lock.game())) + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        entries.put(STATE + "/" + JAR, Main.read(jar));
        entries.put(STATE + "/source.json", (Json.string(DataFixer.stamped(source)) + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        // The channel the instance's evoker follows: the exporter's.
        SelfUpdateCheck channel = new SelfUpdateCheck(null, SelfUpdate.userChannel(Main.VERSION));
        entries.put(STATE + "/" + SELF_UPDATE, (Json.string(DataFixer.stamped(channel)) + "\n")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        return entries;
    }

    /**
     * export prism --full: everything the client can need of pack, optional entries too, as it is in an instance (path
     * there → file, in a temp folder). With evoker's list of these files but no lock, the first launch still asks what
     * a first launch asks, and then finds them in place, replaces what changed, and deletes what the player didn't want.
     */
    static SortedMap<String, Path> files(Http http, Path pack, Manifest manifest, Lock lock) {
        PrismInstance instance = new PrismInstance(Pack.Source.tempDir(), http);
        DataFixer.write(instance.state.resolve("source.json"), Pack.Source.of(null, pack.toString()));
        Set<String> all = toggles(lock).stream().flatMap(List::stream).collect(Collectors.toCollection(TreeSet::new));
        try (Progress progress = Terminal.install()) {
            instance.apply(new Pack(manifest, lock), all, progress);
        }
        Set<String> names = new TreeSet<>(instance.read("installed.json", Installed.class).files());
        names.addAll(Overrides.forSide(lock.overrideFiles(), "client").keySet());
        TreeMap<String, Path> files = new TreeMap<>();
        for (String name : names) files.put(instance.dir.relativize(instance.game).resolve(name).toString().replace('\\', '/'), instance.game.resolve(name));
        List<String> missing = files.keySet().stream().filter(name -> !Files.exists(files.get(name))).collect(Collectors.toList());
        if (!missing.isEmpty()) throw new EvokerException("can't export the pack with its files; missing " + String.join(", ", missing));
        files.put(STATE + "/installed.json", instance.state.resolve("installed.json"));
        return files;
    }

    // --- import: a Prism instance read as a modpack ---

    /** Folders of the game folder whose files become a pack's overrides/ on import. */
    static final List<String> CONFIG_FOLDERS = listOf("config", "defaultconfigs", "kubejs");

    /** The content folders import reads, and the .index/ folders Prism keeps its metafiles (packwiz's format) in. */
    private static final List<String> CONTENT_FOLDERS = listOf("mods", "resourcepacks", "shaderpacks");

    static boolean isInstance(Path dir) {
        return Files.isRegularFile(dir.resolve("instance.cfg"));
    }

    /** prism:<name>: an instance in Prism's instance folder, by folder or by name. */
    static Path named(String name) {
        Path instances = folders().instances();
        Path byFolder = instances.resolve(folderName(name));
        if (isInstance(byFolder)) return byFolder;
        try (Stream<Path> dirs = Files.list(instances)) {
            for (Path d : dirs.collect(Collectors.toList())) {
                if (isInstance(d) && name.equals(readIni(d.resolve("instance.cfg")).get("name"))) return d;
            }
        } catch (IOException e) {
            throw new EvokerException("cannot list " + instances + ": " + e.getMessage(), e);
        }
        throw new EvokerException("no Prism instance named " + name + " in " + instances);
    }

    /**
     * A Prism instance zip unpacked into a temp folder (only what import reads), or null if zip isn't one: no
     * instance.cfg, or a .mrpack. The instance is the folder of the zip's shallowest instance.cfg, as Prism finds it.
     */
    static Path unzip(Path zip) {
        try (ZipFile z = Limits.zip(zip)) {
            String root = null;
            for (ZipEntry e : Collections.list(z.entries())) {
                String name = e.getName();
                if (name.equals("modrinth.index.json")) return null;
                if ((name.equals("instance.cfg") || name.endsWith("/instance.cfg"))
                        && (root == null || name.length() < root.length() + "instance.cfg".length())) {
                    root = name.substring(0, name.length() - "instance.cfg".length());
                }
            }
            if (root == null) return null;
            Path dir = Pack.Source.tempDir();
            Limits.Unpacked unpacked = new Limits.Unpacked(Limits.IMPORT);
            for (ZipEntry e : Collections.list(z.entries())) {
                if (e.isDirectory() || !e.getName().startsWith(root)) continue;
                String path = e.getName().substring(root.length());
                if (!imported(path)) continue;
                Path target = Overrides.inside(dir, path);
                Files.createDirectories(target.getParent());
                unpacked.copy(z, e, target);
            }
            return dir;
        } catch (IOException e) {
            throw new EvokerException("cannot read " + zip.getFileName() + ": " + e.getMessage(), e);
        }
    }

    /** Is path (in an instance folder) something import reads? Saves, logs, screenshots and the rest are left out. */
    private static boolean imported(String path) {
        if (listOf("instance.cfg", "mmc-pack.json", STATE + "/source.json").contains(path)) return true;
        for (String gameDir : listOf("minecraft/", ".minecraft/")) {
            if (!path.startsWith(gameDir)) continue;
            String inGame = path.substring(gameDir.length());
            if (inGame.equals("options.txt")) return true;
            for (String folder : CONTENT_FOLDERS) if (inGame.startsWith(folder + "/")) return true;
            for (String folder : CONFIG_FOLDERS) if (inGame.startsWith(folder + "/")) return true;
        }
        return false;
    }

    /** A Prism instance that is an evoker pack's (installed or exported by evoker): where its pack is; else null. */
    static Pack.Source evokerSource(Path dir) {
        Path file = dir.resolve(STATE).resolve("source.json");
        if (!Files.isRegularFile(file)) return null;
        try {
            return Json.MAPPER.readValue(file.toFile(), Pack.Source.class);
        } catch (IOException e) {
            throw new EvokerException("invalid " + file + ": " + Json.message(e), e);
        }
    }

    /** A Modrinth modpack version an instance was made from; label is "Name 1.2.0". */
    static final class ModrinthPack extends Value {
        private final String projectId;
        private final String versionId;
        private final String label;

        ModrinthPack(String projectId, String versionId, String label) {
            this.projectId = projectId;
            this.versionId = versionId;
            this.label = label;
        }

        String projectId() {
            return projectId;
        }

        String versionId() {
            return versionId;
        }

        String label() {
            return label;
        }

        @Override
        Object[] values() {
            return new Object[] {projectId, versionId, label};
        }
    }

    /** The Modrinth modpack Prism installed the instance from (instance.cfg's ManagedPack keys), or null. */
    static ModrinthPack modrinthPack(Path dir) {
        Map<String, String> cfg = readIni(dir.resolve("instance.cfg"));
        if (!"true".equals(cfg.get("ManagedPack")) || !"modrinth".equals(cfg.get("ManagedPackType"))
                || cfg.get("ManagedPackID") == null || cfg.get("ManagedPackVersionID") == null) {
            return null;
        }
        String label = (Compat.orElse(cfg.get("ManagedPackName"), cfg.get("ManagedPackID")) + " "
                + Compat.orElse(cfg.get("ManagedPackVersionName"), "")).trim();
        return new ModrinthPack(cfg.get("ManagedPackID"), cfg.get("ManagedPackVersionID"), label);
    }

    /**
     * An instance folder read as a modpack for import: its name, game and loader (mmc-pack.json), and every mod
     * (disabled ones too), resource pack and shader in its game folder, hashed. A file Prism has a metafile for (it
     * was installed from Prism's mod browser) has its side, optional flag and download URL.
     */
    static Mrpack read(Path dir, boolean optionsTxt) {
        Map<String, String> cfg = readIni(dir.resolve("instance.cfg"));
        Path game = gameFolder(dir);
        List<Mrpack.PackFile> files = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        for (String folder : CONTENT_FOLDERS) {
            Map<String, JsonNode> metafiles = metafiles(game.resolve(folder).resolve(".index"));
            metafiles.putAll(metafiles(game.resolve(folder))); // where Prism puts those of shaders
            if (!Files.isDirectory(game.resolve(folder))) continue;
            List<Path> found;
            try (Stream<Path> list = Files.list(game.resolve(folder))) {
                found = list.sorted().collect(Collectors.toList());
            } catch (IOException e) {
                throw new EvokerException("cannot list " + game.resolve(folder) + ": " + e.getMessage(), e);
            }
            for (Path f : found) {
                String name = f.getFileName().toString();
                if (name.startsWith(".") || name.endsWith(".pw.toml")) continue;
                // Prism disables a mod by renaming it; it's still part of the instance.
                String enabled = name.endsWith(".disabled") ? name.substring(0, name.length() - ".disabled".length()) : name;
                if (!Files.isRegularFile(f) || !enabled.endsWith(folder.equals("mods") ? ".jar" : ".zip")) {
                    skipped.add(folder + "/" + name);
                    continue;
                }
                String sha512 = Http.hash(f, "SHA-512").substring("sha512:".length());
                JsonNode meta = metafiles.containsKey(name) ? metafiles.get(name) : metafiles.get(enabled);
                String path = folder + "/" + enabled;
                files.add(meta == null ? new Mrpack.PackFile(path, sha512, null, "unknown", "unknown")
                        : Packwiz.file(path, sha512, meta.path("download").path("url").asText(null), meta));
            }
        }
        if (!skipped.isEmpty()) Main.warn("skipping " + skipped.size() + " files evoker doesn't handle: " + skipped);
        return new Mrpack(Compat.orElse(cfg.get("name"), dir.getFileName().toString()), null, null, "", importGame(dir),
                files, overrideFiles(dir, optionsTxt).size());
    }

    /** Prism's metafiles in an .index/ folder, by the file name they describe. */
    private static Map<String, JsonNode> metafiles(Path index) {
        Map<String, JsonNode> byName = new LinkedHashMap<>();
        if (!Files.isDirectory(index)) return byName;
        try (Stream<Path> list = Files.list(index)) {
            for (Path f : list.filter(p -> p.toString().endsWith(".pw.toml")).sorted().collect(Collectors.toList())) {
                try {
                    JsonNode meta = Packwiz.TOML.readTree(Compat.readString(f));
                    byName.put(meta.path("filename").asText(""), meta);
                } catch (JsonProcessingException e) {
                    Main.warn("ignoring " + f.getFileName() + ", which isn't valid TOML: " + Json.message(e));
                }
            }
        } catch (IOException e) {
            throw new EvokerException("cannot read " + index + ": " + e.getMessage(), e);
        }
        return byName;
    }

    /** The game and loader of an instance's mmc-pack.json. */
    private static Manifest.Game importGame(Path dir) {
        Path file = dir.resolve("mmc-pack.json");
        Map<String, String> versions = new LinkedHashMap<>();
        try {
            for (JsonNode c : Json.MAPPER.readTree(file.toFile()).path("components")) {
                versions.put(c.path("uid").asText(""), c.path("version").asText(c.path("cachedVersion").asText(null)));
            }
        } catch (IOException e) {
            throw new EvokerException("invalid " + file + ": " + Json.message(e), e);
        }
        String minecraft = versions.get("net.minecraft");
        if (minecraft == null) throw new EvokerException(file + " has no Minecraft version");
        if (versions.containsKey("net.minecraftforge")) {
            throw new EvokerException("Forge instances aren't supported (evoker runs neoforge, not forge)");
        }
        for (String loader : listOf("fabric", "quilt", "neoforge")) {
            String build = versions.get(loaderUid(loader));
            if (build != null) return new Manifest.Game(minecraft, loader, build);
        }
        return new Manifest.Game(minecraft, "vanilla", null);
    }

    /**
     * What import copies from an instance: pack path (overrides/..., client-overrides/options.txt) → file. The config
     * folders always; options.txt (the player's video settings and keybinds) only with optionsTxt.
     */
    static Map<String, Path> overrideFiles(Path dir, boolean optionsTxt) {
        Path game = gameFolder(dir);
        TreeMap<String, Path> files = new TreeMap<>();
        for (String folder : CONFIG_FOLDERS) {
            Path root = game.resolve(folder);
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                walk.filter(Files::isRegularFile).forEach(f ->
                        files.put("overrides/" + game.relativize(f).toString().replace('\\', '/'), f));
            } catch (IOException e) {
                throw new EvokerException("cannot read " + root + ": " + e.getMessage(), e);
            }
        }
        if (optionsTxt && Files.isRegularFile(game.resolve("options.txt"))) {
            files.put("client-overrides/options.txt", game.resolve("options.txt"));
        }
        return files;
    }

    /** Copies an instance's overrideFiles into a pack folder. */
    static void copyOverrides(Path dir, Path pack, boolean optionsTxt) {
        overrideFiles(dir, optionsTxt).forEach((path, file) -> {
            Path target = Overrides.inside(pack, path);
            try {
                Files.createDirectories(target.getParent());
                Files.copy(file, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                throw new EvokerException("cannot copy " + file + ": " + e.getMessage(), e);
            }
        });
    }

    /** client options <pack>: asks about every optional entry and group again, and installs or removes files to match. */
    static void options(Http http, String ref) {
        PrismInstance instance = find(http, ref);
        if (!Files.exists(instance.state.resolve(Lock.FILE))) {
            throw new EvokerException("nothing is installed yet; launch the instance in Prism first, which asks about optional content");
        }
        if (Terminal.console() == null) throw new EvokerException("choosing optional content needs a console to ask in");
        Pack pack = instance.installedPack();
        instance.apply(pack, instance.ask(pack, new HashSet<>(instance.options().chosen()), setOf()));
    }

    /** A pack's instance: by its folder, or by name in Prism's instance folder. */
    static PrismInstance find(Http http, String ref) {
        Path path = Main.localPath(Paths.get("").toAbsolutePath(), ref);
        if (path != null) {
            PrismInstance direct = new PrismInstance(path, http);
            if (direct.source() != null) return direct;
        }
        Path instances = folders().instances();
        PrismInstance byFolder = new PrismInstance(instances.resolve(folderName(ref)), http);
        if (byFolder.source() != null) return byFolder;
        try (Stream<Path> dirs = Files.list(instances)) {
            for (Path d : dirs.collect(Collectors.toList())) {
                PrismInstance instance = new PrismInstance(d, http);
                if (instance.source() != null && ref.equals(readIni(d.resolve("instance.cfg")).get("name"))) return instance;
            }
        } catch (IOException e) {
            throw new EvokerException("cannot list " + instances + ": " + e.getMessage(), e);
        }
        throw new EvokerException("no pack named " + ref + " is installed in " + instances);
    }

    /**
     * Writes instance.cfg (with the pre-launch hook), mmc-pack.json (the game and loader; Prism adds the rest)
     * and the game folder.
     */
    void create(String name, Lock.Game version, String iconKey, Jvm.Options jvm) {
        write(dir.resolve("instance.cfg"), instanceCfg(name, iconKey, preLaunchCommand(), jvm));
        Json.write(dir.resolve("mmc-pack.json"), mmcPack(version));
        try {
            Files.createDirectories(game);
        } catch (IOException e) {
            throw new EvokerException("cannot create " + game + ": " + e.getMessage(), e);
        }
    }

    /** A new instance's instance.cfg, running command before every launch. */
    private static byte[] instanceCfg(String name, String iconKey, String command, Jvm.Options jvm) {
        // Only for a new instance: Prism keeps these in memory and would write its own over later changes.
        String javaSettings = "";
        if (jvm.memory() != null) {
            javaSettings += "OverrideMemory=true\nMinMemAlloc=" + Math.min(512, jvm.megabytes()) + "\nMaxMemAlloc=" + jvm.megabytes() + "\n";
        }
        if (!jvm.args().isEmpty()) {
            javaSettings += "OverrideJavaArgs=true\nJvmArgs=" + quote(jvm.args().stream()
                    .map(a -> a.matches(".*[\\s'].*") ? '"' + a + '"' : a).collect(Collectors.joining(" "))) + "\n";
        }
        return ("[General]\nConfigVersion=1.3\nInstanceType=OneSix\nname=" + quote(name) + "\niconKey=" + quote(iconKey)
                + "\nOverrideCommands=true\nPreLaunchCommand=" + quote(command) + "\n" + javaSettings)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** A new instance's mmc-pack.json: the game and loader; Prism adds the rest. */
    private static Map<String, Object> mmcPack(Lock.Game version) {
        List<Map<String, Object>> components = new ArrayList<>();
        components.add(component("net.minecraft", version.version(), true));
        String loader = loaderUid(version.loader());
        if (loader != null) components.add(component(loader, version.build(), false));
        Map<String, Object> pack = new LinkedHashMap<>();
        pack.put("components", components);
        pack.put("formatVersion", 1);
        return pack;
    }

    /**
     * What Prism runs before every launch: this evoker.jar on the instance's own Java. Prism fills in $INST_JAVA
     * and $INST_DIR itself, on every OS.
     */
    static String preLaunchCommand() {
        return "\"$INST_JAVA\" -jar \"" + Main.jar() + "\" client sync \"$INST_DIR\"";
    }

    /**
     * Points the pre-launch command at this evoker.jar (it may have moved), or an exported instance's at its own;
     * writes instance.cfg only if it changed.
     */
    void hook() {
        Path cfg = dir.resolve("instance.cfg");
        Map<String, String> values = readIni(cfg);
        String command = bundledJar() != null ? BUNDLED_COMMAND : preLaunchCommand();
        if ("true".equals(values.get("OverrideCommands")) && command.equals(values.get("PreLaunchCommand"))) return;
        setIni(cfg, mapOf("OverrideCommands", "true", "PreLaunchCommand", quote(command)));
        Main.log("pointed the pre-launch command at " + (bundledJar() != null ? bundledJar() : Main.jar()));
    }

    /**
     * Makes mmc-pack.json run this game version and loader; true if it had to change. Components Prism added as
     * dependencies (LWJGL, mappings) are dropped so Prism resolves them again for the new versions.
     */
    boolean components(Lock.Game version) {
        Path file = dir.resolve("mmc-pack.json");
        ObjectNode pack;
        try {
            pack = (ObjectNode) Json.MAPPER.readTree(file.toFile());
        } catch (IOException | ClassCastException e) {
            throw new EvokerException("invalid " + file + ": " + e.getMessage(), e);
        }
        String loader = loaderUid(version.loader());
        Map<String, String> have = new LinkedHashMap<>();
        pack.path("components").forEach(c -> have.put(c.path("uid").asText(""), c.path("version").asText("")));
        boolean otherLoader = listOf("net.fabricmc.fabric-loader", "org.quiltmc.quilt-loader", "net.neoforged").stream()
                .anyMatch(uid -> !uid.equals(loader) && have.containsKey(uid));
        if (version.version().equals(have.get("net.minecraft")) && !otherLoader
                && (loader == null || Objects.equals(version.build(), have.get(loader)))) return false;

        ArrayNode components = Json.MAPPER.createArrayNode();
        components.add(Json.MAPPER.valueToTree(component("net.minecraft", version.version(), true)));
        if (loader != null) components.add(Json.MAPPER.valueToTree(component(loader, version.build(), false)));
        for (JsonNode c : pack.path("components")) {
            String uid = c.path("uid").asText("");
            boolean ours = uid.equals("net.minecraft") || have.containsKey(uid) && listOf("net.fabricmc.fabric-loader",
                    "org.quiltmc.quilt-loader", "net.neoforged").contains(uid);
            if (!ours && !c.path("dependencyOnly").asBoolean()) components.add(c); // something the player added
        }
        pack.set("components", components);
        Json.write(file, pack);
        return true;
    }

    /**
     * When Prism runs us before a launch, it saves its own copy of mmc-pack.json about 5 seconds after loading it
     * (while we run), which would undo a version change. Watches for that and redoes the change.
     */
    private void guardComponents(Lock.Game version) {
        Main.log("waiting a few seconds so Prism doesn't undo the version change");
        long deadline = System.nanoTime() + 7_000_000_000L;
        while (System.nanoTime() < deadline) {
            try {
                Thread.sleep(250);
                if (components(version)) Main.log("Prism saved its old versions; set them again");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (EvokerException e) {
                // mid-save; look again
            }
        }
    }


    /** Prism's component for a loader; plugin-server packs and vanilla have none (a vanilla client). */
    static String loaderUid(String loader) {
        switch (loader) {
            case "fabric":
                return "net.fabricmc.fabric-loader";
            case "quilt":
                return "org.quiltmc.quilt-loader";
            case "neoforge":
                return "net.neoforged";
            default:
                return null;
        }
    }

    private static Map<String, Object> component(String uid, String version, boolean important) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("uid", uid);
        c.put("version", version);
        if (important) c.put("important", true);
        return c;
    }

    /** The optional client entries as players choose them: the entries of a group together, any other alone. */
    private static Collection<List<String>> toggles(Lock lock) {
        Map<String, List<String>> toggles = new LinkedHashMap<>();
        lock.content().forEach((key, e) -> {
            if (!Boolean.TRUE.equals(e.optional()) || !e.sides().contains("client")) return;
            toggles.computeIfAbsent(e.group() == null ? "entry " + key : "group " + e.group(), k -> new ArrayList<>()).add(key);
        });
        return toggles.values();
    }

    /**
     * The player's answer to a toggle, or null if they have to be asked. An entry that joined a group follows the
     * answer to the rest of it. They are asked when none of it is known, or when it was put together from entries
     * with different answers (one that is installed but not known, as it was required until now, counts as a yes).
     */
    private static Boolean answer(List<String> toggle, Set<String> previous, Set<String> known) {
        if (toggle.stream().noneMatch(known::contains)) return null;
        Set<Boolean> answers = toggle.stream().filter(key -> known.contains(key) || previous.contains(key))
                .map(previous::contains).collect(Collectors.toSet());
        return answers.size() == 1 ? answers.iterator().next() : null;
    }

    /** A toggle as a question; its key is that of its first entry. A group is described by what is in it. */
    private static Dialogs.Choice choice(Lock lock, List<String> toggle, Set<String> previous) {
        String key = toggle.get(0);
        Lock.Entry e = lock.content().get(key);
        boolean selected = toggle.stream().anyMatch(previous::contains);
        if (e.group() == null) return new Dialogs.Choice(key, Compat.orElse(e.title(), key), e.description(), selected);
        return new Dialogs.Choice(key, e.group(), toggle.stream()
                .map(k -> Compat.orElse(lock.content().get(k).title(), k)).collect(Collectors.joining(", ")), selected);
    }

    /**
     * Asks about each optional entry or group not answered yet (known: the entries asked about before); previous
     * says what was chosen, or is installed now. Without a console, nothing is asked: new entries are left out.
     */
    Set<String> ask(Pack pack, Set<String> previous, Set<String> known) {
        Map<String, List<String>> open = new LinkedHashMap<>();
        Set<String> chosen = new TreeSet<>();
        for (List<String> toggle : toggles(pack.lock())) {
            Boolean answer = answer(toggle, previous, known);
            if (answer == null) open.put(toggle.get(0), toggle);
            else if (answer) chosen.addAll(toggle);
        }
        if (open.isEmpty()) return chosen;
        if (Terminal.console() == null && !Dialogs.available()) {
            List<String> entries = open.values().stream().flatMap(List::stream).collect(Collectors.toList());
            entries.stream().filter(previous::contains).forEach(chosen::add);
            long left = entries.stream().filter(k -> !previous.contains(k)).count();
            if (left > 0) {
                Main.log(left + " optional entries left out (no console to ask in); choose with: evoker client options \""
                        + pack.manifest().name() + "\"");
            }
            return chosen;
        }
        List<Dialogs.Choice> choices = open.values().stream().map(toggle -> choice(pack.lock(), toggle, previous))
                .collect(Collectors.toList());
        Set<String> yes = new TreeSet<>();
        if (Terminal.console() == null) {
            Set<String> answer = Dialogs.choose(pack.manifest().name(), choices);
            if (answer != null) yes = answer;
        } else {
            for (Dialogs.Choice c : choices) {
                String question = "Optional: " + c.title() + (c.description() == null ? "" : " (" + c.description() + ")")
                        + (c.selected() ? ", installed now. Keep it?" : ". Install it?");
                if (Main.ask(question, c.selected())) yes.add(c.key());
            }
        }
        yes.forEach(key -> chosen.addAll(open.get(key)));
        return chosen;
    }

    /**
     * Installs every client entry the pack needs (optional ones only if chosen, dependencies only if something
     * installed needs them), deletes files evoker installed that are no longer wanted, and records it all.
     */
    void apply(Pack pack, Set<String> chosen) {
        try (Progress progress = Dialogs.available() ? new Dialogs.ProgressWindow(pack.manifest().name()) : Terminal.install()) {
            apply(pack, chosen, progress);
        }
    }

    void apply(Pack pack, Set<String> chosen, Progress progress) {
        Lock lock = pack.lock();
        Installed before = read("installed.json", Installed.class);
        Installer installer = new Installer(game, http, progress);
        Map<String, String> names = FileNames.of(lock);
        Installer.Placed placed = new Installer.Placed(game, before == null ? listOf() : before.files(),
                Files.exists(state.resolve(Lock.FILE)) ? Lock.read(state) : Lock.empty());
        Set<String> files = placed.files, wanted = wanted(lock, pack.manifest().content().keySet(), chosen);
        progress.total(wanted.size() + Overrides.forSide(lock.overrideFiles(), "client").size());
        for (String key : wanted) {
            Lock.Entry entry = lock.content().get(key);
            String folder = folder(entry.type());
            if (folder == null) progress.next();
            else installer.expect(key, entry, game.resolve(folder), names.get(key), placed);
        }
        installer.start();
        for (String key : wanted) {
            Lock.Entry entry = lock.content().get(key);
            String folder = folder(entry.type());
            if (folder == null) continue;
            installer.place(key, entry, game.resolve(folder), names.get(key), placed,
                    (from, to) -> GameOptions.renamed(game, entry.type(), from, to));
        }
        installer.finish();
        if (before != null) {
            for (String old : before.files()) {
                if (!files.contains(old)) installer.delete("no longer wanted", game.resolve(old));
            }
        }
        if (lock.game() != null) ModIds.warnAboutDuplicates(game.resolve("mods"), lock.game().loader(), placed.keys);
        Map<String, String> overrides = Overrides.apply(game, "client", lock.overrideFiles(),
                before == null ? mapOf() : before.overrides(), source(), http, progress);
        DataFixer.write(state.resolve("installed.json"), new Installed(Compat.copyOf(files), overrides));
        DataFixer.write(state.resolve("options.json"), new Options(Compat.copyOf(chosen)));
        pack.manifest().write(state);
        lock.write(state);
    }

    /** Client entries to install: evoker.json entries (optional ones if chosen), then what they need. */
    static Set<String> wanted(Lock lock, Set<String> explicit, Set<String> chosen) {
        Set<String> wanted = new TreeSet<>();
        lock.content().forEach((key, e) -> {
            if (e.sides().contains("client") && explicit.contains(key) && (!Boolean.TRUE.equals(e.optional()) || chosen.contains(key))) {
                wanted.add(key);
            }
        });
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, Lock.Entry> e : lock.content().entrySet()) {
                List<String> by = e.getValue().requiredBy();
                if (!wanted.contains(e.getKey()) && e.getValue().sides().contains("client") && by != null
                        && by.stream().anyMatch(wanted::contains)) {
                    wanted.add(e.getKey());
                    grew = true;
                }
            }
        }
        return wanted;
    }

    /** Where a game folder keeps entries of a type; null for server-only types. */
    static String folder(String type) {
        switch (type) {
            case "mod":
                return "mods";
            case "resourcepack":
                return "resourcepacks";
            case "shaderpack":
                return "shaderpacks";
            default:
                return null;
        }
    }

    Pack.Source source() {
        return read("source.json", Pack.Source.class);
    }

    Options options() {
        Options options = read("options.json", Options.class);
        return options != null ? options : new Options(null);
    }

    Pack installedPack() {
        return new Pack(Manifest.read(state), Lock.read(state));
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

    /** A pack name as a folder name: characters Windows doesn't allow become '-'. */
    static String folderName(String name) {
        String folder = name.replaceAll("[<>:\"/\\\\|?*\\x00-\\x1f]", "-").trim();
        return folder.isEmpty() || folder.matches("\\.+") ? "pack" : folder;
    }

    /**
     * A value for Prism's INI files (QSettings): quoted, so commas and other special characters stay literal, and on
     * one line, so a value (a pack's name) can't add keys of its own, like a WrapperCommand that Prism would run.
     */
    static String quote(String value) {
        return '"' + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r")
                .replace("\t", "\\t").replaceAll("\\p{Cntrl}", "") + '"';
    }

    /** key=value pairs of a QSettings INI file, any section; quoted values unquoted. Missing file: empty. */
    static Map<String, String> readIni(Path file) {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(file)) return values;
        try {
            for (String line : Files.readAllLines(file)) {
                int eq = line.indexOf('=');
                if (line.startsWith("[") || line.startsWith(";") || eq < 0) continue;
                values.put(line.substring(0, eq).trim(), iniValue(line.substring(eq + 1).trim()));
            }
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
        return values;
    }

    /**
     * A QSettings INI value as text: quotes only group (they aren't part of the value) and backslash escapes apply
     * inside and outside them. Prism writes {@code \"$INST_JAVA\" ...} unquoted, for example.
     */
    static String iniValue(String raw) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '"') continue;
            if (c == '\\' && i + 1 < raw.length()) {
                char next = raw.charAt(++i);
                out.append(next == 'n' ? '\n' : next == 't' ? '\t' : next == 'r' ? '\r' : next);
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** Sets keys (values already in INI form) in the [General] section, keeping every other line. */
    static void setIni(Path file, Map<String, String> values) {
        List<String> lines;
        try {
            lines = new ArrayList<>(Files.exists(file) ? Files.readAllLines(file) : listOf());
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
        Map<String, String> missing = new LinkedHashMap<>(values);
        for (int i = 0; i < lines.size(); i++) {
            int eq = lines.get(i).indexOf('=');
            if (eq < 0) continue;
            String value = missing.remove(lines.get(i).substring(0, eq).trim());
            if (value != null) lines.set(i, lines.get(i).substring(0, eq) + "=" + value);
        }
        int general = lines.indexOf("[General]");
        if (general < 0) {
            lines.add(0, "[General]");
            general = 0;
        }
        int at = general + 1;
        for (Map.Entry<String, String> e : missing.entrySet()) lines.add(at++, e.getKey() + "=" + e.getValue());
        write(file, (String.join("\n", lines) + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static void write(Path file, byte[] data) {
        try {
            Files.createDirectories(file.getParent());
            Files.write(file, data);
        } catch (IOException e) {
            throw new EvokerException("cannot write " + file + ": " + e.getMessage(), e);
        }
    }
}
