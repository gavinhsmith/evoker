package com.gavinhsmith.evoker;

import com.fasterxml.jackson.dataformat.toml.TomlMapper;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipFile;
import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.setOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** create, add, url and remove end to end: they write evoker.json and evoker.lock, and never install anything. */
class PackTest {
    @TempDir
    Path dir;

    final FakeApi api = new FakeApi();

    @AfterEach
    void close() {
        api.close();
    }

    private int run(String... args) {
        return Main.run(dir, api.apis(), args);
    }

    private void fabric() {
        api.json("/fabric/v2/versions/loader/1.21.4", "fabric-loaders.json")
                .json("/fabric/v2/versions/installer", "fabric-installers.json");
    }

    /** A fabric pack whose Modrinth has alpha 2.0 (server-side, requires beta) and beta 1.0 (both sides). */
    private void fabricPack(String side) {
        fabric();
        api.json("/modrinth/v2/project/alpha", "modrinth-project-alpha.json")
                .json(FakeApi.modrinthVersions("AAAA", "1.21.4"), "modrinth-versions-alpha.json", "sha512", "A512")
                .json("/modrinth/v2/project/beta", "modrinth-project-beta.json")
                .json("/modrinth/v2/project/BBBB", "modrinth-project-beta.json")
                .json(FakeApi.modrinthVersions("BBBB", "1.21.4"), "modrinth-versions-beta.json", "sha512", "B512")
                .json("/modrinth/v2/project/shiny", "modrinth-project-client.json")
                .json(FakeApi.modrinthVersions("SSSS", "1.21.4"), "modrinth-versions-mixed.json");
        assertEquals(0, run("create", "My Pack", "fabric", "1.21.4", "--side", side));
    }

    /** Everything in the pack folder except evoker.json and evoker.lock. */
    private List<String> otherFiles() throws IOException {
        try (Stream<Path> files = Files.list(dir)) {
            return files.map(f -> f.getFileName().toString())
                    .filter(n -> !n.equals(Manifest.FILE) && !n.equals(Lock.FILE)).collect(Collectors.toList());
        }
    }

    @Test
    void createWritesThePackAndLocksTheGame() throws IOException {
        fabric();

        assertEquals(0, run("create", "My Pack", "Fabric", "1.21.4"));

        Manifest m = Manifest.read(dir);
        assertEquals("My Pack", m.name());
        assertEquals("both", m.side());
        assertEquals(new Manifest.Game("1.21.4", "fabric", "latest"), m.game());
        Lock lock = Lock.read(dir);
        assertEquals(new Lock.Game("1.21.4", "fabric", "0.19.5"), lock.game());
        assertEquals(new Lock.Server(api.base + "/fabric/v2/versions/loader/1.21.4/0.19.5/1.1.2/server/jar", null),
                lock.server());
        assertEquals(listOf(), otherFiles());
    }

    /** The names in a zip, in order. */
    private static List<String> entries(Path zip) throws IOException {
        try (ZipFile z = new ZipFile(zip.toFile())) {
            return z.stream().map(java.util.zip.ZipEntry::getName).collect(Collectors.toList());
        }
    }

    @Test
    void zipHoldsOnlyThePack() throws IOException {
        fabric();
        assertEquals(0, run("create", "My Pack", "fabric", "1.21.4"));
        Files.createDirectories(dir.resolve("overrides/config"));
        Compat.writeString(dir.resolve("overrides/config/a.toml"), "a");
        Files.write(dir.resolve("icon.png"), new byte[] {1});
        Files.createDirectories(dir.resolve(".git/objects"));
        Compat.writeString(dir.resolve(".git/HEAD"), "ref");
        Compat.writeString(dir.resolve("notes.txt"), "notes");
        Compat.writeString(dir.resolve("README.md"), "readme");

        String out = Output.out(() -> assertEquals(0, run("zip")));

        Path zip = dir.resolve("My Pack.zip");
        List<String> pack = listOf("README.md", "evoker.json", "evoker.lock", "icon.png", "overrides/config/a.toml");
        assertEquals(pack, entries(zip));
        assertTrue(out.contains("recorded the changed override files"), out);
        assertTrue(Lock.read(dir).overrideFiles().containsKey("overrides/config/a.toml"), "edited without an update");

        byte[] first = Files.readAllBytes(zip);
        assertEquals(0, run("zip"));
        assertEquals(pack, entries(zip));
        org.junit.jupiter.api.Assertions.assertArrayEquals(first, Files.readAllBytes(zip), "same pack, same bytes");

        assertEquals(0, run("zip", "out/live.zip"));
        assertTrue(Files.exists(dir.resolve("out/live.zip")));
        String err = Output.err(() -> assertEquals(1, run("zip", "pack.tar")));
        assertTrue(err.contains("writes a .zip"), err);
    }

