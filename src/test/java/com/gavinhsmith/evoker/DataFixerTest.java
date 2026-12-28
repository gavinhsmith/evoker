package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Files from evoker 0.6.0 (no "format") onward are brought to the current format; newer ones are refused. */
class DataFixerTest {
    @TempDir
    Path dir;

    static final String MANIFEST_060 = "{ \"name\": \"P\", \"side\": \"both\", \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\", \"build\": \"latest\" }, \"content\": {} }\n";
    static final String LOCK_060 = "{ \"lockVersion\": 2, \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\", \"build\": \"0.19.5\" }, \"content\": {} }\n";

    /** A pack folder as evoker 0.6.0 wrote it. */
    private Path pack060(Path folder) throws IOException {
        Files.createDirectories(folder);
        Compat.writeString(folder.resolve(Manifest.FILE), MANIFEST_060);
        Compat.writeString(folder.resolve(Lock.FILE), LOCK_060);
        return folder;
    }

    @Test
    void aLockFrom060LosesLockVersionAndGetsTheFormatFirst() throws IOException {
        ObjectNode fixed = DataFixer.fix(Lock.FILE, Json.MAPPER.readTree(LOCK_060));
        assertEquals("format", fixed.fieldNames().next());
        assertEquals(DataFixer.FORMAT, fixed.path("format").asInt());
        assertFalse(fixed.has("lockVersion"));
        assertEquals("0.19.5", fixed.path("game").path("build").asText(""));
    }

    @Test
    void refusesNewerFormatsAndLocksFromBefore04() {
        EvokerException e = assertThrows(EvokerException.class,
                () -> DataFixer.fix("installed.json", Json.MAPPER.readTree("{ \"configFormat\": 999 }")));
        assertTrue(e.getMessage().contains("newer evoker (config format 999"), e.getMessage());
        e = assertThrows(EvokerException.class, () -> DataFixer.fix(Lock.FILE, Json.MAPPER.readTree("{ \"lockVersion\": 1 }")));
        assertTrue(e.getMessage().contains("0.3 or older"), e.getMessage());
    }

    @Test
    void upgradeRewritesOldFilesAndLeavesCurrentOnesAndOthersAlone() throws IOException {
        Compat.writeString(dir.resolve("installed.json"), "{ \"files\": [] }");
        Compat.writeString(dir.resolve("options.json"), "{ \"configFormat\": " + DataFixer.CONFIG_FORMAT + ", \"chosen\": [] }");
        Compat.writeString(dir.resolve("mmc-pack.json"), "{ \"components\": [] }");

        DataFixer.upgrade(dir);

        assertEquals(DataFixer.CONFIG_FORMAT, Json.MAPPER.readTree(dir.resolve("installed.json").toFile()).path("configFormat").asInt());
        assertEquals("{ \"configFormat\": " + DataFixer.CONFIG_FORMAT + ", \"chosen\": [] }", Compat.readString(dir.resolve("options.json")));
        assertEquals("{ \"components\": [] }", Compat.readString(dir.resolve("mmc-pack.json")), "not evoker's file");
    }

