package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JvmTest {
    @TempDir
    Path dir;

    private int run(String... args) {
        return Main.run(dir, Apis.DEFAULT, args);
    }

    private String json() throws IOException {
        return Compat.readString(dir.resolve(Manifest.FILE));
    }

    @Test
    void theCommandWritesAndRemovesSuggestions() throws IOException {
        new Manifest("P", "both", new Manifest.Game("1.21.4", "fabric", null), null).write(dir);
        assertEquals("client: nothing set\nserver: nothing set", Output.out(() -> run("jvm")).trim());

        assertEquals(0, run("jvm", "server", "memory", "6g"));
        String out = Output.out(() -> assertEquals(0, run("jvm", "server", "args", "-XX:+UseZGC", "--add-opens=a/b=c")));

        assertEquals("server: 6G of memory, -XX:+UseZGC --add-opens=a/b=c", out.trim());
        assertFalse(json().contains("client\""), json());
        assertEquals(new Jvm(null, new Jvm.Options("6G", listOf("-XX:+UseZGC", "--add-opens=a/b=c"))), Manifest.read(dir).jvm());

        assertEquals(0, run("jvm", "server", "args", "default"));
        assertFalse(json().contains("args"), json());
        assertEquals(0, run("jvm", "server", "memory", "default"));
        assertFalse(json().contains("jvm"), json());
    }

    @Test
    void refusesWhatCannotWork() throws IOException {
        new Manifest("P", "server", new Manifest.Game("1.21.4", "fabric", null), null).write(dir);
        String before = json();
        assertEquals(1, run("jvm", "client", "memory", "6G"));
        assertEquals(1, run("jvm", "server", "memory"));
        assertEquals(1, run("jvm", "server", "memory", "6"));
        assertEquals(1, run("jvm", "server", "memory", "6G", "8G"));
        assertEquals(1, run("jvm", "server", "args", "-Xmx6G"));
        assertEquals(1, run("jvm", "server", "args", "-Xms6G"));
        assertEquals(1, run("jvm", "server", "args", "@file"));
        assertEquals(before, json());

        Compat.writeString(dir.resolve(Manifest.FILE), before.replace("\"content\"", "\"jvm\": {\"server\": {\"memory\": \"lots\"}}, \"content\""));
        assertTrue(assertThrows(EvokerException.class, () -> Manifest.read(dir)).getMessage().contains("like 6G"));
    }

    @Test
    void aServersOwnSettingsWin() {
        Jvm.Options pack = new Jvm.Options("6G", listOf("-XX:+UseZGC"));
        assertEquals(listOf("-Xmx6G", "-XX:+UseZGC"), Jvm.serverArgs(pack, "", null));
        assertEquals(listOf("-Xmx4G", "-XX:+UseZGC"), Jvm.serverArgs(pack, "4G", null));
        assertEquals(listOf("-Xmx6G", "-Da=b"), Jvm.serverArgs(pack, "", listOf("-Da=b")));
        assertEquals(listOf("-Xmx2G"), Jvm.serverArgs(pack, "", listOf("-Xmx2G")));
        assertEquals(listOf(), Jvm.serverArgs(new Jvm.Options(null, null), "", null));
    }

    @Test
    void quotesForTheShell() {
        assertEquals("@libraries/net/a_b-1.0/unix_args.txt", Main.shellQuote("@libraries/net/a_b-1.0/unix_args.txt", false));
        assertEquals("'-Dx=$(id);a'\\''b'", Main.shellQuote("-Dx=$(id);a'b", false));
        assertEquals("C:\\java\\bin", Main.shellQuote("C:\\java\\bin", true));
        assertEquals("\"C:\\Program Files\\java\"", Main.shellQuote("C:\\Program Files\\java", true));
    }
}
