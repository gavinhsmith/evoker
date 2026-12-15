package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Files from evoker 0.6.0 (no "format") onward are brought to the current format; newer ones are refused. */
class DataFixerTest {
    @TempDir
    Path dir;

    static final String MANIFEST_060 = """
            { "name": "P", "side": "both", "game": { "version": "1.21.4", "loader": "fabric", "build": "latest" }, "content": {} }
            """;
    static final String LOCK_060 = """
            { "lockVersion": 2, "game": { "version": "1.21.4", "loader": "fabric", "build": "0.19.5" }, "content": {} }
            """;

    /** A pack folder as evoker 0.6.0 wrote it. */
    private Path pack060(Path folder) throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve(Manifest.FILE), MANIFEST_060);
        Files.writeString(folder.resolve(Lock.FILE), LOCK_060);
        return folder;
    }

    @Test
    void aLockFrom060LosesLockVersionAndGetsTheFormatFirst() {
        var fixed = DataFixer.fix(Lock.FILE, Json.MAPPER.readTree(LOCK_060));
        assertEquals("format", fixed.propertyNames().iterator().next());
        assertEquals(DataFixer.FORMAT, fixed.path("format").asInt());
        assertFalse(fixed.has("lockVersion"));
        assertEquals("0.19.5", fixed.path("game").path("build").asString());
    }

    @Test
    void refusesNewerFormatsAndLocksFromBefore04() {
        var e = assertThrows(EvokerException.class,
                () -> DataFixer.fix("installed.json", Json.MAPPER.readTree("{ \"format\": 999 }")));
        assertTrue(e.getMessage().contains("newer evoker"), e.getMessage());
        e = assertThrows(EvokerException.class, () -> DataFixer.fix(Lock.FILE, Json.MAPPER.readTree("{ \"lockVersion\": 1 }")));
        assertTrue(e.getMessage().contains("0.3 or older"), e.getMessage());
    }

    @Test
    void upgradeRewritesOldFilesAndLeavesCurrentOnesAndOthersAlone() throws IOException {
        Files.writeString(dir.resolve("installed.json"), "{ \"files\": [] }");
        Files.writeString(dir.resolve("options.json"), "{ \"format\": " + DataFixer.FORMAT + ", \"chosen\": [] }");
        Files.writeString(dir.resolve("mmc-pack.json"), "{ \"components\": [] }");

        DataFixer.upgrade(dir);

        assertEquals(DataFixer.FORMAT, Json.MAPPER.readTree(dir.resolve("installed.json")).path("format").asInt());
        assertEquals("{ \"format\": " + DataFixer.FORMAT + ", \"chosen\": [] }", Files.readString(dir.resolve("options.json")));
        assertEquals("{ \"components\": [] }", Files.readString(dir.resolve("mmc-pack.json")), "not evoker's file");
    }

    @Test
    void packCommandsUpgradeThePackFolder() throws IOException {
        pack060(dir);

        Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, "list")));

        assertEquals(DataFixer.FORMAT, Json.MAPPER.readTree(dir.resolve(Manifest.FILE)).path("format").asInt());
        var lock = Json.MAPPER.readTree(dir.resolve(Lock.FILE));
        assertEquals(DataFixer.FORMAT, lock.path("format").asInt());
        assertFalse(lock.has("lockVersion"));
    }

    @Test
    void aFetchedPackIsFixedInMemoryOnly() throws IOException {
        Path pack = pack060(dir.resolve("pack"));

        Pack fetched = Pack.fetch(new Http(), Pack.Source.of(null, pack.toString()));

        assertEquals("0.19.5", fetched.lock().game().build());
        assertEquals(MANIFEST_060, Files.readString(pack.resolve(Manifest.FILE)), "someone else's pack");
        assertEquals(LOCK_060, Files.readString(pack.resolve(Lock.FILE)));
    }

    @Test
    void stateAndConfigAreUpgradedWhenOpened() throws IOException {
        Path state = dir.resolve(ServerFolder.STATE);
        Files.createDirectories(state);
        Files.writeString(state.resolve("config.json"), "{ \"jvmArgs\": [\"-Xmx2G\"] }");
        Files.writeString(state.resolve(Lock.FILE), LOCK_060);

        new ServerFolder(dir, new Http());

        assertEquals(DataFixer.FORMAT, Json.MAPPER.readTree(state.resolve("config.json")).path("format").asInt());
        assertFalse(Json.MAPPER.readTree(state.resolve(Lock.FILE)).has("lockVersion"));
        assertEquals("[\"-Xmx2G\"]", Config.server(dir).get("jvmArgs").toString());
    }
}
