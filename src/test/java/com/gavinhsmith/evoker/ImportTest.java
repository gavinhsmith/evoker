package com.gavinhsmith.evoker;

import java.util.stream.Collectors;
import java.util.stream.Stream;
import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** evoker import end to end: a pack whose alpha mod is on Modrinth and whose other files are not. */
class ImportTest {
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

    @BeforeEach
    void apis() {
        api.json("/fabric/v2/versions/installer", "fabric-installers.json")
                // the pack's hashes: only alpha is known to Modrinth
                .bytes("/modrinth/v2/version_files", "{\"A512\": {\"id\": \"a2\", \"project_id\": \"AAAA\", \"version_number\": \"2.0\"}}\n".getBytes())
                .bytes("/modrinth/v2/projects?ids=" + Http.enc("[\"AAAA\"]"),
                        "[{\"id\": \"AAAA\", \"slug\": \"alpha\"}]".getBytes())
                // what the lock then resolves: alpha 2.0 (requires beta)
                .json("/modrinth/v2/project/alpha", "modrinth-project-alpha.json")
                .json(FakeApi.modrinthVersions("AAAA", "1.21.4"), "modrinth-versions-alpha.json", "sha512", "A512")
                .json("/modrinth/v2/project/BBBB", "modrinth-project-beta.json")
                .json(FakeApi.modrinthVersions("BBBB", "1.21.4"), "modrinth-versions-beta.json", "sha512", "B512")
                // url entries are hashed once
                .bytes("/files/external.jar", "external".getBytes())
                .bytes("/files/client.jar", "client".getBytes())
                .bytes("/files/shader.zip", "shader".getBytes());
    }

    private Path pack() throws IOException {
        return MrpackTest.pack(dir.resolve("test.mrpack"), String.format(MrpackTest.INDEX, api.base),
                mapOf("overrides/config/alpha.toml", "configured"));
    }

    @Test
    void importsAFile() throws IOException {
        pack();

        String err = Output.err(() -> assertEquals(0, run("import", "test.mrpack")));

        Manifest m = Manifest.read(dir);
        assertEquals("Test Pack", m.name());
        assertEquals("both", m.side());
        assertEquals(new Manifest.Game("1.21.4", "fabric", "0.19.5"), m.game());
        assertEquals(new Manifest.Content("2.0", "both", null, "mod", null), m.content().get("modrinth:alpha"));
        assertEquals(new Manifest.Content(null, "both", null, "mod", api.base + "/files/external.jar"),
                m.content().get("url:External-Mod"));
        assertEquals(new Manifest.Content(null, "client", true, "mod", api.base + "/files/client.jar"),
                m.content().get("url:shiny-client"));
        assertEquals(new Manifest.Content(null, null, null, "shaderpack", api.base + "/files/shader.zip"),
                m.content().get("url:pretty"));
        assertEquals(4, m.content().size());
        assertTrue(err.contains("config/alpha.toml"), "files outside mods/, resourcepacks/, shaderpacks/: " + err);
        assertEquals("configured", Compat.readString(dir.resolve("overrides/config/alpha.toml")), "overrides are copied");

        Lock lock = Lock.read(dir);
        assertEquals("0.19.5", lock.game().build());
        assertEquals(listOf("client", "server"), lock.content().get("modrinth:alpha").sides(), "the pack's env wins");
        assertEquals(listOf("modrinth:alpha"), lock.content().get("modrinth:beta").requiredBy(), "dependencies resolve");
        assertEquals(listOf("client"), lock.content().get("url:pretty").sides());
        assertEquals(Boolean.TRUE, lock.content().get("url:shiny-client").optional());
        assertTrue(lock.overrideFiles().containsKey("overrides/config/alpha.toml"));
    }