    private final byte[] beta = "beta".getBytes();

    /** A fabric pack with modrinth:beta (both sides), an optional URL shader, a URL data pack, and overrides. */
    private void exportablePack() throws IOException {
        fabric();
        api.json("/modrinth/v2/project/beta", "modrinth-project-beta.json")
                .json("/modrinth/v2/project/BBBB", "modrinth-project-beta.json")
                .json(FakeApi.modrinthVersions("BBBB", "1.21.4"), "modrinth-versions-beta.json",
                        "sha512", FakeServer.hash("SHA-512", beta))
                .bytes("/files/beta-1.jar", beta)
                .bytes("/dl/shader.zip", "shader".getBytes())
                .bytes("/dl/dp.zip", "dp".getBytes());
        assertEquals(0, run("create", "My Pack", "fabric", "1.21.4", "--author", "Gavin \"G\"", "--description", "Two\n lines"));
        assertEquals(0, run("add", "beta"));
        assertEquals(0, run("add", "url:shiny", api.base + "/dl/shader.zip", "--type", "shaderpack", "--optional"));
        assertEquals(0, run("add", "url:dp", api.base + "/dl/dp.zip", "--type", "datapack"));
        Files.createDirectories(dir.resolve("overrides/config"));
        Compat.writeString(dir.resolve("overrides/config/a.toml"), "a");
        Files.createDirectories(dir.resolve("client-overrides"));
        Compat.writeString(dir.resolve("client-overrides/options.txt"), "o");
    }

    @Test
    void exportMrpackWritesAModrinthPackThatImportReads() throws IOException {
        exportablePack();

        String err = Output.err(() -> assertEquals(0, run("export", "mrpack")));

        assertTrue(err.contains("leaving out [url:dp]"), err);
        Path mrpack = dir.resolve("My Pack.mrpack");
        assertEquals(listOf("client-overrides/options.txt", "modrinth.index.json", "overrides/config/a.toml"),
                entries(mrpack));
        Mrpack read = Mrpack.read(mrpack);
        assertEquals("My Pack", read.name());
        assertEquals("Two lines", read.description());
        assertEquals(new Manifest.Game("1.21.4", "fabric", "0.19.5"), read.game());
        assertEquals(listOf(
                new Mrpack.PackFile("mods/beta-1.jar", FakeServer.hash("SHA-512", beta), api.base + "/files/beta-1.jar",
                        "required", "required"),
                new Mrpack.PackFile("shaderpacks/shader.zip", FakeServer.hash("SHA-512", "shader".getBytes()),
                        api.base + "/dl/shader.zip", "optional", "unsupported")), read.files());
        assertEquals(2, read.overrides());

        api.bytes("/files/beta-1.jar", "changed".getBytes());
        err = Output.err(() -> assertEquals(1, run("export", "mrpack")));
        assertTrue(err.contains("modrinth:beta: download does not match"), err);
        assertEquals(1, run("export", "mrpack", "pack.zip"));
    }

