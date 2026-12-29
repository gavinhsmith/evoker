package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static com.gavinhsmith.evoker.Compat.setOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What evoker prints on a terminal, and everywhere else. */
class TerminalTest {
    private static final String ERASE = "\r\033[K";

    @TempDir
    Path dir;

    @AfterEach
    void plain() {
        Terminal.live = false;
        Terminal.colors = false;
    }

    private static Lock.Entry entry(String version, String... requiredBy) {
        List<String> by = requiredBy.length == 0 ? null : listOf(requiredBy);
        return new Lock.Entry("mod", listOf("client"), null, null, null, null, "ID", version, version, "https://cdn/x.jar",
                "sha256:00", null, by);
    }

    private static Lock lock(Object... keyEntries) {
        TreeMap<String, Lock.Entry> content = new TreeMap<>();
        for (int i = 0; i < keyEntries.length; i += 2) content.put((String) keyEntries[i], (Lock.Entry) keyEntries[i + 1]);
        return new Lock(null, null, content);
    }

    private static String changes() {
        Lock before = lock("modrinth:a", entry("1.0"), "modrinth:gone", entry("3.0"));
        Lock after = lock("modrinth:a", entry("2.0"), "modrinth:asked", entry("5", "modrinth:a"), "modrinth:library", entry("1.1", "modrinth:a", "modrinth:b", "modrinth:c", "modrinth:d"));
        Manifest manifest = new Manifest("Test", "client", new Manifest.Game("1.21.4", "fabric", null),
                mapOf("modrinth:asked", new Manifest.Content("latest", null, false, null, null, null, null, null)));
        return Output.out(() -> Main.printChanges(before, after, manifest, setOf(), "text")).replace(System.lineSeparator(), "\n");
    }

    @Test
    void elsewhereItIsPlainLines() {
        assertEquals("evoker: ~ modrinth:a        1.0 -> 2.0\n"
                + "evoker: + modrinth:asked    5\n"
                + "evoker: - modrinth:gone     3.0\n"
                + "evoker: + modrinth:library  1.1  dependency of modrinth:a, modrinth:b and 2 more\n"
                + "evoker: 2 added, 1 updated, 1 removed\n", changes());
        assertEquals("", Output.out(() -> Terminal.status("looking")));
        assertEquals("evoker: warning: careful", Output.err(() -> Main.warn("careful")).replace(System.lineSeparator(), ""));
        assertEquals(Progress.NONE, Terminal.install());
    }

    @Test
    void aTerminalGetsColorsAndNoPrefix() {
        Terminal.live = true;
        assertFalse(changes().contains("\033"), "NO_COLOR");
        Terminal.colors = true;
        String out = changes();
        assertTrue(out.contains("\033[32m+ modrinth:library\033[0m  1.1"), out);
        assertFalse(out.contains("evoker:"), out);
        assertEquals("\033[33mwarning:\033[0m careful", Output.err(() -> Main.warn("careful")).replace(System.lineSeparator(), ""));
    }

    @Test
    void theStatusGoesAwayAndNeverWraps() {
        Terminal.live = true;
        String out = Output.out(() -> {
            Terminal.status(new String(new char[200]).replace('\0', 'x'));
            Main.log("done");
        });
        assertEquals(ERASE + new String(new char[76]).replace('\0', 'x') + "..." + ERASE + "done", out.replace(System.lineSeparator(), ""));
    }

    @Test
    void downloadsAreCountedAndSummedUp() {
        Terminal.live = true;
        String out = Output.out(() -> {
            try (Progress progress = Terminal.install()) {
                progress.total(12);
                progress.next();
                progress.next();
                try (Progress.Download sodium = progress.file("modrinth:sodium 1.0")) {
                    sodium.bytes(1_000_000, 4_000_000);
                    sodium.bytes(4_000_000, 4_000_000);
                }
                progress.next();
                Progress.Download iris = progress.file("modrinth:iris 1.0");
                iris.bytes(500, -1);
                progress.file("modrinth:lithium 1.0");
            }
        });
        assertTrue(out.contains("[ 2/12]  25% of 4.0 MB  modrinth:sodium 1.0"), out);
        assertTrue(out.contains("[ 3/12] 1 kB  modrinth:iris 1.0"), out);
        assertTrue(out.contains("[ 3/12] 4.0 MB  modrinth:iris 1.0, modrinth:lithium 1.0"), out);
        assertTrue(out.trim().endsWith(ERASE + "downloaded 2 files (4.0 MB)"), out);
    }

    @Test
    void theStatusSaysHowLongTheRestTakes() {
        Terminal.live = true;
        String out = Output.out(() -> {
            try (Progress progress = Terminal.install()) {
                progress.total(2);
                progress.expect("a", 1_000_000);
                progress.expect("b", 500_000_000);
                Progress.Download a = progress.file("a");
                for (int i = 1; i <= 35; i++) {
                    a.bytes(i * 10_000, 1_000_000);
                    Thread.sleep(100);
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        assertTrue(out.contains("% of 1.0 MB  a, about ") && out.contains(" left"), out);
    }

    @Test
    void versionAndHelpHaveShortFlags() {
        for (String flag : listOf("version", "-v", "--version")) {
            assertEquals("evoker " + Main.VERSION, Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, flag))).trim());
        }
        for (String flag : listOf("help", "-h", "--help")) {
            assertTrue(Output.out(() -> assertEquals(0, Main.run(dir, Apis.DEFAULT, flag))).startsWith("usage: evoker"), flag);
        }
    }

    @Test
    void aMistypedCommandIsJustAnError() {
        String err = Output.err(() -> assertEquals(1, Main.run(dir, Apis.DEFAULT, "lsit")));
        assertEquals("error: unknown command: lsit (evoker help lists them)", err.trim());
    }

    @Test
    void onlyEvokersOwnColorsReachTheTerminal() {
        Terminal.colors = true;
        String ours = Terminal.red("error:") + " " + Terminal.dim("x") + Terminal.bold("y");
        assertEquals(ours, Terminal.safe(ours));

        String name = "Pack\033]0;owned\007\033]52;c;Y3VybA==\007\033[2J\033[1A\r\bmore\u009b31m\u202egnp.jar";
        String shown = Terminal.safe(name);
        assertEquals("Pack]0;owned]52;c;Y3VybA==[2J[1Amore31mgnp.jar", shown, "the escapes are gone; their text is harmless");
        assertEquals("a\n\tb \u00e9 \u65e5", Terminal.safe("a\n\tb \u00e9 \u65e5"), "line breaks, tabs and letters stay");
    }

    @Test
    void messagesWithAPacksTextAreSafe() {
        String err = Output.err(() -> Main.warn("modrinth:x needs Evil\033]0;title\007 Pack"));
        assertFalse(err.contains("\033"), err);
        assertTrue(err.contains("Evil]0;title Pack"), err);

        // An ESC, which safe would drop (and which every code page can print: not Windows' cp1252 a bidi override)
        String json = Output.out(() -> Terminal.json("{\"name\": \"a\033b\"}"));
        assertTrue(json.contains("a\033b"), "JSON is for scripts, as it is");
    }
}