    @Test
    void packCommandsWarnOnceAndMigrateUpgradesThePack() throws IOException {
        pack060(dir);

        String err = Output.err(() -> Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, "list"))));

        assertTrue(err.contains("is in evoker 0.6.0's format"), err);
        assertTrue(err.contains("running evoker migrate in that folder"), err);
        assertEquals(1, err.split("evoker migrate", -1).length - 1, "one warning for the pack, not one per file: " + err);
        assertEquals(MANIFEST_060, Compat.readString(dir.resolve(Manifest.FILE)), "only migrate rewrites the pack");

        String out = Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, "migrate")));

        assertTrue(out.contains("migrated evoker.json and evoker.lock to evoker " + DataFixer.SINCE.get(DataFixer.FORMAT)), out);
        assertEquals(DataFixer.FORMAT, Json.MAPPER.readTree(dir.resolve(Manifest.FILE).toFile()).path("format").asInt());
        JsonNode lock = Json.MAPPER.readTree(dir.resolve(Lock.FILE).toFile());
        assertEquals(DataFixer.FORMAT, lock.path("format").asInt());
        assertFalse(lock.has("lockVersion"));
        out = Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, "migrate")));
        assertTrue(out.contains("already in"), out);
    }

    @Test
    void migrateNeedsAPackFolder() {
        String err = Output.err(() -> assertEquals(1, Main.run(dir, Apis.DEFAULT, "migrate")));
        assertTrue(err.contains("migrate runs in a pack folder"), err);
    }

    @Test
    void aPackAtAUrlTellsItsAuthor() {
        try (FakeApi api = new FakeApi()) {
            api.bytes("/old/" + Manifest.FILE, MANIFEST_060.getBytes()).bytes("/old/" + Lock.FILE, LOCK_060.getBytes());
            String err = Output.err(() -> Pack.fetch(new Http(), Pack.Source.of(api.base + "/old/", null)));
            assertTrue(err.contains("the pack at " + api.base + "/old/ is in evoker 0.6.0's format"), err);
            assertTrue(err.contains("its author can update it"), err);
        }
    }

    @Test
    void aNewerPackPointsAtTheDownload() {
        EvokerException e = assertThrows(EvokerException.class, () -> Manifest.of(Json.MAPPER.readTree("{ \"format\": 999 }"),
                "https://example.com/pack/evoker.json"));
        assertTrue(e.getMessage().contains("https://example.com/pack/evoker.json was written by a newer evoker"), e.getMessage());
        assertTrue(e.getMessage().contains(SelfUpdate.DOWNLOAD), e.getMessage());
    }

    @Test
    void everyFormatNamesItsVersion() {
        assertEquals(DataFixer.FORMAT + 1, DataFixer.SINCE.size());
    }

    @Test
    void aFetchedPackIsFixedInMemoryOnly() throws IOException {
        Path pack = pack060(dir.resolve("pack"));

        Pack fetched = Pack.fetch(new Http(), Pack.Source.of(null, pack.toString()));

        assertEquals("0.19.5", fetched.lock().game().build());
        assertEquals(MANIFEST_060, Compat.readString(pack.resolve(Manifest.FILE)), "someone else's pack");
        assertEquals(LOCK_060, Compat.readString(pack.resolve(Lock.FILE)));
    }

    @Test
    void stateAndConfigAreUpgradedWhenOpened() throws IOException {
        Path state = dir.resolve(ServerFolder.STATE);
        Files.createDirectories(state);
        Compat.writeString(state.resolve("config.json"), "{ \"jvmArgs\": [\"-Xmx2G\"] }");
        Compat.writeString(state.resolve(Lock.FILE), LOCK_060);

        new ServerFolder(dir, new Http());

        assertEquals(DataFixer.CONFIG_FORMAT, Json.MAPPER.readTree(state.resolve("config.json").toFile()).path("configFormat").asInt());
        JsonNode lock = Json.MAPPER.readTree(state.resolve(Lock.FILE).toFile());
        assertFalse(lock.has("lockVersion"));
        assertEquals(DataFixer.FORMAT, lock.path("format").asInt(), "the pack's copy keeps the pack format");
        assertEquals("[\"-Xmx2G\"]", Config.server(dir).get("jvmArgs").toString());
    }

    @Test
    void aFormat1PackReadsAndForceSurvivesARewrite() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{ \"format\": 1, \"name\": \"Old\", \"side\": \"both\", \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\" },\n"
                + "  \"content\": { \"modrinth:sodium\": \"latest\" } }\n");
        String err = Output.err(() -> assertEquals(Manifest.Content.of("latest"),
                Manifest.read(dir).content().get("modrinth:sodium")));
        assertTrue(err.contains("evoker 0.7.0's format"), err);

        Manifest m = Manifest.read(dir);
        Map<String, Manifest.Content> content = new java.util.LinkedHashMap<>(m.content());
        content.put("modrinth:lambdynamiclights", new Manifest.Content("latest", null, null, null, null, true));
        m.withContent(content).write(dir);
        assertEquals(DataFixer.FORMAT, Json.MAPPER.readTree(dir.resolve(Manifest.FILE).toFile()).path("format").asInt(),
                "a newer format, so evoker 0.7.0 refuses the pack instead of dropping force");
        assertTrue(Manifest.read(dir).content().get("modrinth:lambdynamiclights").forced());
    }

    @Test
    void aFormat3PackReadsAndAnAuthorSurvivesARewrite() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{ \"format\": 3, \"name\": \"Old\", \"side\": \"both\", \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\" } }\n");
        Manifest[] old = {null};
        String err = Output.err(() -> old[0] = Manifest.read(dir));
        assertTrue(err.contains("evoker 0.10.0's format"), err);
        assertNull(old[0].author());
        assertNull(old[0].description());

        assertNull(old[0].withAbout("Gavin", " ").description(), "blank");
        old[0].withAbout("Gavin", "A pack").withContent(old[0].content()).withGame(old[0].game()).withJvm(null).write(dir);
        assertEquals("Gavin", Manifest.read(dir).author());
        assertEquals("A pack", Manifest.read(dir).description());
        assertTrue(Json.MAPPER.readTree(dir.resolve(Manifest.FILE).toFile()).path("format").asInt() >= 4,
                "a newer format, so evoker 0.11.1 refuses the pack instead of dropping them");
    }

    @Test
    void aChannelIsntAFormatChange() throws IOException {
        String before = System.getProperty("evoker.configDir");
        System.setProperty("evoker.configDir", dir.toString());
        try {
            Compat.writeString(dir.resolve("config.json"), "{ \"format\": 4, \"instanceDir\": \"/games/prism\" }");
            assertEquals("/games/prism", Config.user().string("instanceDir"));
            assertEquals("", Config.user().string("channel"), "none: the kind of evoker this is");

            Config.user().set("channel", "beta");
            JsonNode config = Json.MAPPER.readTree(dir.resolve("config.json").toFile());
            assertEquals(DataFixer.CONFIG_FORMAT, config.path("configFormat").asInt());
            assertFalse(config.has("format"), "the pack format isn't the config's");
            assertEquals("/games/prism", Config.user().string("instanceDir"));
        } finally {
            if (before == null) System.clearProperty("evoker.configDir");
            else System.setProperty("evoker.configDir", before);
        }
    }

    @Test
    void aBetasFormat5IsFormat4() throws IOException {
        Compat.writeString(dir.resolve("config.json"), "{ \"format\": 5, \"instanceDir\": \"/games/prism\", \"channel\": \"beta\" }");
        String before = System.getProperty("evoker.configDir");
        System.setProperty("evoker.configDir", dir.toString());
        try {
            assertEquals("beta", Config.user().string("channel"), "0.14.0-beta.3 to beta.8 wrote it");
        } finally {
            if (before == null) System.clearProperty("evoker.configDir");
            else System.setProperty("evoker.configDir", before);
        }
        com.fasterxml.jackson.databind.node.ObjectNode lock = DataFixer.fix(Lock.FILE, Json.MAPPER.readTree(
                "{ \"format\": 5, \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\", \"build\": \"0.19.5\" }, \"content\": {} }"));
        assertEquals(4, lock.path("format").asInt(), "and is written as 4 again");
        assertEquals("1.21.4", lock.path("game").path("version").asText());

        String err = Output.err(() -> DataFixer.fixPack(Lock.FILE, lockJson(), "/packs/beta-pack/evoker.lock"));
        assertTrue(err.contains("written by a beta of evoker 0.14.0 (format 5)") && err.contains("evoker migrate"), err);

        assertTrue(DataFixer.FORMAT == 4 || DataFixer.FORMAT >= 6, "5 means 4 to evokers 0.14.0 on: the next format is 6");
    }

    private static com.fasterxml.jackson.databind.JsonNode lockJson() {
        try {
            return Json.MAPPER.readTree("{ \"format\": 5, \"content\": {} }");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    @Test
    void evokersOwnFilesHaveTheirOwnFormat() throws IOException {
        // Until 0.14.0, the shared number: any of 0 to 5 (a beta's) is config format 0.
        for (int old = 0; old <= 5; old++) {
            ObjectNode fixed = DataFixer.fix("source.json", Json.MAPPER.readTree("{ \"format\": " + old + ", \"url\": \"https://x\" }"));
            assertEquals("{\"configFormat\":1,\"url\":\"https://x\"}", fixed.toString(), "from format " + old);
        }
        assertEquals(1, DataFixer.CONFIG_FORMAT);

        // Each number follows its own files.
        Path state = dir.resolve("state");
        Files.createDirectories(state);
        DataFixer.write(state.resolve("installed.json"), Compat.mapOf("files", Compat.listOf()));
        DataFixer.write(state.resolve(Lock.FILE), Compat.mapOf("content", Compat.mapOf()));
        assertEquals("{\"configFormat\":1,\"files\":[]}", Json.MAPPER.readTree(state.resolve("installed.json").toFile()).toString());
        assertEquals("{\"format\":" + DataFixer.FORMAT + ",\"content\":{}}", Json.MAPPER.readTree(state.resolve(Lock.FILE).toFile()).toString());
        assertEquals(DataFixer.CONFIG_FORMAT, DataFixer.stamped(Compat.mapOf()).path("configFormat").asInt());
    }
}
