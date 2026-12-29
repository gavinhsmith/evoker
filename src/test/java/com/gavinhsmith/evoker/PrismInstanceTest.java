package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.Collections;
import java.util.SortedMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static com.gavinhsmith.evoker.Compat.setOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** install <pack> as a Prism instance end to end, against a fake Prism data folder and upstream. */
class PrismInstanceTest {
    @TempDir
    Path prism;

    @TempDir
    Path packs;

    @TempDir
    Path user;

    final FakeApi api = new FakeApi();
    final Map<String, Lock.Entry> content = new TreeMap<>();
    final Map<String, Manifest.Content> wanted = new TreeMap<>();

    @BeforeEach
    void prismFolder() throws IOException {
        Signing.trust();
        System.setProperty("evoker.configDir", user.toString());
        Files.createDirectories(prism.resolve("instances"));
        Config.user().set("instanceDir", prism.resolve("instances").toString());
    }

    @AfterEach
    void close() {
        Signing.untrust();
        api.close();
        System.clearProperty("evoker.configDir");
    }

    private int run(String... args) {
        return Main.run(packs, api.apis(), args);
    }

    /** install, then what Prism runs before the new instance's first launch. */
    private int installAndLaunch(String pack) {
        int exit = run("install", pack);
        try (java.util.stream.Stream<Path> dirs = Files.list(prism.resolve("instances"))) {
            for (Path dir : dirs.collect(java.util.stream.Collectors.toList())) {
                if (Files.exists(dir.resolve(".evoker/source.json")) && !Files.exists(dir.resolve(".evoker/evoker.lock"))) {
                    exit += run("client", "sync", dir.toString());
                }
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return exit;
    }

    private Path pack() {
        return packs.resolve("pack");
    }

    private Path instance(String folder) {
        return prism.resolve("instances").resolve(folder);
    }

    /** An entry served at /files/<projectId>, its content the project id. */
    private void entry(String key, String type, String sides, String optional, String... requiredBy) {
        String id = key.substring(key.indexOf(':') + 1);
        api.bytes("/files/" + id, id.getBytes());
        content.put(key, new Lock.Entry(type, Manifest.sides(sides), optional == null ? null : true, optional, null, id,
                "v1", "1.0", api.base + "/files/" + id, "sha256:" + FakeServer.hash("SHA-256", id.getBytes()), null,
                requiredBy.length == 0 ? null : listOf(requiredBy)));
        if (requiredBy.length == 0) wanted.put(key, Manifest.Content.of("latest"));
    }

    private void writePack(String name, String side) {
        new Manifest(name, side, new Manifest.Game("1.21.4", "fabric", null), wanted).write(pack());
        new Lock(new Lock.Game("1.21.4", "fabric", "0.19.5"), null, content, Overrides.scan(pack())).write(pack());
    }

    /** sodium (client), lithium (server), iris (optional, needs irislib), a resource pack, a shader, a data pack. */
    private void fabricPack() {
        entry("modrinth:sodium", "mod", "client", null);
        entry("modrinth:lithium", "mod", "server", null);
        entry("modrinth:iris", "mod", "client", "Iris Shaders");
        entry("modrinth:irislib", "mod", "client", null, "modrinth:iris");
        entry("modrinth:faithful", "resourcepack", "client", null);
        entry("modrinth:bsl", "shaderpack", "client", null);
        entry("modrinth:terralith", "datapack", "server", null);
        writePack("My Pack", "both");
    }

    @Test
    void installCreatesAnInstanceWithTheClientContent() throws IOException {
        fabricPack();
        Files.write(pack().resolve("icon.png"), new byte[] {1, 2, 3});

        String out = Output.out(() -> assertEquals(0, installAndLaunch("pack")));

        Path dir = instance("My Pack");
        String cfg = Compat.readString(dir.resolve("instance.cfg"));
        assertTrue(cfg.contains("InstanceType=OneSix"), cfg);
        assertTrue(cfg.contains("name=\"My Pack\""), cfg);
        assertTrue(cfg.contains("iconKey=\"evoker-My Pack\""), cfg);
        assertTrue(Files.exists(prism.resolve("icons/evoker-My Pack.png")));
        assertEquals(prism.resolve("icons/evoker-My Pack.png").toAbsolutePath().normalize(), PrismInstance.icon(dir));
        JsonNode components = Json.MAPPER.readTree(dir.resolve("mmc-pack.json").toFile()).path("components");
        assertEquals("net.minecraft", components.get(0).path("uid").asText(""));
        assertEquals("1.21.4", components.get(0).path("version").asText(""));
        assertEquals("net.fabricmc.fabric-loader", components.get(1).path("uid").asText(""));
        assertEquals("0.19.5", components.get(1).path("version").asText(""));

        Path game = dir.resolve("minecraft");
        assertEquals("sodium", Compat.readString(game.resolve("mods/modrinth-sodium.jar")));
        assertEquals("faithful", Compat.readString(game.resolve("resourcepacks/modrinth-faithful.zip")));
        assertEquals("bsl", Compat.readString(game.resolve("shaderpacks/modrinth-bsl.zip")));
        assertFalse(Files.exists(game.resolve("mods/modrinth-lithium.jar")), "server-only");
        assertFalse(Files.exists(game.resolve("mods/modrinth-iris.jar")), "optional, and no console to ask in");
        assertFalse(Files.exists(game.resolve("mods/modrinth-irislib.jar")), "only an unchosen entry needs it");
        assertTrue(out.contains("1 optional entries left out"), out);
        assertTrue(Compat.readString(dir.resolve(".evoker/source.json")).contains("\"path\""));
    }

    @Test
    void installLeavesTheDownloadsToTheFirstLaunch() throws IOException {
        fabricPack();

        String out = Output.out(() -> assertEquals(0, run("client", "install", "pack")));

        Path dir = instance("My Pack");
        assertTrue(out.contains("launch it in Prism Launcher to download the pack"), out);
        assertFalse(Files.exists(dir.resolve("minecraft/mods")));
        assertFalse(Files.exists(dir.resolve(".evoker/evoker.lock")), "so the first launch asks to install");
        String err = Output.err(() -> assertEquals(1, run("client", "options", "My Pack")));
        assertTrue(err.contains("nothing is installed yet"), err);
        err = Output.err(() -> assertEquals(1, run("install", "pack")));
        assertTrue(err.contains("already installed"), err);

        String[] asked = {null};
        assertEquals(1, PrismInstance.sync(new Http(), api.apis().github(), dir.toString(), (manifest, readme) -> {
            asked[0] = manifest.name();
            return false;
        }, (name, message, changes, optional) -> PrismInstance.Answer.UPDATE));
        assertEquals("My Pack", asked[0]);
        assertFalse(Files.exists(dir.resolve("minecraft/mods")), "Quit installs nothing");
    }

    @Test
    void aNewInstanceGetsThePacksJvmOptionsAndLaterOnesAreOnlyMentioned() throws IOException {
        fabricPack();
        assertEquals(0, Main.run(pack(), api.apis(), "jvm", "client", "memory", "6G"));
        assertEquals(0, Main.run(pack(), api.apis(), "jvm", "client", "args", "-XX:+UseZGC", "-Dx=a b", "-Dy=it's"));
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));

        Path file = instance("My Pack").resolve("instance.cfg");
        Map<String, String> cfg = PrismInstance.readIni(file);
        assertEquals("true", cfg.get("OverrideMemory"));
        assertEquals("512", cfg.get("MinMemAlloc"));
        assertEquals("6144", cfg.get("MaxMemAlloc"));
        assertEquals("true", cfg.get("OverrideJavaArgs"));
        assertTrue(Compat.readString(file).contains("JvmArgs=\"-XX:+UseZGC \\\"-Dx=a b\\\" \\\"-Dy=it's\\\"\""), Compat.readString(file));

        assertEquals(0, Main.run(pack(), api.apis(), "jvm", "client", "memory", "8G"));
        Output.out(() -> assertEquals(0, run("client", "sync", "My Pack")));
        assertEquals("6144", PrismInstance.readIni(file).get("MaxMemAlloc"), "the player's from then on");
    }

