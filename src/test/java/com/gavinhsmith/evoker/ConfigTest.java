package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ConfigTest {
    @TempDir
    Path dir;

    @TempDir
    Path user;

    private String before;

    @BeforeEach
    void userDir() {
        before = System.getProperty("evoker.configDir");
        System.setProperty("evoker.configDir", user.toString());
    }

    @AfterEach
    void reset() {
        if (before == null) System.clearProperty("evoker.configDir");
        else System.setProperty("evoker.configDir", before);
    }

    private String run(String... args) {
        return Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, args))).trim();
    }

    @Test
    void serverSettingsHaveDefaultsAndTypes() {
        Config c = Config.server(dir);
        assertEquals("java", c.string("java"));
        assertEquals(listOf(), c.strings("jvmArgs"));
        assertTrue(c.bool("syncOnStart"));

        c.set("jvmArgs", "[\"-Xmx4G\"]");
        c.set("syncOnStart", "false");
        c.set("java", "C:\\Program Files\\Java\\bin\\java.exe");

        assertEquals(listOf("-Xmx4G"), c.strings("jvmArgs"));
        assertFalse(c.bool("syncOnStart"));
        assertEquals("C:\\Program Files\\Java\\bin\\java.exe", Config.server(dir).string("java"));
        assertTrue(assertThrows(EvokerException.class, () -> c.set("syncOnStart", "maybe")).getMessage()
                .contains("true or false"));
        assertTrue(assertThrows(EvokerException.class, () -> c.set("jvmArgs", "-Xmx4G")).getMessage()
                .contains("a list"));
        assertTrue(assertThrows(EvokerException.class, () -> c.set("memory", "lots")).getMessage().contains("6G"));
        c.unset("jvmArgs");
        assertFalse(c.isSet("jvmArgs"));
        assertEquals(listOf(), c.strings("jvmArgs"));
        assertTrue(assertThrows(EvokerException.class, () -> c.get("instanceDir")).getMessage().contains("--user"));
    }

    @Test
    void theCommandPicksServerSettingsInAServerFolderAndUserSettingsElsewhere() throws IOException {
        assertEquals("instanceDir = \"D:\\\\Prism\\\\instances\"\n# user settings: " + user.resolve("config.json").toAbsolutePath(),
                run("config", "instanceDir", "D:\\Prism\\instances"));
        assertTrue(Files.exists(user.resolve("config.json")));

        Files.createDirectories(dir.resolve(ServerFolder.STATE));
        Path server = dir.resolve(ServerFolder.STATE).resolve("config.json").toAbsolutePath();
        assertEquals("jvmArgs = [\"-Xmx2G\"]\n# server settings: " + server, run("config", "jvmArgs", "[\"-Xmx2G\"]"));
        assertTrue(run("config").startsWith("# server settings: " + server + "\n"));
        assertTrue(run("config").contains("syncOnStart = true"));
        assertEquals("instanceDir = \"D:\\\\Prism\\\\instances\"", run("config", "instanceDir", "--user"));
        assertEquals(1, Main.run(dir, Apis.DEFAULT, "config", "instanceDir"));
    }
}
