package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Files keep the names their authors gave them: which, and what happens to files that are there already. */
class FileNamesTest {
    @TempDir
    Path game;

    private final FakeApi api = new FakeApi();
    private final Map<String, String> renamed = new TreeMap<>();

    @AfterEach
    void close() {
        api.close();
    }

    private static Lock.Entry entry(String type, String id, String url, String content) {
        return new Lock.Entry(type, listOf("client"), null, null, null, null, id, "v", "1", url,
                "sha256:" + FakeServer.hash("SHA-256", content.getBytes()), null, null);
    }

    private static String upstream(String type, String url) {
        return FileNames.upstream(entry(type, "ID", url, ""));
    }

    private static Lock lock(Object... keyEntries) {
        TreeMap<String, Lock.Entry> content = new TreeMap<>();
        for (int i = 0; i < keyEntries.length; i += 2) content.put((String) keyEntries[i], (Lock.Entry) keyEntries[i + 1]);
        return new Lock(null, null, content);
    }

    @Test
    void namesComeFromTheUrl() {
        assertEquals("Terralith_v2.6.5+26.3.zip", upstream("datapack", "https://cdn/x/Terralith_v2.6.5%2B26.3.zip"));
        assertEquals("a+b c.jar", upstream("mod", "https://cdn/a+b%20c.jar?token=x/y.jar#z"));
        assertEquals("Aurora's Shaders.zip", upstream("shaderpack", "https://cdn/Aurora's%20Shaders.zip"));
        assertEquals("Gr\u00F6\u00DFe.JAR", upstream("plugin", "https://cdn/Gr%C3%B6%C3%9Fe.JAR"));
    }

    @Test
    void unsafeOrUselessNamesAreRefused() {
        for (String name : listOf("download", "", "x.zip", ".jar", "..%2F..%2Fevil.jar", "a%5Cb.jar", "C%3Aa.jar", "nul.jar",
                "COM1.x.jar", "a%00.jar", "a%0A.jar", "%ZZ.jar", "%FF.jar", "-rf.jar", "%20a.jar", "a%22.jar")) {
            assertNull(upstream("mod", "https://cdn/" + name), name);
        }
        assertNull(upstream("mod", "https://cdn/" + new String(new char[250]).replace('\0', 'a') + ".jar"));
    }

    @Test
    void entriesWithTheSameNameGetPlainOnes() {
        Map<String, String> names = FileNames.of(lock(
                "modrinth:a", entry("mod", "AAAA", "https://cdn/1/Mod.jar", ""),
                "modrinth:b", entry("mod", "BBBB", "https://cdn/2/mod.jar", ""),
                "modrinth:c", entry("plugin", "CCCC", "https://cdn/3/mod.jar", ""),
                "url:d", entry("mod", "d", "https://cdn/download", "")));
        assertEquals("modrinth-AAAA.jar", names.get("modrinth:a"));
        assertEquals("modrinth-BBBB.jar", names.get("modrinth:b"));
        assertEquals("mod.jar", names.get("modrinth:c"), "in another folder");
        assertEquals("url-d.jar", names.get("url:d"));
    }

    @Test
    void aProjectIdCantLeaveTheFolder() throws IOException {
        // A lock is the pack's: its projectId must not become a path, as the plain name is used when the URL has no usable one.
        Lock.Entry evil = entry("mod", "x/../../../../owned", api.base + "/download", "evil");
        assertEquals("modrinth-x-..-..-..-..-owned.jar", FileNames.plain("modrinth:x", evil));
        assertEquals("url-b-c-d-.jar", FileNames.plain("url:a", entry("mod", "b\\c:d\n", "https://cdn/download", "")));
        assertEquals("url-My Mod.jar", FileNames.plain("url:a", entry("mod", "My Mod", "https://cdn/download", "")),
                "safe names stay as they were");

        api.bytes("/download", "evil".getBytes());
        assertEquals("[mods/modrinth-x-..-..-..-..-owned.jar]", place(lock(), lock("modrinth:x", evil)));
        assertTrue(Files.exists(game.resolve("mods/modrinth-x-..-..-..-..-owned.jar")));
        assertTrue(Files.notExists(game.getParent().getParent().resolve("owned.jar")));
    }

    @Test
    void installPathsStayInTheirFolder() {
        Installer installer = new Installer(game, new Http());
        Installer.Placed placed = new Installer.Placed(game, listOf(), lock());
        Lock.Entry e = entry("mod", "AAAA", "https://cdn/download", "");
        EvokerException thrown = org.junit.jupiter.api.Assertions.assertThrows(EvokerException.class,
                () -> installer.place("modrinth:a", e, game.resolve("mods"), "../../owned.jar", placed, renamed::put));
        assertTrue(thrown.getMessage().contains("escapes its folder"), thrown.getMessage());
    }