    @Test
    void exportPackwizWritesAPackThatImportReads() throws IOException {
        exportablePack();

        String err = Output.err(() -> assertEquals(0, run("export", "packwiz", "pw")));

        assertTrue(err.contains("leaving out [client-overrides/options.txt]"), err);
        Packwiz packwiz = Packwiz.of(null, "pw", dir);
        Mrpack read = packwiz.read();
        assertEquals("Gavin \"G\"", read.author());
        assertEquals("Two lines", read.description());
        assertEquals(new Manifest.Game("1.21.4", "fabric", "0.19.5"), read.game());
        assertEquals(listOf(
                new Mrpack.PackFile("mods/beta-1.jar", FakeServer.hash("SHA-512", beta), api.base + "/files/beta-1.jar",
                        "unknown", "unknown"),
                new Mrpack.PackFile("shaderpacks/shader.zip", null, api.base + "/dl/shader.zip", "optional", "unsupported")),
                read.files());
        assertEquals(1, read.overrides());
        packwiz.copyOverrides(dir.resolve("copy"));
        assertEquals("a", Compat.readString(dir.resolve("copy/overrides/config/a.toml")), "index.toml hashes check out");
        String beta = Compat.readString(dir.resolve("pw/mods/beta.pw.toml"));
        assertTrue(beta.contains("[update.modrinth]\nmod-id = \"BBBB\""), beta);

        TomlMapper toml = new TomlMapper();
        String indexHash = FakeServer.hash("SHA-256", Files.readAllBytes(dir.resolve("pw/index.toml")));
        assertEquals(indexHash, toml.readTree(dir.resolve("pw/pack.toml").toFile()).path("index").path("hash").asText(""));

        Compat.writeString(dir.resolve("pw/README.md"), "readme");
        assertEquals(0, run("remove", "url:shiny"));
        Output.err(() -> assertEquals(0, run("export", "packwiz", "pw")));
        assertTrue(Files.exists(dir.resolve("pw/README.md")), "only the earlier export is replaced");
        assertTrue(Files.notExists(dir.resolve("pw/shaderpacks/shiny.pw.toml")));

        err = Output.err(() -> assertEquals(1, run("export", "packwiz", "copy")));
        assertTrue(err.contains("isn't a packwiz pack"), err);
    }

    @Test
    void exportRefusesPluginServers() {
        api.json("/paper/v3/projects/paper/versions/1.21.4/builds", "paper-builds.json", "sha256", "abc");
        assertEquals(0, run("create", "P", "paper", "1.21.4"));
        String err = Output.err(() -> assertEquals(1, run("export", "mrpack")));
        assertTrue(err.contains("can't run paper"), err);
        err = Output.err(() -> assertEquals(1, run("export", "zip")));
        assertTrue(err.contains("usage: evoker export mrpack"), err);
    }

    @Test
    void installIsForEvokerPacksAndImportForModpacks() throws IOException {
        String err = Output.err(() -> assertEquals(1, run("install", "pack.mrpack")));
        assertTrue(err.contains("evoker import pack.mrpack"), err);
        Files.createDirectories(dir.resolve("sub"));
        Compat.writeString(dir.resolve("sub/evoker.json"), "{}");
        err = Output.err(() -> assertEquals(1, run("import", "sub")));
        assertTrue(err.contains("evoker install sub"), err);
    }

    @Test
    void updateRecordsTheOverrideFiles() throws IOException {
        fabric();
        assertEquals(0, run("create", "P", "fabric", "1.21.4"));
        Files.createDirectories(dir.resolve("overrides/config"));
        Compat.writeString(dir.resolve("overrides/config/a.toml"), "x");

        assertEquals(0, run("update"));

        assertEquals("sha256:" + FakeServer.hash("SHA-256", "x".getBytes()),
                Lock.read(dir).overrideFiles().get("overrides/config/a.toml"));
    }

    @Test
    void paperDefaultsToAServerPackOnTheNewestRelease() {
        api.json("/mojang/mc/game/version_manifest_v2.json", "mojang-manifest.json")
                .json("/paper/v3/projects/paper/versions/1.21.4/builds", "paper-builds.json", "sha256", "abc");

        assertEquals(0, run("create", "Plugins", "paper"));

        assertEquals("server", Manifest.read(dir).side());
        assertEquals("1.21.4", Manifest.read(dir).game().version());
        assertEquals("sha256:abc", Lock.read(dir).server().hash());
    }

    @Test
    void aClientPackLocksNoServer() {
        fabric();

        assertEquals(0, run("create", "Visuals", "fabric", "1.21.4", "--side", "client"));
        assertEquals(1, run("create", "X", "fabric", "1.21.4", "--side", "nether"));

        assertEquals("client", Manifest.read(dir).side());
        assertEquals("0.19.5", Lock.read(dir).game().build());
        assertNull(Lock.read(dir).server());
    }