    @Test
    void changedJvmOptionsAreAnUpdate() {
        fabricPack();
        Manifest manifest = Manifest.read(pack());
        Pack old = new Pack(manifest, Lock.read(pack()));
        Pack now = new Pack(manifest.withJvm(new Jvm(new Jvm.Options("8G", null), new Jvm.Options("4G", null))), old.lock());
        Pack serverOnly = new Pack(manifest.withJvm(new Jvm(null, new Jvm.Options("4G", null))), old.lock());

        assertEquals(listOf("suggested Java settings: 8G of memory (yours to set in Prism: Edit, Settings, Java)"),
                PrismInstance.updates(old, now, setOf(), setOf("modrinth:iris")));
        assertEquals(listOf(), PrismInstance.updates(now, now, setOf(), setOf("modrinth:iris")));
        assertEquals(listOf(), PrismInstance.updates(old, serverOnly, setOf(), setOf("modrinth:iris")));
    }

    @Test
    void clientOverridesGoIntoTheGameFolder() throws IOException {
        Files.createDirectories(pack().resolve("overrides/config"));
        Compat.writeString(pack().resolve("overrides/config/a.toml"), "both");
        Files.createDirectories(pack().resolve("client-overrides"));
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "renderDistance:12");
        Files.createDirectories(pack().resolve("server-overrides"));
        Compat.writeString(pack().resolve("server-overrides/server.properties"), "motd=x");
        fabricPack();

        Output.out(() -> assertEquals(0, installAndLaunch("pack")));