    /** Installs now over the files in before, which came from then; returns the files that are evoker's. */
    private Object place(Lock then, Lock now, String... before) {
        Installer installer = new Installer(game, new Http());
        Installer.Placed placed = new Installer.Placed(game, listOf(before), then);
        Map<String, String> names = FileNames.of(now);
        now.content().forEach((key, e) -> installer.place(key, e, game.resolve("mods"), names.get(key), placed, renamed::put));
        return placed.files.toString();
    }

    private Path file(String name, String content) throws IOException {
        Files.createDirectories(game.resolve("mods"));
        return Compat.writeString(game.resolve("mods").resolve(name), content);
    }

    @Test
    void filesOfOlderEvokersAreRenamedNotDownloaded() throws IOException {
        file("modrinth-AAAA.jar", "one");
        Lock lock = lock("modrinth:a", entry("mod", "AAAA", api.base + "/files/A-1.jar", "one"));

        assertEquals("[mods/A-1.jar]", place(lock, lock, "mods/modrinth-AAAA.jar"));

        assertEquals("one", Compat.readString(game.resolve("mods/A-1.jar")));
        assertTrue(Files.notExists(game.resolve("mods/modrinth-AAAA.jar")));
        assertEquals("{modrinth-AAAA.jar=A-1.jar}", renamed.toString());
        assertEquals(0, api.hits.get());
    }

    @Test
    void aFailedUpdateKeepsTheOldFile() throws IOException {
        file("A-1.jar", "one");
        Lock then = lock("modrinth:a", entry("mod", "AAAA", api.base + "/files/A-1.jar", "one"));
        Lock now = lock("modrinth:a", entry("mod", "AAAA", api.base + "/files/A-2.jar", "two"));

        Output.err(() -> assertEquals("[mods/A-1.jar]", place(then, now, "mods/A-1.jar"), "unreachable"));
        api.bytes("/files/A-2.jar", "changed".getBytes());
        Output.err(() -> assertEquals("[mods/A-1.jar]", place(then, now, "mods/A-1.jar"), "doesn't match the lock"));
        assertEquals("{}", renamed.toString());

        api.bytes("/files/A-2.jar", "two".getBytes());
        assertEquals("[mods/A-2.jar]", place(then, now, "mods/A-1.jar"));
        assertEquals("{A-1.jar=A-2.jar}", renamed.toString());
    }

    @Test
    void someoneElsesFileIsLeftAlone() throws IOException {
        Path mine = file("A-1.jar", "mine");
        api.bytes("/files/A-1.jar", "one".getBytes());
        Lock lock = lock("modrinth:a", entry("mod", "AAAA", api.base + "/files/A-1.jar", "one"));

        String err = Output.err(() -> assertEquals("[mods/modrinth-AAAA.jar]", place(Lock.empty(), lock)));
        assertTrue(err.contains("isn't evoker's"), err);
        Output.err(() -> assertEquals("[mods/modrinth-AAAA.jar]", place(lock, lock, "mods/modrinth-AAAA.jar"), "and next time"));
        assertEquals("mine", Compat.readString(mine));

        file("A-1.jar", "one");
        assertEquals("[mods/A-1.jar]", place(Lock.empty(), lock), "the same file, e.g. from an install that was cut short");
    }

    @Test
    void theGameKeepsRenamedPacksSelected() throws IOException {
        Path options = Compat.writeString(game.resolve("options.txt"), "fov:0.5\r\nresourcePacks:[\"vanilla\",\"file/Bob\\u0027s.zip\"]\r\n"
                + "incompatibleResourcePacks:[]\r\nlang:en_us");
        GameOptions.renamed(game, "resourcepack", "Bob's.zip", "Bob's 2.zip");
        assertEquals("fov:0.5\r\nresourcePacks:[\"vanilla\",\"file/Bob's 2.zip\"]\r\nincompatibleResourcePacks:[]\r\nlang:en_us",
                Compat.readString(options));

        Files.createDirectories(game.resolve("config"));
        Files.createDirectories(game.resolve("shaderpacks"));
        Path iris = Compat.writeString(game.resolve("config/iris.properties"), "#c\nenableShaders=true\nshaderPack=modrinth-BSL.zip\n");
        Compat.writeString(game.resolve("shaderpacks/modrinth-BSL.zip.txt"), "SHADOW=1");
        GameOptions.renamed(game, "shaderpack", "modrinth-BSL.zip", "BSL \u00FC v10.zip");
        assertEquals("#c\nenableShaders=true\nshaderPack=BSL \\u00FC v10.zip\n", Compat.readString(iris));
        assertEquals("SHADOW=1", Compat.readString(game.resolve("shaderpacks/BSL \u00FC v10.zip.txt")));
        GameOptions.renamed(game, "shaderpack", "other.zip", "another.zip");
        assertEquals("#c\nenableShaders=true\nshaderPack=BSL \\u00FC v10.zip\n", Compat.readString(iris));
    }
}