    @Test
    void createRefusesToOverwriteAndUnknownLoaders() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{}");
        String err = Output.err(() -> assertEquals(1, run("create", "x", "paper", "1.21.4")));
        assertTrue(err.contains("already exists"), err);
        assertEquals("{}", Compat.readString(dir.resolve(Manifest.FILE)));

        Files.delete(dir.resolve(Manifest.FILE));
        err = Output.err(() -> assertEquals(1, run("create", "x", "forge", "1.21.4")));
        assertTrue(err.contains("unknown loader forge"), err);
    }

    @Test
    void createGitInitsARepository() {
        assumeTrue(gitAvailable(), "git is not installed");
        fabric();

        Output.err(() -> assertEquals(0, run("create", "x", "fabric", "1.21.4", "--git")));

        assertTrue(Files.isDirectory(dir.resolve(".git")));
    }

    @Test
    void addResolvesSidesAndDependenciesWithoutInstalling() throws IOException {
        fabricPack("both");

        Output.err(() -> assertEquals(0, run("add", "alpha")));

        assertEquals(setOf("modrinth:alpha"), Manifest.read(dir).content().keySet());
        Lock lock = Lock.read(dir);
        Lock.Entry alpha = lock.content().get("modrinth:alpha"), beta = lock.content().get("modrinth:beta");
        assertEquals("2.0", alpha.version());
        assertEquals(listOf("client", "server"), alpha.sides(), "server required, client optional: both");
        assertEquals("sha512:A512", alpha.hash());
        assertEquals(listOf("modrinth:alpha"), beta.requiredBy());
        assertEquals(listOf("client", "server"), beta.sides(), "where alpha needs it");
        assertEquals(listOf(), otherFiles());
    }

    @Test
    void addPinsAndOptional() {
        fabricPack("both");

        assertEquals(0, run("add", "beta@1.0", "--optional"));

        assertEquals(new Manifest.Content("1.0", null, true, null, null), Manifest.read(dir).content().get("modrinth:beta"));
        Lock.Entry beta = Lock.read(dir).content().get("modrinth:beta");
        assertEquals(Boolean.TRUE, beta.optional());
        assertEquals(listOf("client", "server"), beta.sides());
    }

    @Test
    void addRefusesWhatCannotRunOnThePacksSides() throws IOException {
        fabricPack("server");
        String before = Compat.readString(dir.resolve(Manifest.FILE));

        // shiny is only a resource pack on fabric: client-only
        String err = Output.err(() -> assertEquals(1, run("add", "shiny")));

        assertTrue(err.contains("runs only on the client, and this is a server pack"), err);
        assertEquals(before, Compat.readString(dir.resolve(Manifest.FILE)));
    }

    @Test
    void addsSeveralAtOnceOrNone() {
        fabricPack("both");
        String err = Output.err(() -> assertEquals(1, run("add", "beta", "nope")));
        assertTrue(err.contains("no Modrinth project \"nope\""), err);
        assertTrue(Manifest.read(dir).content().isEmpty());
        err = Output.err(() -> assertEquals(1, run("add", "beta", "modrinth:beta@1.0")));
        assertTrue(err.contains("modrinth:beta is there twice"), err);
        err = Output.err(() -> assertEquals(1, run("add", "beta", "url:x", api.base + "/dl/x.jar")));
        assertTrue(err.contains("one at a time"), err);

        String out = Output.out(() -> Output.err(() -> assertEquals(0, run("add", "alpha", "modrinth:beta@1.0", "--optional"))));
        assertTrue(out.contains("+ modrinth:alpha") && out.contains("+ modrinth:beta"), out);
        Map<String, Manifest.Content> content = Manifest.read(dir).content();
        assertEquals(new Manifest.Content("latest", null, true, null, null), content.get("modrinth:alpha"));
        assertEquals(new Manifest.Content("1.0", null, true, null, null), content.get("modrinth:beta"));
        assertEquals(listOf("modrinth:alpha"), Lock.read(dir).content().get("modrinth:beta").requiredBy());
    }

    @Test
    void aGroupIsLockedListedAndChangedOffline() throws IOException {
        fabricPack("both");
        String err = Output.err(() -> assertEquals(1, run("add", "beta", "--group", " ")));
        assertTrue(err.contains("a group needs a name"), err);

        assertEquals(0, run("add", "beta@1.0", "--group", "Extra Stuff"));

        Lock.Entry beta = Lock.read(dir).content().get("modrinth:beta");
        assertEquals("Extra Stuff", beta.group());
        assertEquals(Boolean.TRUE, beta.optional(), "a group is optional");
        assertTrue(Output.out(() -> run("list")).contains("optional (Extra Stuff)"));
        assertTrue(Output.out(() -> run("list", "--output=json")).contains("\"group\": \"Extra Stuff\""));

        Path file = dir.resolve(Manifest.FILE);
        Compat.writeString(file, Compat.readString(file).replace("Extra Stuff", "Renamed"));
        assertEquals(0, run("update"));
        assertEquals("Renamed", Lock.read(dir).content().get("modrinth:beta").group());
    }

    @Test
    void anExcludedDependencyIsNamedByItsSlug() {
        fabricPack("both");
        Output.err(() -> assertEquals(0, run("add", "alpha", "--exclude", "beta, nothing")));
        assertEquals(setOf("modrinth:alpha"), Lock.read(dir).content().keySet(), "alpha depends on BBBB, which is beta");
        assertEquals(listOf("modrinth:beta", "modrinth:nothing"), Manifest.read(dir).content().get("modrinth:alpha").exclude());
    }

    @Test
    void addFailureLeavesThePackUntouched() throws IOException {
        fabricPack("both");
        String manifest = Compat.readString(dir.resolve(Manifest.FILE)), lock = Compat.readString(dir.resolve(Lock.FILE));

        Output.err(() -> assertEquals(1, run("add", "nope")));

        assertEquals(manifest, Compat.readString(dir.resolve(Manifest.FILE)));
        assertEquals(lock, Compat.readString(dir.resolve(Lock.FILE)));
    }

    @Test
    void urlEntriesAreHashedButNotInstalled() throws IOException {
        fabricPack("both");
        byte[] pack = "pack".getBytes();
        api.bytes("/dl/pack.zip", pack);

        assertEquals(0, run("add", "url:mypack", api.base + "/dl/pack.zip", "--type", "resourcepack", "--optional"));

        assertEquals(new Manifest.Content(null, null, true, "resourcepack", api.base + "/dl/pack.zip"),
                Manifest.read(dir).content().get("url:mypack"));
        Lock.Entry e = Lock.read(dir).content().get("url:mypack");
        assertEquals("sha256:" + FakeServer.hash("SHA-256", pack), e.hash());
        assertEquals(FakeServer.hash("SHA-1", pack), e.sha1());
        assertEquals(listOf("client"), e.sides());
        assertEquals(listOf(), otherFiles());
    }

    @Test
    void urlModsNeedASide() {
        fabricPack("both");
        String err = Output.err(() -> assertEquals(1, run("add", "url:x", api.base + "/dl/x.jar", "--type", "mod")));
        assertTrue(err.contains("needs --side"), err);
        assertEquals(1, run("add", "url:bad name", api.base + "/dl/x.jar", "--type", "plugin"));
        err = Output.err(() -> assertEquals(1, run("add", "url:x", api.base + "/dl/x.jar")));
        assertTrue(err.contains("--type <type>"), err);
    }

    @Test
    void addPointsUrlsAtTheUrlCommand() {
        fabricPack("both");
        String err = Output.err(() -> assertEquals(1, run("add", api.base + "/dl/x.jar")));
        assertTrue(err.contains("evoker add url:<name> <url>"), err);
    }

    @Test
    void removeDropsTheEntryAndItsOrphanedDependencies() {
        fabricPack("both");
        Output.err(() -> run("add", "alpha"));

        String err = Output.err(() -> assertEquals(1, run("remove", "beta")));
        assertTrue(err.contains("required by [modrinth:alpha]"), err);

        api.hits.set(0);
        assertEquals(0, run("remove", "alpha"));

        assertTrue(Lock.read(dir).content().isEmpty());
        assertTrue(Manifest.read(dir).content().isEmpty());
        assertEquals(0, api.hits.get(), "removing needs no network");
    }

    private static boolean gitAvailable() {
        try {
            return new ProcessBuilder("git", "--version").start().waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