        Path game = instance("My Pack").resolve("minecraft");
        assertEquals("both", Compat.readString(game.resolve("config/a.toml")));
        assertEquals("renderDistance:12", Compat.readString(game.resolve("options.txt")));
        assertFalse(Files.exists(game.resolve("server.properties")));
    }

    /** A pack folder zipped under top/ (as GitHub's source zips have it), or at the root when top is empty. */
    static byte[] zip(Path pack, String top) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes); Stream<Path> files = Files.walk(pack)) {
            for (Path f : files.filter(Files::isRegularFile).collect(Collectors.toList())) {
                zip.putNextEntry(new ZipEntry(top + pack.relativize(f).toString().replace('\\', '/')));
                zip.write(Files.readAllBytes(f));
            }
        }
        return bytes.toByteArray();
    }

    /** Serves the pack folder at /pack.zip. */
    private String zipPack() throws IOException {
        api.bytes("/pack.zip", zip(pack(), "pack-main/"));
        return api.base + "/pack.zip";
    }

    @Test
    void aZippedPackInstallsAndUpdates() throws IOException {
        Files.createDirectories(pack().resolve("overrides/config"));
        Compat.writeString(pack().resolve("overrides/config/a.toml"), "v1");
        Files.write(pack().resolve("icon.png"), new byte[] {1, 2, 3});
        fabricPack();
        String url = zipPack();

        Output.out(() -> assertEquals(0, installAndLaunch(url)));

        Path game = instance("My Pack").resolve("minecraft");
        assertTrue(Files.exists(game.resolve("mods/modrinth-sodium.jar")));
        assertEquals("v1", Compat.readString(game.resolve("config/a.toml")));
        assertTrue(Files.exists(prism.resolve("icons/evoker-My Pack.png")));

        Compat.writeString(pack().resolve("overrides/config/a.toml"), "v2");
        entry("modrinth:lambdynamiclights", "mod", "client", null);
        new Lock(new Lock.Game("1.21.4", "fabric", "0.19.5"), null, content, Overrides.scan(pack())).write(pack());
        writePack("My Pack", "both");
        zipPack();

        Output.out(() -> assertEquals(0, update()));

        assertTrue(Files.exists(game.resolve("mods/modrinth-lambdynamiclights.jar")));
        assertEquals("v2", Compat.readString(game.resolve("config/a.toml")));
    }

    @Test
    void aLocalZippedPackInstallsAndUpdatesLikeAFolder() throws IOException {
        Files.createDirectories(pack().resolve("overrides/config"));
        Compat.writeString(pack().resolve("overrides/config/a.toml"), "v1");
        Files.write(pack().resolve("icon.png"), new byte[] {1, 2, 3});
        fabricPack();
        Path zip = packs.resolve("pack.zip");
        Files.write(zip, zip(pack(), ""));

        Output.out(() -> assertEquals(0, installAndLaunch("pack.zip")));

        Path game = instance("My Pack").resolve("minecraft");
        assertTrue(Files.exists(game.resolve("mods/modrinth-sodium.jar")));
        assertEquals("v1", Compat.readString(game.resolve("config/a.toml")));
        assertTrue(Files.exists(prism.resolve("icons/evoker-My Pack.png")));
        assertTrue(Compat.readString(instance("My Pack").resolve(".evoker/source.json")).contains("pack.zip"));

        Compat.writeString(pack().resolve("overrides/config/a.toml"), "v2");
        entry("modrinth:lambdynamiclights", "mod", "client", null);
        writePack("My Pack", "both");
        Files.write(zip, zip(pack(), ""));

        Output.out(() -> assertEquals(0, update()));

        assertTrue(Files.exists(game.resolve("mods/modrinth-lambdynamiclights.jar")));
        assertEquals("v2", Compat.readString(game.resolve("config/a.toml")));

        Files.delete(zip);
        String err = Output.err(() -> assertEquals(0, update()));
        assertTrue(err.contains("cannot fetch the pack"), err);
        assertTrue(Files.exists(game.resolve("mods/modrinth-sodium.jar")));
    }

    @Test
    void aBrokenZippedPackDoesNotBlockTheLaunch() throws IOException {
        fabricPack();
        String url = zipPack();
        Output.out(() -> assertEquals(0, installAndLaunch(url)));
        api.bytes("/pack.zip", "not a zip".getBytes());

        String err = Output.err(() -> assertEquals(0, update()));

        assertTrue(err.contains("cannot fetch the pack"), err);
        assertTrue(Files.exists(instance("My Pack").resolve("minecraft/mods/modrinth-sodium.jar")));
    }

    @Test
    void aZipWithoutAPackIsRefused() throws IOException {
        fabricPack();
        Files.delete(pack().resolve(Manifest.FILE));
        String url = zipPack();

        String err = Output.err(() -> assertEquals(1, run("install", url)));

        assertTrue(err.contains("no evoker.json in " + url), err);
    }

    @Test
    void choosingAnOptionalEntryInstallsItAndItsDependencies() throws IOException {
        fabricPack();
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
        PrismInstance instance = new PrismInstance(instance("My Pack"), new Http());
        Pack pack = instance.installedPack();
        Path mods = instance("My Pack").resolve("minecraft/mods");

        instance.apply(pack, setOf("modrinth:iris"));
        assertEquals("irislib", Compat.readString(mods.resolve("modrinth-irislib.jar")));
        assertEquals(listOf("modrinth:iris"), instance.options().chosen());

        Compat.writeString(mods.resolve("mine.jar"), "mine");
        Output.out(() -> instance.apply(pack, setOf()));
        assertFalse(Files.exists(mods.resolve("modrinth-iris.jar")));
        assertFalse(Files.exists(mods.resolve("modrinth-irislib.jar")));
        assertEquals("mine", Compat.readString(mods.resolve("mine.jar")), "files you add stay");
    }

    @Test
    void installingAgainIsAnErrorButAnotherPackWithTheSameNameGetsANumber() throws IOException {
        fabricPack();
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));

        String err = Output.err(() -> assertEquals(1, run("install", "pack")));
        assertTrue(err.contains("already installed"), err);

        Files.createDirectories(packs.resolve("other"));
        Files.copy(pack().resolve(Manifest.FILE), packs.resolve("other").resolve(Manifest.FILE));
        Files.copy(pack().resolve(Lock.FILE), packs.resolve("other").resolve(Lock.FILE));
        Output.out(() -> assertEquals(0, installAndLaunch("other")));
        assertTrue(Files.exists(instance("My Pack (2)").resolve("instance.cfg")));
    }

    @Test
    void serverPacksAreRefused() {
        writePack("Plugins", "server");
        String err = Output.err(() -> assertEquals(1, run("install", "pack")));
        assertTrue(err.contains("is a server pack"), err);
    }

    @Test
    void aMissingInstanceFolderSaysHowToSetIt() {
        writePack("P", "client");
        Config.user().set("instanceDir", prism.resolve("nowhere").toString());
        String err = Output.err(() -> assertEquals(1, run("install", "pack")));
        assertTrue(err.contains("evoker config instanceDir"), err);
    }

    @Test
    void optionsNeedsAConsole() {
        fabricPack();
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
        String err = Output.err(() -> assertEquals(1, run("client", "options", "My Pack")));
        assertTrue(err.contains("needs a console"), err);
        err = Output.err(() -> assertEquals(1, run("client", "options", "Nope")));
        assertTrue(err.contains("no pack named Nope"), err);
    }

    private void installFabricPack() {
        fabricPack();
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
    }

    private int update() {
        return run("client", "sync", instance("My Pack").toString());
    }

    @Test
    void aPackNameCantAddKeysToInstanceCfg() throws IOException {
        String name = "My Pack\nWrapperCommand=sh -c evil\r\nPostExitCommand=x\t\u0001";
        entry("modrinth:sodium", "mod", "client", null);
        writePack(name, "client");
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));

        Path cfg = instance(PrismInstance.folderName(name)).resolve("instance.cfg");
        Map<String, String> values = PrismInstance.readIni(cfg);
        assertFalse(values.containsKey("WrapperCommand"), Compat.readString(cfg));
        assertFalse(values.containsKey("PostExitCommand"), Compat.readString(cfg));
        assertEquals("My Pack\nWrapperCommand=sh -c evil\r\nPostExitCommand=x\t", values.get("name"),
                "the name, line breaks and all, as Prism reads it; other control characters dropped");
    }

    @Test
    void installSetsThePreLaunchCommand() {
        installFabricPack();

        Map<String, String> cfg = PrismInstance.readIni(instance("My Pack").resolve("instance.cfg"));

        assertEquals("true", cfg.get("OverrideCommands"));
        assertEquals("\"$INST_JAVA\" -jar \"" + Main.jar() + "\" client sync \"$INST_DIR\"", cfg.get("PreLaunchCommand"));
    }

    @Test
    void updateInstallsWhatChangedAndLetsTheLaunchGoOn() throws IOException {
        installFabricPack();
        entry("modrinth:entity-culling", "mod", "client", null);
        content.remove("modrinth:bsl");
        writePack("My Pack", "both");

        String out = Output.out(() -> assertEquals(0, update()));

        Path game = instance("My Pack").resolve("minecraft");
        assertTrue(Files.exists(game.resolve("mods/modrinth-entity-culling.jar")));
        assertFalse(Files.exists(game.resolve("shaderpacks/modrinth-bsl.zip")));
        assertTrue(out.contains("+ modrinth:entity-culling"), out);
    }

    @Test
    void aNewGameVersionStopsTheLaunchOnce() throws IOException {
        installFabricPack();
        Path mmc = instance("My Pack").resolve("mmc-pack.json");
        // What Prism makes of it on the first launch: dependencies and cached fields added, plus a player's own component.
        Compat.writeString(mmc, "{\"components\": [\n"
                + "  {\"uid\": \"org.lwjgl3\", \"version\": \"3.3.3\", \"dependencyOnly\": true},\n"
                + "  {\"uid\": \"net.minecraft\", \"version\": \"1.21.4\", \"important\": true, \"cachedVersion\": \"1.21.4\"},\n"
                + "  {\"uid\": \"net.fabricmc.intermediary\", \"version\": \"1.21.4\", \"dependencyOnly\": true},\n"
                + "  {\"uid\": \"net.fabricmc.fabric-loader\", \"version\": \"0.19.5\"},\n"
                + "  {\"uid\": \"custom.agent\", \"version\": \"1\"}\n"
                + "], \"formatVersion\": 1}\n");
        new Lock(new Lock.Game("1.21.5", "fabric", "0.20.0"), null, content).write(pack());

        String out = Output.out(() -> assertEquals(1, update()));

        assertTrue(out.contains("My Pack was updated to Minecraft 1.21.5 (fabric 0.20.0). Press Launch again."), out);
        JsonNode components = Json.MAPPER.readTree(mmc.toFile()).path("components");
        assertEquals(3, components.size(), components.toString());
        assertEquals("1.21.5", components.get(0).path("version").asText(""));
        assertEquals("0.20.0", components.get(1).path("version").asText(""));
        assertEquals("custom.agent", components.get(2).path("uid").asText(""), "the player's own component stays");

        assertEquals(0, update(), "the next launch goes ahead");

        // Prism saved its old copy over ours: the next update puts it right again.
        Compat.writeString(mmc, Compat.readString(mmc).replace("1.21.5", "1.21.4"));
        Output.out(() -> assertEquals(1, update()));
    }

    @Test
    void aDifferentLoaderReplacesTheOldOne() throws IOException {
        installFabricPack();
        new Lock(new Lock.Game("1.21.4", "quilt", "0.29.2"), null, content).write(pack());

        Output.out(() -> assertEquals(1, update()));

        String mmc = Compat.readString(instance("My Pack").resolve("mmc-pack.json"));
        assertTrue(mmc.contains("org.quiltmc.quilt-loader") && !mmc.contains("fabric-loader"), mmc);
    }

    @Test
    void anUnreachablePackDoesNotBlockTheLaunch() throws IOException {
        installFabricPack();
        Files.delete(pack().resolve(Lock.FILE));

        String err = Output.err(() -> assertEquals(0, update()));

        assertTrue(err.contains("cannot fetch the pack"), err);
        assertTrue(Files.exists(instance("My Pack").resolve("minecraft/mods/modrinth-sodium.jar")));
    }

    @Test
    void newOptionalEntriesAreLeftOutWithoutAConsoleAndEarlierAnswersStay() throws IOException {
        installFabricPack();
        PrismInstance instance = new PrismInstance(instance("My Pack"), new Http());
        instance.apply(instance.installedPack(), setOf("modrinth:iris"));
        entry("modrinth:distant-horizons", "mod", "client", "Distant Horizons");
        writePack("My Pack", "both");

        String out = Output.out(() -> assertEquals(0, update()));

        Path mods = instance("My Pack").resolve("minecraft/mods");
        assertTrue(Files.exists(mods.resolve("modrinth-iris.jar")), "chosen before");
        assertFalse(Files.exists(mods.resolve("modrinth-distant-horizons.jar")));
        assertTrue(out.contains("1 optional entries left out"), out);
    }

    /** Puts an entry that is in the pack into an optional group. */
    private void group(String key, String group) {
        content.put(key, content.get(key).withOptional(true, group));
    }

    private Set<String> chosen() {
        return new TreeSet<>(new PrismInstance(instance("My Pack"), new Http()).options().chosen());
    }

    private void choose(String... keys) {
        PrismInstance instance = new PrismInstance(instance("My Pack"), new Http());
        Output.out(() -> instance.apply(instance.installedPack(), setOf(keys)));
    }

    @Test
    void anEntryThatJoinsAGroupFollowsItsAnswer() throws IOException {
        entry("modrinth:iris", "mod", "client", "Iris");
        entry("modrinth:bsl", "shaderpack", "client", "BSL");
        group("modrinth:iris", "Shaders");
        group("modrinth:bsl", "Shaders");
        writePack("My Pack", "both");
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
        assertEquals(setOf(), chosen());

        entry("modrinth:photon", "shaderpack", "client", "Photon");
        group("modrinth:photon", "Shaders");
        writePack("My Pack", "both");
        assertEquals(0, sync(instance("My Pack"), PrismInstanceTest::neverAsked), "said no to the group: not an update");
        assertEquals(setOf(), chosen());

        choose("modrinth:iris", "modrinth:bsl", "modrinth:photon");
        entry("modrinth:solas", "shaderpack", "client", "Solas");
        group("modrinth:solas", "Shaders");
        writePack("My Pack", "both");
        String out = Output.out(() -> assertEquals(0, update()));
        assertTrue(!out.contains("left out"), out);
        assertEquals(setOf("modrinth:iris", "modrinth:bsl", "modrinth:photon", "modrinth:solas"), chosen());
        assertTrue(Files.exists(instance("My Pack").resolve("minecraft/shaderpacks/modrinth-solas.zip")));
    }

    @Test
    void aGroupOfEntriesWithDifferentAnswersIsAskedAbout() throws IOException {
        entry("modrinth:iris", "mod", "client", "Iris");
        entry("modrinth:bsl", "shaderpack", "client", "BSL");
        writePack("My Pack", "both");
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
        choose("modrinth:iris");

        group("modrinth:iris", "Shaders");
        group("modrinth:bsl", "Shaders");
        writePack("My Pack", "both");
        List<String> asked = new java.util.ArrayList<>();
        String out = Output.out(() -> assertEquals(0, sync(instance("My Pack"), (name, message, changes, optional) -> {
            asked.addAll(changes);
            return PrismInstance.Answer.UPDATE;
        })));

        assertEquals(listOf("modrinth:bsl: added 1.0"), asked);
        assertTrue(out.contains("1 optional entries left out"), out);
        assertEquals(setOf("modrinth:iris"), chosen(), "nobody to ask: what was installed stays");
    }

    @Test
    void anUnchosenEntryThatAnotherNeedsStaysUnchosen() throws IOException {
        entry("modrinth:iris", "mod", "client", "Iris");
        entry("modrinth:lib", "mod", "client", "Lib");
        content.put("modrinth:lib", content.get("modrinth:lib").withRequiredBy(listOf("modrinth:iris")));
        writePack("My Pack", "both");
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
        choose("modrinth:iris");

        Output.out(() -> assertEquals(0, update()));

        assertEquals(setOf("modrinth:iris"), chosen());
        assertTrue(Files.exists(instance("My Pack").resolve("minecraft/mods/modrinth-lib.jar")));
    }

    @Test
    void installingReportsProgressForEveryFileAndNamesTheDownloads() throws IOException {
        Files.createDirectories(pack().resolve("client-overrides"));
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "renderDistance:12");
        installFabricPack();
        PrismInstance instance = new PrismInstance(instance("My Pack"), new Http());
        Files.delete(instance("My Pack").resolve("minecraft/mods/modrinth-sodium.jar"));
        List<String> heard = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        Progress progress = new Progress() {
            @Override
            public void total(int files) {
                heard.add("total " + files);
            }

            @Override
            public void next() {
                heard.add("next");
            }

            @Override
            public void atOnce(int downloads) {
                heard.add(downloads + " at once");
            }

            @Override
            public Download file(String name) {
                heard.add(name);
                return new Download() {
                    @Override
                    public void bytes(long read, long length) {
                        heard.add(read + "/" + length);
                    }

                    @Override
                    public void close() {
                        heard.add("closed");
                    }
                };
            }
        };

        Output.out(() -> instance.apply(instance.installedPack(), setOf(), progress));

        // bsl, faithful, sodium, options.txt
        assertEquals(listOf("total 4", "next", "next", "1 at once", "modrinth:sodium 1.0", "6/6", "closed", "next", "next"), heard);
    }

    @Test
    void aLargerInstallAsksHowBigTheFilesAreThatWait() throws Exception {
        for (int i = 10; i < 30; i++) entry("modrinth:mod" + i, "mod", "client", null);
        writePack("My Pack", "both");
        Path dir = exportAndImport(zipPack(), "Imported");
        Map<String, Long> sizes = new java.util.concurrent.ConcurrentHashMap<>();
        java.util.concurrent.CountDownLatch sized = new java.util.concurrent.CountDownLatch(1);
        Progress progress = new Progress() {
            @Override
            public void expect(String name, long length) {
                if (length >= 0) sized.countDown();
                sizes.put(name, length);
            }

            @Override
            public Download file(String name) {
                try {
                    assertTrue(sized.await(20, java.util.concurrent.TimeUnit.SECONDS), "sizes come while files download");
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
                return Download.NONE;
            }
        };
        Pack pack = new Pack(Manifest.read(pack()), Lock.read(pack()));

        Output.out(() -> new PrismInstance(dir, new Http()).apply(pack, setOf(), progress));

        assertEquals(20, sizes.size());
        assertTrue(sizes.containsValue(5L) && !sizes.containsValue(0L), sizes.toString());
        assertTrue(Files.exists(dir.resolve("minecraft/mods/modrinth-mod29.jar")));
        assertTrue(api.heads.get() > 0 && api.heads.get() <= 14, "not for the six that are downloading: " + api.heads);
    }

    @Test
    void anEntryThatBecomesOptionalStaysInstalled() throws IOException {
        installFabricPack();
        entry("modrinth:sodium", "mod", "client", "Sodium");
        writePack("My Pack", "both");

        String out = Output.out(() -> assertEquals(0, update()));

        assertTrue(Files.exists(instance("My Pack").resolve("minecraft/mods/modrinth-sodium.jar")), "installed before");
        assertFalse(out.contains("left out"), out);
        assertTrue(new PrismInstance(instance("My Pack"), new Http()).options().chosen().contains("modrinth:sodium"));
    }

    @Test
    void updateRepairsThePreLaunchCommandAndKeepsTheRestOfInstanceCfg() throws IOException {
        installFabricPack();
        Path cfg = instance("My Pack").resolve("instance.cfg");
        Compat.writeString(cfg, Compat.readString(cfg).replaceAll("PreLaunchCommand=.*", "PreLaunchCommand=\"old\"")
                + "lastLaunchTime=123\n");

        String out = Output.out(() -> assertEquals(0, update()));

        Map<String, String> values = PrismInstance.readIni(cfg);
        assertEquals(PrismInstance.preLaunchCommand(), values.get("PreLaunchCommand"));
        assertEquals("123", values.get("lastLaunchTime"));
        assertTrue(out.contains("pointed the pre-launch command"), out);
        assertFalse(Output.out(() -> assertEquals(0, update())).contains("pointed"), "written only when it changed");
    }

    @Test
    void olderInstancesStillRunClientUpdateAndAreMovedToClientSync() throws IOException {
        installFabricPack();
        Path cfg = instance("My Pack").resolve("instance.cfg");
        Compat.writeString(cfg, Compat.readString(cfg).replace(" client sync ", " client update "));

        Output.out(() -> assertEquals(0, run("client", "update", instance("My Pack").toString())));

        assertTrue(PrismInstance.readIni(cfg).get("PreLaunchCommand").contains(" client sync "));
    }

    @Test
    void installServerPointsAtServerInstall() {
        String err = Output.err(() -> assertEquals(1, run("install", "server", "pack")));
        assertTrue(err.contains("evoker server install pack"), err);
    }

    @Test
    void theHookSurvivesPrismRewritingInstanceCfg() throws IOException {
        installFabricPack();
        Path cfg = instance("My Pack").resolve("instance.cfg");
        // How Prism 11 saves it: unquoted, escapes kept.
        String prism = PrismInstance.preLaunchCommand().replace("\\", "\\\\").replace("\"", "\\\"");
        Compat.writeString(cfg, Compat.readString(cfg).replaceAll("PreLaunchCommand=.*",
                java.util.regex.Matcher.quoteReplacement("PreLaunchCommand=" + prism)));

        assertFalse(Output.out(() -> assertEquals(0, update())).contains("pointed"));
    }

    // --- export prism: an instance players import, with its own evoker.jar ---

    /** The pack exported as a Prism instance zip with a fake evoker.jar, unpacked where Prism would import it. */
    private Path exportAndImport(String url, String folder) throws IOException {
        return exportAndImport(url, folder, new java.util.TreeMap<>());
    }

    private Path exportAndImport(String url, String folder, SortedMap<String, Path> files) throws IOException {
        Path jar = packs.resolve("evoker.jar");
        Compat.writeString(jar, "bundled evoker");
        SortedMap<String, byte[]> entries = PrismInstance.export(Manifest.read(pack()), Lock.read(pack()), Pack.Source.of(url, null),
                Pack.icon(new Http(), Pack.Source.of(null, pack().toString())), jar);
        Path zip = packs.resolve("exported.zip");
        Main.writeZip(zip, entries, files);
        Path dir = instance(folder);
        try (ZipFile z = new ZipFile(zip.toFile())) {
            for (ZipEntry e : Collections.list(z.entries())) {
                Path target = dir.resolve(e.getName());
                Files.createDirectories(target.getParent());
                try (InputStream in = z.getInputStream(e)) {
                    Files.copy(in, target);
                }
            }
        }
        return dir;
    }

    private static PrismInstance.Answer neverAsked(String pack, String message, List<String> changes, boolean optional) {
        throw new AssertionError("asked about an update: " + changes);
    }

    /** Says yes to a new evoker, and expects no question about the pack. */
    private final PrismInstance.AskToUpdate updateEvoker = PrismInstanceTest::neverAsked;

    private int sync(Path dir, PrismInstance.AskToUpdate ask) {
        return PrismInstance.sync(new Http(), api.base + "/github", dir.toString(), (pack, readme) -> true, ask);
    }

    @Test
    void theFirstLaunchAsksUntilThePackIsInstalled() throws IOException {
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Imported");
        List<String> asked = new java.util.ArrayList<>();

        String out = Output.out(() -> assertEquals(1, PrismInstance.sync(new Http(), api.base + "/github", dir.toString(),
                (pack, readme) -> !asked.add(pack.name()), PrismInstanceTest::neverAsked), "quit: the launch stops"));

        assertTrue(out.contains("nothing was installed"), out);
        assertFalse(Files.exists(dir.resolve("minecraft/mods")));
        for (int launch = 0; launch < 2; launch++) {
            Output.out(() -> assertEquals(0, PrismInstance.sync(new Http(), api.base + "/github", dir.toString(),
                    (pack, readme) -> asked.add(pack.name()), PrismInstanceTest::neverAsked)));
        }
        assertEquals(listOf("My Pack", "My Pack"), asked, "again after quitting, not once it is installed");
        assertTrue(Files.exists(dir.resolve("minecraft/mods/modrinth-sodium.jar")));
    }

    @Test
    void theFirstLaunchShowsTheReadmeAndAnUpdateItsNewMessageOnce() throws IOException {
        fabricPack();
        Compat.writeString(pack().resolve("README.md"), "# Hello\n");
        Compat.writeString(pack().resolve("UPDATE.md"), "First version");
        Path dir = exportAndImport(zipPack(), "Imported");
        List<String> shown = new java.util.ArrayList<>();
        Output.out(() -> PrismInstance.sync(new Http(), api.base + "/github", dir.toString(),
                (pack, readme) -> shown.add(readme), PrismInstanceTest::neverAsked));
        assertEquals(listOf("# Hello"), shown);
        shown.clear();
        PrismInstance.Answer[] answer = {PrismInstance.Answer.UPDATE};
        PrismInstance.AskToUpdate ask = (name, message, changes, optional) -> {
            shown.add(message);
            return answer[0];
        };

        entry("modrinth:one", "mod", "client", null);
        writePack("My Pack", "both");
        zipPack();
        Output.out(() -> sync(dir, ask));
        assertEquals(java.util.Collections.singletonList(null), shown, "the message from the first install isn't news");
        shown.clear();

        entry("modrinth:two", "mod", "client", null);
        writePack("My Pack", "both");
        Compat.writeString(pack().resolve("UPDATE.md"), "**Two** is new");
        zipPack();
        answer[0] = PrismInstance.Answer.PLAY;
        Output.out(() -> sync(dir, ask));
        answer[0] = PrismInstance.Answer.UPDATE;
        Output.out(() -> sync(dir, ask));
        assertEquals(listOf("**Two** is new", "**Two** is new"), shown, "again after playing the old version");
        assertEquals(0, sync(dir, PrismInstanceTest::neverAsked));
    }

    @Test
    void anExportedInstanceInstallsThePackOnItsFirstLaunch() throws IOException {
        Files.createDirectories(pack().resolve("client-overrides"));
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "renderDistance:12");
        Files.write(pack().resolve("icon.png"), new byte[] {1, 2, 3});
        fabricPack();
        String url = zipPack();

        Path dir = exportAndImport(url, "Imported");

        Map<String, String> cfg = PrismInstance.readIni(dir.resolve("instance.cfg"));
        assertEquals("My Pack", cfg.get("name"));
        assertEquals("true", cfg.get("OverrideCommands"));
        assertEquals("\"$INST_JAVA\" -jar \"$INST_DIR/.evoker/evoker.jar\" client sync \"$INST_DIR\"",
                cfg.get("PreLaunchCommand"));
        assertEquals("evoker-My Pack", cfg.get("iconKey"));
        assertTrue(Files.exists(dir.resolve("evoker-My Pack.png")), "Prism imports <iconKey>.png from the instance");
        assertEquals("bundled evoker", Compat.readString(dir.resolve(".evoker/evoker.jar")));
        assertTrue(Compat.readString(dir.resolve("mmc-pack.json")).contains("\"0.19.5\""));
        assertFalse(Files.exists(dir.resolve("minecraft/mods")), "content comes on the first launch");

        String out = Output.out(() -> assertEquals(0, sync(dir, PrismInstanceTest::neverAsked)));

        Path game = dir.resolve("minecraft");
        assertEquals("sodium", Compat.readString(game.resolve("mods/modrinth-sodium.jar")));
        assertEquals("renderDistance:12", Compat.readString(game.resolve("options.txt")));
        assertFalse(Files.exists(game.resolve("mods/modrinth-lithium.jar")), "server-only");
        assertTrue(out.contains("+ modrinth:sodium"), out);
        assertTrue(out.contains("1 optional entries left out"), out);
        assertTrue(out.contains("3 added") && !out.contains("+ modrinth:iris"), "only what was installed: " + out);
        assertFalse(out.contains("pointed"), "the exported hook stays as it is");
        assertTrue(Files.exists(dir.resolve(".evoker/installed.json")));

        // Launches after that are ordinary updates.
        assertEquals(0, sync(dir, PrismInstanceTest::neverAsked));
    }

    private SortedMap<String, Path> files() {
        return PrismInstance.files(new Http(), pack(), Manifest.read(pack()), Lock.read(pack()));
    }

    @Test
    void aFullExportDownloadsNothingOnItsFirstLaunch() throws IOException {
        Files.createDirectories(pack().resolve("client-overrides"));
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "renderDistance:12");
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Imported", files());
        Path game = dir.resolve("minecraft");
        assertEquals("sodium", Compat.readString(game.resolve("mods/modrinth-sodium.jar")));
        assertEquals("iris", Compat.readString(game.resolve("mods/modrinth-iris.jar")), "optional, but maybe wanted");
        assertEquals("renderDistance:12", Compat.readString(game.resolve("options.txt")));
        assertFalse(Files.exists(game.resolve("mods/modrinth-lithium.jar")), "server-only");
        List<String> asked = new java.util.ArrayList<>();
        int before = api.hits.get();

        String out = Output.out(() -> assertEquals(0, PrismInstance.sync(new Http(), api.base + "/github", dir.toString(),
                (pack, readme) -> asked.add(pack.name()), PrismInstanceTest::neverAsked)));

        assertEquals(listOf("My Pack"), asked, "still a first launch");
        assertFalse(out.contains("downloading"), out);
        assertTrue(api.hits.get() - before <= 2, "the pack, and evoker's own update");
        assertTrue(Files.exists(game.resolve("mods/modrinth-sodium.jar")));
        assertFalse(Files.exists(game.resolve("mods/modrinth-iris.jar")), "nobody chose it");
        assertFalse(Files.exists(game.resolve("mods/modrinth-irislib.jar")));
        assertEquals(0, sync(dir, PrismInstanceTest::neverAsked));
    }

    @Test
    void aFullExportOfAnOlderPackCatchesUpOnItsFirstLaunch() throws IOException {
        Files.createDirectories(pack().resolve("client-overrides"));
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "renderDistance:12");
        fabricPack();
        SortedMap<String, Path> old = files();
        content.remove("modrinth:bsl");
        entry("modrinth:new", "mod", "client", null);
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "renderDistance:16");
        writePack("My Pack", "both");
        Path dir = exportAndImport(zipPack(), "Imported", old);

        String out = Output.out(() -> assertEquals(0, sync(dir, PrismInstanceTest::neverAsked)));

        Path game = dir.resolve("minecraft");
        assertTrue(out.contains("downloading modrinth:new") && !out.contains("downloading modrinth:sodium"), out);
        assertTrue(Files.exists(game.resolve("mods/modrinth-new.jar")));
        assertFalse(Files.exists(game.resolve("shaderpacks/modrinth-bsl.zip")));
        assertEquals("renderDistance:16", Compat.readString(game.resolve("options.txt")));
    }

    @Test
    void aFullExportNeedsEveryFile() {
        fabricPack();
        api.bytes("/files/sodium", "changed".getBytes());
        Output.err(() -> {
            EvokerException e = org.junit.jupiter.api.Assertions.assertThrows(EvokerException.class, this::files);
            assertTrue(e.getMessage().contains("missing minecraft/mods/modrinth-sodium.jar"), e.getMessage());
        });
        String err = Output.err(() -> assertEquals(1, Main.run(pack(), api.apis(), "export", "mrpack", "--full")));
        assertTrue(err.contains("--full is for export prism"), err);
    }

    @Test
    void anExportedInstanceWhosePackIsUnreachableStopsItsFirstLaunch() throws IOException {
        fabricPack();
        Path dir = exportAndImport(api.base + "/nowhere/", "Imported");

        String out = Output.out(() -> assertEquals(1, sync(dir, PrismInstanceTest::neverAsked)));

        assertTrue(out.contains("cannot download the pack"), out);
        assertFalse(Files.exists(dir.resolve(".evoker/installed.json")));
    }

    @Test
    void theExportedHookIsRepairedToTheBundledJar() throws IOException {
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Imported");
        Path cfg = dir.resolve("instance.cfg");
        Compat.writeString(cfg, Compat.readString(cfg).replaceAll("PreLaunchCommand=.*", "PreLaunchCommand=\"old\""));

        String out = Output.out(() -> assertEquals(0, sync(dir, PrismInstanceTest::neverAsked)));

        assertEquals(PrismInstance.BUNDLED_COMMAND, PrismInstance.readIni(cfg).get("PreLaunchCommand"));
        assertTrue(out.contains("pointed the pre-launch command at " + dir.resolve(".evoker/evoker.jar")), out);
    }

    @Test
    void exportPrismNeedsAPackUrlAndAJar() {
        fabricPack();
        String err = Output.err(() -> assertEquals(1, Main.run(pack(), api.apis(), "export", "prism", "./pack")));
        assertTrue(err.contains("needs the pack's URL"), err);
        err = Output.err(() -> assertEquals(1, Main.run(pack(), api.apis(), "export", "prism")));
        assertTrue(err.contains("usage: evoker export prism <pack-url>"), err);
        // Tests run from the classes folder, not a jar.
        err = Output.err(() -> assertEquals(1, Main.run(pack(), api.apis(), "export", "prism", api.base + "/pack/")));
        assertTrue(err.contains("evoker isn't running from a jar"), err);
        assertTrue(!err.contains("isn't encrypted"), "the test server is this computer: " + err);
        err = Output.err(() -> Main.run(pack(), api.apis(), "export", "prism", "http://pack.example.invalid/"));
        assertTrue(err.contains("fetch the pack from http://pack.example.invalid/, which isn't encrypted"), err);
    }

    @Test
    void serverPacksCantBeExportedForPrism() throws IOException {
        writePack("Plugins", "server");
        Compat.writeString(packs.resolve("evoker.jar"), "x");
        EvokerException e = org.junit.jupiter.api.Assertions.assertThrows(EvokerException.class, () -> PrismInstance.export(
                Manifest.read(pack()), Lock.read(pack()), Pack.Source.of(api.base + "/", null), null, packs.resolve("evoker.jar")));
        assertTrue(e.getMessage().contains("is a server pack"), e.getMessage());
    }

    // --- the window before a launch when nothing changed, and choosing optional entries from it or the update window ---

    /** Answers the windows with answers in turn, and chooses choice (null: cancels). */
    private static PrismInstance.AskToUpdate player(List<String> asked, Set<String> choice, PrismInstance.Answer... answers) {
        java.util.Iterator<PrismInstance.Answer> next = java.util.Arrays.asList(answers).iterator();
        return new PrismInstance.AskToUpdate() {
            @Override
            public PrismInstance.Answer ask(String pack, String message, List<String> changes, boolean optional) {
                asked.add("update" + (optional ? "+" : ""));
                return next.next();
            }

            @Override
            public PrismInstance.Answer upToDate(String pack, boolean optional) {
                asked.add("launch" + (optional ? "+" : ""));
                return next.next();
            }

            @Override
            public Set<String> choose(String pack, List<Dialogs.Choice> choices) {
                choices.forEach(c -> asked.add(c.title() + "=" + c.selected()));
                return choice;
            }
        };
    }

    @Test
    void whenNothingChangedThePlayerCanLaunchQuitOrChooseOptionalEntries() throws IOException {
        installFabricPack();
        Path dir = instance("My Pack"), iris = dir.resolve("minecraft/mods/modrinth-iris.jar");
        List<String> asked = new java.util.ArrayList<>();

        assertEquals(0, sync(dir, player(asked, null, PrismInstance.Answer.PLAY)));
        assertEquals(1, sync(dir, player(asked, null, PrismInstance.Answer.EXIT)), "Quit stops the launch");
        assertEquals(listOf("launch+", "launch+"), asked);

        asked.clear();
        assertEquals(0, sync(dir, player(asked, null, PrismInstance.Answer.OPTIONS, PrismInstance.Answer.PLAY)));
        assertEquals(listOf("launch+", "Iris Shaders=false", "launch+"), asked, "cancelled: back to the window");
        assertFalse(Files.exists(iris));

        assertEquals(0, sync(dir, player(asked, setOf("modrinth:iris"), PrismInstance.Answer.OPTIONS)));
        assertTrue(Files.exists(iris));
        assertTrue(Files.exists(dir.resolve("minecraft/mods/modrinth-irislib.jar")), "what it needs");

        asked.clear();
        assertEquals(0, sync(dir, player(asked, setOf(), PrismInstance.Answer.OPTIONS)));
        assertEquals(listOf("launch+", "Iris Shaders=true"), asked);
        assertFalse(Files.exists(iris));
    }

    @Test
    void optionalEntriesCanBeChosenWithAnUpdate() throws IOException {
        installFabricPack();
        Path dir = instance("My Pack");
        entry("modrinth:entity-culling", "mod", "client", null);
        writePack("My Pack", "both");
        List<String> asked = new java.util.ArrayList<>();

        assertEquals(1, sync(dir, player(asked, null, PrismInstance.Answer.OPTIONS, PrismInstance.Answer.EXIT)));
        assertEquals(listOf("update+", "Iris Shaders=false", "update+"), asked);
        assertFalse(Files.exists(dir.resolve("minecraft/mods/modrinth-entity-culling.jar")));

        assertEquals(0, sync(dir, player(asked, setOf("modrinth:iris"), PrismInstance.Answer.OPTIONS)));
        assertTrue(Files.exists(dir.resolve("minecraft/mods/modrinth-entity-culling.jar")), "the update");
        assertTrue(Files.exists(dir.resolve("minecraft/mods/modrinth-iris.jar")), "and the choice");
    }

    @Test
    void withoutOptionalEntriesOrAConnectionThereIsLessToAsk() throws IOException {
        entry("modrinth:sodium", "mod", "client", null);
        writePack("My Pack", "both");
        Output.out(() -> assertEquals(0, installAndLaunch("pack")));
        Path dir = instance("My Pack");
        List<String> asked = new java.util.ArrayList<>();

        assertEquals(0, sync(dir, player(asked, null, PrismInstance.Answer.PLAY)));
        assertEquals(listOf("launch"), asked);

        Files.delete(pack().resolve(Lock.FILE));
        Output.err(() -> assertEquals(0, sync(dir, player(asked, null))));
        assertEquals(listOf("launch"), asked, "it may not be up to date: launches without saying so");
    }

    // --- the update window: update, play the installed version, or stop the launch ---

    @Test
    void anUpdateIsOfferedAndEachAnswerDoesWhatItSays() throws IOException {
        installFabricPack();
        Path dir = instance("My Pack");
        Path added = dir.resolve("minecraft/mods/modrinth-entity-culling.jar");
        entry("modrinth:entity-culling", "mod", "client", null);
        writePack("My Pack", "both");
        List<List<String>> asked = new java.util.ArrayList<>();

        String out = Output.out(() -> assertEquals(0, sync(dir, (name, message, changes, optional) -> {
            assertEquals("My Pack", name);
            asked.add(changes);
            return PrismInstance.Answer.PLAY;
        })));
        assertEquals(listOf(listOf("modrinth:entity-culling: added 1.0")), asked);
        assertFalse(Files.exists(added), "played the installed version");
        assertTrue(out.contains("offered again on the next launch"), out);

        Output.out(() -> assertEquals(1, sync(dir, (name, message, changes, optional) -> PrismInstance.Answer.EXIT)));
        assertFalse(Files.exists(added), "the launch stopped, nothing changed");

        Output.out(() -> assertEquals(0, sync(dir, (name, message, changes, optional) -> PrismInstance.Answer.UPDATE)));
        assertTrue(Files.exists(added));

        assertEquals(0, sync(dir, PrismInstanceTest::neverAsked), "nothing new: nothing asked");
    }

    @Test
    void onlyWhatThePlayerWouldGetCountsAsAnUpdate() throws IOException {
        Files.createDirectories(pack().resolve("client-overrides"));
        Compat.writeString(pack().resolve("client-overrides/options.txt"), "v1");
        installFabricPack();
        Path dir = instance("My Pack");

        // A server-only mod and an optional one the player didn't choose.
        content.put("modrinth:lithium", content.get("modrinth:lithium").withHash("sha256:00", null));
        Lock.Entry iris = content.get("modrinth:iris");
        content.put("modrinth:iris", new Lock.Entry(iris.type(), iris.sides(), true, iris.title(), null, "iris", "v2", "2.0",
                iris.url(), iris.hash(), null, null));
        Files.createDirectories(pack().resolve("server-overrides"));
        Compat.writeString(pack().resolve("server-overrides/server.properties"), "motd=x");
        writePack("My Pack", "both");
        assertEquals(0, sync(dir, PrismInstanceTest::neverAsked));

        Compat.writeString(pack().resolve("client-overrides/options.txt"), "v2");
        entry("modrinth:distant-horizons", "mod", "client", "Distant Horizons");
        writePack("My Pack", "both");
        List<String> asked = new java.util.ArrayList<>();
        Output.out(() -> sync(dir, (name, message, changes, optional) -> {
            asked.addAll(changes);
            return PrismInstance.Answer.UPDATE;
        }));
        assertEquals(listOf("modrinth:distant-horizons: added 1.0", "config files changed"), asked,
                "a new optional entry is offered");
    }

    @Test
    void aZippedPacksUpdateIsOfferedAgainAfterPlayingTheInstalledVersion() throws IOException {
        fabricPack();
        String url = zipPack();
        Output.out(() -> assertEquals(0, installAndLaunch(url)));
        entry("modrinth:entity-culling", "mod", "client", null);
        writePack("My Pack", "both");
        zipPack();
        List<String> asked = new java.util.ArrayList<>();

        for (PrismInstance.Answer answer : listOf(PrismInstance.Answer.PLAY, PrismInstance.Answer.UPDATE)) {
            Output.out(() -> assertEquals(0, sync(instance("My Pack"), (name, message, changes, optional) -> {
                asked.addAll(changes);
                return answer;
            })));
        }

        assertEquals(listOf("modrinth:entity-culling: added 1.0", "modrinth:entity-culling: added 1.0"), asked);
        assertTrue(Files.exists(instance("My Pack").resolve("minecraft/mods/modrinth-entity-culling.jar")));
        assertEquals(0, sync(instance("My Pack"), PrismInstanceTest::neverAsked));
    }

    @Test
    void aNewGameVersionIsListedInTheUpdate() throws IOException {
        installFabricPack();
        new Lock(new Lock.Game("1.21.5", "fabric", "0.20.0"), null, content).write(pack());
        List<String> asked = new java.util.ArrayList<>();

        Output.out(() -> assertEquals(1, sync(instance("My Pack"), (name, message, changes, optional) -> {
            asked.addAll(changes);
            return PrismInstance.Answer.UPDATE;
        })));

        assertEquals(listOf("game: 1.21.4 build 0.19.5 -> 1.21.5 build 0.20.0"), asked);
    }

    // --- an exported instance's evoker.jar updates itself ---

    /** GitHub's release list, each tag's evoker.jar holding the tag. */
    private void releases(String... tags) {
        StringBuilder list = new StringBuilder("[");
        for (String tag : tags) {
            api.bytes("/dl/" + tag + ".jar", tag.getBytes());
            list.append(list.length() > 1 ? "," : "").append("{\"tag_name\": \"").append(tag).append("\", \"prerelease\": ")
                    .append(tag.contains("-beta.")).append(", \"assets\": [{\"name\": \"evoker.jar\", \"digest\": \"sha256:")
                    .append(FakeServer.hash("SHA-256", tag.getBytes())).append("\", \"browser_download_url\": \"")
                    .append(api.base).append("/dl/").append(tag).append(".jar\"}")
                    .append(Signing.asset(api, "/dl/" + tag + ".jar", tag.substring(1), tag.getBytes())).append("]}");
        }
        api.bytes("/github" + SelfUpdate.LIST, list.append(']').toString().getBytes());
    }

    private static String channel(Path instance) throws IOException {
        return Json.MAPPER.readTree(instance.resolve(".evoker/self-update.json").toFile()).path("channel").asText(null);
    }

    @Test
    void anExportedInstanceFollowsTheExportersChannel(@TempDir Path user) throws IOException {
        String before = System.getProperty("evoker.configDir");
        System.setProperty("evoker.configDir", user.toString());
        try {
            fabricPack();
            assertEquals("release", channel(exportAndImport(zipPack(), "Releases")), "a release exports releases");
            Config.user().set("channel", "beta");
            Path dir = exportAndImport(zipPack(), "Betas");
            assertEquals("beta", channel(dir));

            // Its evoker follows that, whatever it is: a release takes the newest beta.
            releases("v0.10.0-beta.1", "v0.9.0");
            Path jar = dir.resolve(".evoker/evoker.jar");
            String out = Output.out(() -> assertTrue(new PrismInstance(dir, new Http())
                    .selfUpdate(new Http(), api.base + "/github", jar, "0.9.0", false, updateEvoker)));
            assertTrue(out.contains("0.9.0 -> 0.10.0-beta.1"), out);
            assertEquals("v0.10.0-beta.1", Compat.readString(jar));
            assertEquals("beta", channel(dir), "kept with the time it looked");
        } finally {
            if (before == null) System.clearProperty("evoker.configDir");
            else System.setProperty("evoker.configDir", before);
        }
    }

    @Test
    void anInstanceExportedBeforeChannelsStaysOnBetasPastARelease() throws IOException {
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Old"), jar = dir.resolve(".evoker/evoker.jar");
        DataFixer.write(dir.resolve(".evoker/self-update.json"), new PrismInstance.SelfUpdateCheck(null)); // no channel
        releases("v0.10.0", "v0.10.0-beta.2");

        String out = Output.out(() -> assertTrue(new PrismInstance(dir, new Http())
                .selfUpdate(new Http(), api.base + "/github", jar, "0.10.0-beta.2", false, updateEvoker)));
        assertTrue(out.contains("0.10.0-beta.2 -> 0.10.0"), out);
        assertEquals("beta", channel(dir), "remembered, as 0.10.0 alone would say release");
    }

    @Test
    void theBundledJarUpdatesAtMostOnceADay() throws IOException {
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Imported");
        Path jar = dir.resolve(".evoker/evoker.jar");
        byte[] newJar = "new evoker".getBytes();
        api.bytes("/dl/evoker.jar", newJar);
        api.json("/github" + SelfUpdate.RELEASE, "github-release.json", "tag", "v0.10.0",
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar), "signature", Signing.asset(api, "/dl/evoker.jar", "0.10.0", newJar));
        PrismInstance instance = new PrismInstance(dir, new Http());
        String github = api.base + "/github";

        assertFalse(instance.selfUpdate(new Http(), github, packs.resolve("evoker.jar"), "0.9.0", false, updateEvoker),
                "another evoker is running: not the instance's to update");
        assertEquals("bundled evoker", Compat.readString(jar));

        String out = Output.out(() -> assertTrue(instance.selfUpdate(new Http(), github, jar, "0.9.0", false, updateEvoker)));
        assertTrue(out.contains("evoker needs an update: 0.9.0 -> 0.10.0"), out);
        assertTrue(out.contains("evoker was updated to 0.10.0. Press Launch again."), out);
        assertEquals("new evoker", Compat.readString(jar));

        Compat.writeString(jar, "bundled evoker");
        assertFalse(instance.selfUpdate(new Http(), github, jar, "0.9.0", false, updateEvoker), "checked today already");
        assertEquals("bundled evoker", Compat.readString(jar));
        Output.out(() -> assertTrue(instance.selfUpdate(new Http(), github, jar, "0.9.0", true, updateEvoker), "the pack needs it"));

        DataFixer.write(dir.resolve(".evoker/self-update.json"), new PrismInstance.SelfUpdateCheck(
                java.time.Instant.now().minus(java.time.Duration.ofDays(2)).toString()));
        Output.out(() -> assertTrue(instance.selfUpdate(new Http(), github, jar, "0.9.0", false, updateEvoker), "a day later"));
    }

    @Test
    void sayingNoToANewEvokerStopsTheLaunchAndAsksAgain() throws IOException {
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Imported"), jar = dir.resolve(".evoker/evoker.jar");
        api.json("/github" + SelfUpdate.RELEASE, "github-release.json", "tag", "v0.10.0", "digest", "sha256:00",
                "signature", Signing.asset(api, "/dl/evoker.jar", "0.10.0", "never downloaded".getBytes()));
        List<String> asked = new java.util.ArrayList<>();
        PrismInstance.AskToUpdate no = new PrismInstance.AskToUpdate() {
            @Override
            public PrismInstance.Answer ask(String pack, String message, List<String> changes, boolean optional) {
                throw new AssertionError();
            }

            @Override
            public boolean updateEvoker(String pack, String from, String to) {
                asked.add(pack + " " + from + " " + to);
                return false;
            }
        };

        for (int launch = 0; launch < 2; launch++) {
            Output.out(() -> assertTrue(new PrismInstance(dir, new Http())
                    .selfUpdate(new Http(), api.base + "/github", jar, "0.9.0", false, no)));
        }

        assertEquals(listOf("My Pack 0.9.0 0.10.0", "My Pack 0.9.0 0.10.0"), asked);
        assertEquals("bundled evoker", Compat.readString(jar));
    }

    @Test
    void aFailedSelfUpdateIsOnlyAWarning() throws IOException {
        fabricPack();
        Path dir = exportAndImport(zipPack(), "Imported");
        Path jar = dir.resolve(".evoker/evoker.jar");

        String err = Output.err(() -> assertFalse(new PrismInstance(dir, new Http())
                .selfUpdate(new Http(), api.base + "/github", jar, "0.9.0", false, updateEvoker)));

        assertTrue(err.contains("cannot update evoker"), err);
        assertEquals("bundled evoker", Compat.readString(jar));
        assertTrue(Files.exists(dir.resolve(".evoker/self-update.json")), "and it waits a day to try again");
    }

    @Test
    void setIniAddsMissingKeysToGeneral() throws IOException {
        Path file = prism.resolve("x.cfg");
        Compat.writeString(file, "[General]\na=1\n[UI]\nb=2\n");

        PrismInstance.setIni(file, mapOf("a", "3", "c", "4"));

        assertEquals("[General]\nc=4\na=3\n[UI]\nb=2\n", Compat.readString(file).replace("\r\n", "\n"));
    }

    @Test
    void prismSettings() throws IOException {
        Path data = Files.createDirectories(prism.resolve("data"));
        assertEquals(new PrismInstance.Folders(data.resolve("instances"), data.resolve("icons")), PrismInstance.folders(data));

        Path elsewhere = prism.resolve("elsewhere").toAbsolutePath();
        Compat.writeString(data.resolve("prismlauncher.cfg"), String.format("[General]\n"
                + "IconsDir=my icons\n"
                + "InstanceDir=%s\n"
                + "Quoted=\"D:\\\\Games\\\\Prism \\\"x\\\", 2\"\n", elsewhere.toString().replace('\\', '/')));
        PrismInstance.Folders folders = PrismInstance.folders(data);
        assertEquals(data.resolve("my icons"), folders.icons());
        assertEquals(elsewhere, folders.instances(), "absolute paths stay absolute");
        assertEquals("D:\\Games\\Prism \"x\", 2", PrismInstance.readIni(data.resolve("prismlauncher.cfg")).get("Quoted"));
    }

    @Test
    void namesAndQuoting() {
        assertEquals("a-b- c", PrismInstance.folderName("a/b: c"));
        assertEquals("pack", PrismInstance.folderName(".."));
        assertEquals("\"Wheels\\\\ \\\"Pack\\\", 2\"", PrismInstance.quote("Wheels\\ \"Pack\", 2"));
        assertEquals("net.neoforged", PrismInstance.loaderUid("neoforge"));
        assertEquals(null, PrismInstance.loaderUid("paper"));
    }
}
