package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** How many requests a big pack takes: Modrinth allows 300 a minute. */
class ModrinthRequestsTest {
    private static final int MODS = 250;
    /** What mod i is, by i % 5, and its loader on Modrinth. */
    private static final String[] TYPES = {"mod", "resourcepack", "shaderpack", "datapack", "mod"};
    private static final String[] LOADERS = {"fabric", "minecraft", "iris", "datapack", "fabric"};

    @TempDir
    Path dir;

    final FakeApi api = new FakeApi();

    @BeforeEach
    void bigPack() throws IOException {
        api.json("/fabric/v2/versions/loader/1.21.4", "fabric-loaders.json")
                .json("/fabric/v2/versions/installer", "fabric-installers.json");
        Map<String, Lock.Entry> locked = new LinkedHashMap<>();
        for (int i = 0; i < MODS; i++) {
            mod(i, "1.0");
            locked.put("modrinth:mod" + i, new Lock.Entry(TYPES[i % 5], Manifest.defaultSides(TYPES[i % 5]) != null
                            ? Manifest.defaultSides(TYPES[i % 5]) : Compat.listOf("client", "server"), null, null, null, "P" + i,
                    "V" + i + "-1.0", "1.0", api.base + "/files/" + i + "-1.0.jar", "sha512:h" + i + "-1.0", null, null));
        }
        mod(MODS, "1.0");
        pack("latest");
        new Lock(new Lock.Game("1.21.4", "fabric", "0.19.5"), new Lock.Server("https://x", null), locked).write(dir);
    }

    @AfterEach
    void close() {
        api.close();
    }

    /** Publishes these versions of mod i, newest last. The first ten mods only have betas. */
    private void mod(int i, String... versions) {
        String project = "{\"id\": \"P" + i + "\", \"slug\": \"mod" + i + "\", \"versions\": [\"V" + i + "-" + versions[0] + "\"],"
                + " \"loaders\": [\"" + LOADERS[i % 5] + "\"], \"game_versions\": [\"1.21.4\"]}";
        api.bytes("/modrinth/v2/project/mod" + i, project.getBytes()).bytes("/modrinth/v2/project/P" + i, project.getBytes());
        List<String> all = new ArrayList<>();
        for (String v : versions) {
            all.add(version(i, v, all.size()));
            api.bytes("/modrinth/v2/version/V" + i + "-" + v, all.get(all.size() - 1).getBytes());
        }
        api.bytes(FakeApi.modrinthVersions("P" + i, "1.21.4"), ("[" + String.join(",", all) + "]").getBytes());
    }

    private String version(int i, String version, int day) {
        return String.format("{\"id\": \"V%d-%s\", \"project_id\": \"P%d\", \"version_number\": \"%s\", \"version_type\": \"%s\","
                + " \"date_published\": \"2026-01-0%dT00:00:00Z\", \"loaders\": [\"%s\"], \"game_versions\": [\"1.21.4\"],"
                + " \"files\": [{\"url\": \"%s/files/%d-%s.jar\", \"primary\": true, \"hashes\": {\"sha512\": \"h%d-%s\"}}]}",
                i, version, i, version, i < 10 || version.endsWith("beta") ? "beta" : "release", day + 1, LOADERS[i % 5], api.base, i, version, i, version);
    }

    private void pack(String version) {
        Map<String, Manifest.Content> content = new LinkedHashMap<>();
        for (int i = 0; i < MODS; i++) content.put("modrinth:mod" + i, Manifest.Content.of(version));
        new Manifest("Big", "both", new Manifest.Game("1.21.4", "fabric", "0.19.5"), content).write(dir);
    }

    private void run(int maxRequests, String... args) {
        api.hits.set(0);
        assertEquals(0, Main.run(dir, api.apis(), args));
        assertTrue(api.hits.get() <= maxRequests, args[0] + " took " + api.hits.get() + " requests");
    }

    @Test
    void addingToIt() {
        run(10, "add", "mod" + MODS);
        assertEquals(MODS + 1, Lock.read(dir).content().size());
    }

    @Test
    void updatingIt() throws IOException {
        for (int i = 0; i < MODS; i++) {
            if (i >= 10 && i < 20) mod(i, "1.0", "2.0", "3.0-beta");
            else mod(i, "1.0", "2.0");
        }

        run(25, "update");
        Lock lock = Lock.read(dir);
        for (int i = 0; i < MODS; i++) {
            Lock.Entry e = lock.content().get("modrinth:mod" + i);
            assertEquals("2.0", e.version(), "mod" + i);
            assertEquals(TYPES[i % 5], e.type(), "mod" + i);
        }
    }

    @Test
    void upgradingItToAGameVersionNothingIsFor() {
        api.json("/fabric/v2/versions/loader/1.21.5", "fabric-loaders.json");
        Output.err(() -> run(10, "upgrade", "1.21.5"));
        assertEquals("1.0", Lock.read(dir).content().get("modrinth:mod7").version());
    }

    @Test
    void lockingItForTheFirstTime() throws IOException {
        Files.delete(dir.resolve(Lock.FILE));
        updatingIt();
    }

    @Test
    void updatingItsPinnedVersions() {
        pack("1.0");
        run(10, "update");
        assertEquals("V7-1.0", Lock.read(dir).content().get("modrinth:mod7").versionId());
    }

    @Test
    void importingIt() throws IOException {
        List<String> files = new ArrayList<>(), known = new ArrayList<>();
        for (int i = 0; i < MODS; i++) {
            if (TYPES[i % 5].equals("datapack")) continue; // modpacks have no folder for them
            String folder = i % 5 == 1 ? "resourcepacks/" : i % 5 == 2 ? "shaderpacks/" : "mods/";
            files.add("{\"path\": \"" + folder + i + ".jar\", \"hashes\": {\"sha512\": \"h" + i + "-1.0\"}, \"downloads\": [\"https://x\"]}");
            known.add("\"h" + i + "-1.0\": " + version(i, "1.0", 0));
        }
        api.bytes("/modrinth/v2/version_files", ("{" + String.join(",", known) + "}").getBytes());
        Path pack = MrpackTest.pack(dir.resolve("big.mrpack"), "{\"formatVersion\": 1, \"game\": \"minecraft\", \"versionId\": \"1\","
                + " \"name\": \"Big\", \"files\": " + files.stream().collect(Collectors.joining(",", "[", "]"))
                + ", \"dependencies\": {\"minecraft\": \"1.21.4\", \"fabric-loader\": \"0.19.5\"}}", Compat.mapOf());
        Files.delete(dir.resolve(Manifest.FILE));
        Files.delete(dir.resolve(Lock.FILE));

        run(10, "import", pack.toString());
        assertEquals(files.size(), Lock.read(dir).content().size());
    }
}