    @Test
    void importsAModrinthModpackBySlug() throws IOException {
        byte[] zip = Files.readAllBytes(pack());
        Files.delete(dir.resolve("test.mrpack"));
        api.bytes("/modrinth/v2/project/testpack/version",
                String.format("[{\"version_number\": \"1.2.0\", \"version_type\": \"release\",\n"
                + "  \"files\": [{\"url\": \"%s/files/test.mrpack\", \"primary\": true}]}]\n", api.base).getBytes())
                .bytes("/files/test.mrpack", zip);

        Output.err(() -> assertEquals(0, run("import", "testpack")));

        assertTrue(Manifest.read(dir).content().containsKey("modrinth:alpha"));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(listOf(Manifest.FILE, Lock.FILE, "overrides"),
                    files.map(f -> f.getFileName().toString()).sorted().collect(Collectors.toList()), "nothing else is written");
        }
    }

    /** A packwiz pack: alpha (Modrinth, both sides), an optional client mod from a URL, a CurseForge-only mod, a config. */
    private Map<String, String> packwiz() {
        String config = "renderDistance = 12\n";
        Map<String, String> files = new LinkedHashMap<>();
        files.put("pack.toml", "name = \"Wiz Pack\"\n"
                + "author = \"Merlin\"\n"
                + "version = \"2.0.0\"\n"
                + "pack-format = \"packwiz:1.1.0\"\n"
                + "\n"
                + "[index]\n"
                + "file = \"index.toml\"\n"
                + "hash-format = \"sha256\"\n"
                + "hash = \"ignored\"\n"
                + "\n"
                + "[versions]\n"
                + "minecraft = \"1.21.4\"\n"
                + "fabric = \"0.19.5\"\n");
        files.put("index.toml", String.format("hash-format = \"sha256\"\n"
                + "\n"
                + "[[files]]\n"
                + "file = \"config/my mod.toml\"\n"
                + "hash = \"%s\"\n"
                + "\n"
                + "[[files]]\n"
                + "file = \"mods/alpha.pw.toml\"\n"
                + "hash = \"x\"\n"
                + "metafile = true\n"
                + "\n"
                + "[[files]]\n"
                + "file = \"mods/zoom.pw.toml\"\n"
                + "hash = \"x\"\n"
                + "metafile = true\n"
                + "\n"
                + "[[files]]\n"
                + "file = \"mods/cursed.pw.toml\"\n"
                + "hash = \"x\"\n"
                + "metafile = true\n", FakeServer.hash("SHA-256", config.getBytes())));
        files.put("config/my mod.toml", config);
        files.put("mods/alpha.pw.toml", String.format("name = \"Alpha\"\n"
                + "filename = \"alpha-2.jar\"\n"
                + "side = \"both\"\n"
                + "\n"
                + "[download]\n"
                + "url = \"%s/files/alpha-2.jar\"\n"
                + "hash-format = \"sha512\"\n"
                + "hash = \"A512\"\n"
                + "\n"
                + "[update.modrinth]\n"
                + "mod-id = \"AAAA\"\n"
                + "version = \"a2\"\n", api.base));
        files.put("mods/zoom.pw.toml", String.format("name = \"Zoom\"\n"
                + "filename = \"zoom.jar\"\n"
                + "side = \"client\"\n"
                + "\n"
                + "[download]\n"
                + "url = \"%s/files/client.jar\"\n"
                + "hash-format = \"sha1\"\n"
                + "hash = \"abc\"\n"
                + "\n"
                + "[option]\n"
                + "optional = true\n"
                + "description = \"Zoom in\"\n", api.base));
        files.put("mods/cursed.pw.toml", "name = \"Cursed\"\n"
                + "filename = \"cursed.jar\"\n"
                + "side = \"both\"\n"
                + "\n"
                + "[download]\n"
                + "hash-format = \"sha1\"\n"
                + "hash = \"abc\"\n"
                + "mode = \"metadata:curseforge\"\n"
                + "\n"
                + "[update.curseforge]\n"
                + "file-id = 1\n"
                + "project-id = 2\n");
        return files;
    }

    private void checkWizPack(String err) throws IOException {
        Manifest m = Manifest.read(dir);
        assertEquals("Wiz Pack", m.name());
        assertEquals("Merlin", m.author());
        assertNull(m.description());
        assertEquals(new Manifest.Game("1.21.4", "fabric", "0.19.5"), m.game());
        assertEquals(new Manifest.Content("2.0", null, null, "mod", null), m.content().get("modrinth:alpha"),
                "packwiz's default side says nothing: evoker works it out");
        assertEquals(listOf("client", "server"), Lock.read(dir).content().get("modrinth:alpha").sides(), "from Modrinth");
        assertEquals(new Manifest.Content(null, "client", true, "mod", api.base + "/files/client.jar"),
                m.content().get("url:zoom"));
        assertEquals(2, m.content().size());
        assertTrue(err.contains("skipping 1 CurseForge files") && err.contains("Cursed"), err);
        assertEquals("renderDistance = 12\n", Compat.readString(dir.resolve("overrides/config/my mod.toml")));
        assertTrue(Lock.read(dir).overrideFiles().containsKey("overrides/config/my mod.toml"));
        assertEquals(listOf("modrinth:alpha"), Lock.read(dir).content().get("modrinth:beta").requiredBy());
    }

    @Test
    void importsAPackwizFolder() throws IOException {
        Path wiz = dir.resolve("wiz");
        for (Map.Entry<String, String> f : packwiz().entrySet()) {
            Files.createDirectories(wiz.resolve(f.getKey()).getParent());
            Compat.writeString(wiz.resolve(f.getKey()), f.getValue());
        }

        String err = Output.err(() -> assertEquals(0, run("import", "wiz")));

        checkWizPack(err);
    }

    @Test
    void importsAPackwizPackFromAUrl() throws IOException {
        packwiz().forEach((path, text) -> api.bytes("/wiz/" + path.replace(" ", "%20"), text.getBytes()));

        String err = Output.err(() -> assertEquals(0, run("import", api.base + "/wiz/pack.toml")));

        checkWizPack(err);
    }

    // --- Prism instances ---

    /**
     * A Prism instance: alpha (on Modrinth, disabled in Prism), zoom (from Prism's mod browser: a metafile with its
     * URL), a jar nobody knows, a resource pack folder, a config, options.txt and a world.
     */
    private Path prismInstance(Path at, String extraCfg) throws IOException {
        byte[] alpha = "alpha jar".getBytes();
        api.bytes("/modrinth/v2/version_files",
                String.format("{\"%s\": {\"id\": \"a2\", \"project_id\": \"AAAA\", \"version_number\": \"2.0\"}}\n", FakeServer.hash("SHA-512", alpha)).getBytes());
        Path game = at.resolve("minecraft");
        Files.createDirectories(game.resolve("mods/.index"));
        Compat.writeString(at.resolve("instance.cfg"), "[General]\nInstanceType=OneSix\nname=\"Prism Pack\"\n" + extraCfg);
        Compat.writeString(at.resolve("mmc-pack.json"), "{\"components\": [\n"
                + "  {\"uid\": \"org.lwjgl3\", \"version\": \"3.3.3\", \"dependencyOnly\": true},\n"
                + "  {\"uid\": \"net.minecraft\", \"version\": \"1.21.4\", \"important\": true},\n"
                + "  {\"uid\": \"net.fabricmc.intermediary\", \"version\": \"1.21.4\", \"dependencyOnly\": true},\n"
                + "  {\"uid\": \"net.fabricmc.fabric-loader\", \"version\": \"0.19.5\"}\n"
                + "], \"formatVersion\": 1}\n");
        Files.write(game.resolve("mods/alpha-2.0.jar.disabled"), alpha);
        Compat.writeString(game.resolve("mods/zoom-1.0.jar"), "zoom jar");
        Compat.writeString(game.resolve("mods/.index/zoom.pw.toml"), String.format("name = \"Zoom\"\n"
                + "filename = \"zoom-1.0.jar\"\n"
                + "side = \"client\"\n"
                + "\n"
                + "[download]\n"
                + "url = \"%s/files/client.jar\"\n"
                + "hash-format = \"sha1\"\n"
                + "hash = \"abc\"\n"
                + "\n"
                + "[option]\n"
                + "optional = true\n", api.base));
        Compat.writeString(game.resolve("mods/mystery.jar"), "who knows");
        Files.createDirectories(game.resolve("resourcepacks/My Folder Pack"));
        Compat.writeString(game.resolve("resourcepacks/My Folder Pack/pack.mcmeta"), "{}");
        Files.createDirectories(game.resolve("config/alpha"));
        Compat.writeString(game.resolve("config/alpha/alpha.toml"), "configured");
        Compat.writeString(game.resolve("options.txt"), "renderDistance:12");
        Files.createDirectories(game.resolve("saves/World"));
        Compat.writeString(game.resolve("saves/World/level.dat"), "a world");
        return at;
    }

    private void checkPrismPack(String err) throws IOException {
        Manifest m = Manifest.read(dir);
        assertEquals("Prism Pack", m.name());
        assertEquals(new Manifest.Game("1.21.4", "fabric", "0.19.5"), m.game());
        assertEquals(new Manifest.Content("2.0", null, null, "mod", null), m.content().get("modrinth:alpha"),
                "a disabled mod is imported like the others");
        assertEquals(new Manifest.Content(null, "client", true, "mod", api.base + "/files/client.jar"),
                m.content().get("url:zoom-1.0"), "side, optional and URL from Prism's metafile");
        assertEquals(2, m.content().size());
        assertTrue(err.contains("aren't on Modrinth and have no download URL: [mods/mystery.jar]"), err);
        assertTrue(err.contains("resourcepacks/My Folder Pack"), err);
        assertEquals("configured", Compat.readString(dir.resolve("overrides/config/alpha/alpha.toml")));
        assertEquals(false, Files.exists(dir.resolve("overrides/saves")), "the player's worlds stay theirs");
        assertEquals(listOf("modrinth:alpha"), Lock.read(dir).content().get("modrinth:beta").requiredBy());
    }

    @Test
    void importsAPrismInstanceFolder() throws IOException {
        prismInstance(dir.resolve("inst"), "");

        String err = Output.err(() -> assertEquals(0, run("import", "inst")));

        checkPrismPack(err);
        assertEquals(false, Files.exists(dir.resolve("client-overrides/options.txt")), "only with --options-txt");
    }

    @Test
    void aDependencyThatCannotBeResolvedIsLeftOut() throws IOException {
        prismInstance(dir.resolve("inst"), "");
        api.bytes(FakeApi.modrinthVersions("BBBB", "1.21.4"), "[]".getBytes()); // like Kotlin for Forge, on Fabric

        String err = Output.err(() -> assertEquals(0, run("import", "inst")));

        assertTrue(err.contains("modrinth:alpha needs modrinth:BBBB, which can't be resolved"), err);
        Map<String, Manifest.Content> content = Manifest.read(dir).content();
        assertEquals(new Manifest.Content("2.0", null, null, "mod", null, true), content.get("modrinth:alpha"),
                "forced, so that later updates accept it too");
        assertEquals(null, content.get("url:zoom-1.0").force());
        assertEquals(content.keySet(), Lock.read(dir).content().keySet());
        assertEquals(0, run("update"));
    }

    @Test
    void readsTheMetafilesPrismKeepsNextToShaders() throws IOException {
        Path shaders = prismInstance(dir.resolve("inst"), "").resolve("minecraft/shaderpacks");
        Files.createDirectories(shaders);
        Compat.writeString(shaders.resolve("Pretty 1.zip"), "shader");
        Compat.writeString(shaders.resolve("pretty.pw.toml"), "filename = 'Pretty 1.zip'\nside = 'client'\n"
                + "[download]\nurl = '" + api.base + "/files/shader.zip'\n");

        String err = Output.err(() -> assertEquals(0, run("import", "inst")));

        assertEquals(api.base + "/files/shader.zip", Manifest.read(dir).content().get("url:Pretty-1").url());
        assertTrue(!err.contains("pw.toml"), err);
    }

    @Test
    void aFailedImportLeavesNothingBehind() throws IOException {
        prismInstance(dir.resolve("inst"), "");
        api.bytes(FakeApi.modrinthVersions("AAAA", "1.21.4"), "[]".getBytes())
                .bytes("/modrinth/v2/project/AAAA/version", "[]".getBytes());

        String err = Output.err(() -> assertEquals(1, run("import", "inst")));

        assertTrue(err.contains("error: modrinth:alpha has no version 2.0"), err);
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(listOf(dir.resolve("inst")), files.collect(Collectors.toList()));
        }
    }

    @Test
    void importsAZippedPrismInstanceWithItsOptionsTxt() throws IOException {
        Path inst = prismInstance(dir.resolve("export").resolve("Prism Pack"), "");
        Files.write(dir.resolve("Prism Pack.zip"), PrismInstanceTest.zip(inst, "Prism Pack/"));
        deleteTree(dir.resolve("export"));

        String err = Output.err(() -> assertEquals(0, run("import", "Prism Pack.zip", "--options-txt")));

        checkPrismPack(err);
        assertEquals("renderDistance:12", Compat.readString(dir.resolve("client-overrides/options.txt")));
        assertTrue(Lock.read(dir).overrideFiles().containsKey("client-overrides/options.txt"));
    }

    @Test
    void importsAPrismInstanceByName(@TempDir Path prism, @TempDir Path user) throws IOException {
        String before = System.getProperty("evoker.configDir");
        System.setProperty("evoker.configDir", user.toString());
        try {
            Config.user().set("instanceDir", prism.toString());
            prismInstance(prism.resolve("some-folder"), "");
            String err = Output.err(() -> assertEquals(1, run("import", "prism:Nope")));
            assertTrue(err.contains("no Prism instance named Nope"), err);

            err = Output.err(() -> assertEquals(0, run("import", "prism:Prism Pack")));

            checkPrismPack(err);
        } finally {
            if (before == null) System.clearProperty("evoker.configDir");
            else System.setProperty("evoker.configDir", before);
        }
    }

    @Test
    void anInstanceFromAModrinthModpackSaysSoAndImportsTheInstanceWithoutAConsole() throws IOException {
        prismInstance(dir.resolve("inst"), "ManagedPack=true\nManagedPackType=modrinth\nManagedPackID=PPPP\n"
                + "ManagedPackVersionID=v12\nManagedPackName=Fancy Pack\nManagedPackVersionName=1.2.0\n");

        String out = Output.out(() -> Output.err(() -> assertEquals(0, run("import", "inst"))));

        assertTrue(out.contains("the Modrinth modpack Fancy Pack 1.2.0") && out.contains("evoker import modrinth:PPPP"), out);
        assertEquals("Prism Pack", Manifest.read(dir).name());
    }

    @Test
    void aModrinthModpackVersionsMrpack() {
        api.bytes("/modrinth/v2/version/v12",
                String.format("{\"version_number\": \"1.2.0\", \"files\": [{\"url\": \"%s/files/fancy.mrpack\"}]}\n", api.base).getBytes());
        Modrinth modrinth = new Modrinth(new Http(), api.base + "/modrinth");
        assertEquals(api.base + "/files/fancy.mrpack", modrinth.packVersionUrl("v12", "Fancy Pack"));
        EvokerException e = org.junit.jupiter.api.Assertions.assertThrows(EvokerException.class,
                () -> modrinth.packVersionUrl("v99", "Fancy Pack"));
        assertTrue(e.getMessage().contains("no version v99 of Fancy Pack"), e.getMessage());
    }

    @Test
    void anEvokerPacksInstanceAndForgeAreRefused() throws IOException {
        Path inst = prismInstance(dir.resolve("inst"), "");
        Files.createDirectories(inst.resolve(".evoker"));
        Compat.writeString(inst.resolve(".evoker/source.json"), "{\"url\": \"https://example.com/pack/\"}");
        String err = Output.err(() -> assertEquals(1, run("import", "inst")));
        assertTrue(err.contains("is the evoker pack at https://example.com/pack/"), err);

        Files.delete(inst.resolve(".evoker/source.json"));
        Compat.writeString(inst.resolve("mmc-pack.json"), "{\"components\": [{\"uid\": \"net.minecraft\", \"version\": \"1.20.1\"}, {\"uid\": \"net.minecraftforge\", \"version\": \"47.2.0\"}]}\n");
        err = Output.err(() -> assertEquals(1, run("import", "inst")));
        assertTrue(err.contains("Forge instances aren't supported"), err);
    }

    @Test
    void optionsTxtOnlyMeansSomethingForPrism() throws IOException {
        pack();
        String err = Output.err(() -> assertEquals(0, run("import", "test.mrpack", "--options-txt")));
        assertTrue(err.contains("--options-txt is for Prism instances"), err);
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> files = Files.walk(root)) {
            for (Path f : files.sorted(java.util.Comparator.reverseOrder()).collect(Collectors.toList())) Files.delete(f);
        }
    }

    @Test
    void refusesToImportIntoAnExistingPack() throws IOException {
        pack();
        Compat.writeString(dir.resolve(Manifest.FILE), "{}");

        String err = Output.err(() -> assertEquals(1, run("import", "test.mrpack")));

        assertTrue(err.contains("already exists"), err);
    }

    @Test
    void aRefThatCantBeAPathIsNotALocalFile() {
        // On Windows "prism:x", "modrinth:x" and URLs can't be paths; NUL can't be one anywhere.
        assertEquals(null, Main.localPath(dir, "bad\0ref"));
        assertEquals(null, Main.localPath(dir, "https://example.com/pack.mrpack"));
        assertEquals(false, Packwiz.is("bad\0ref", dir));
        String err = Output.err(() -> assertEquals(1, run("import", "bad\0ref")));
        assertTrue(err.contains("no Modrinth modpack"), "looked up on Modrinth, not crashed: " + err);
    }

    @Test
    void onlyAPackTomlUrlIsAPackwizUrl() {
        assertTrue(Packwiz.is("https://example.com/wiz/pack.toml", dir));
        assertEquals(false, Packwiz.is("https://example.com/pack.mrpack", dir), "a URL is never read as a path");
    }
}
