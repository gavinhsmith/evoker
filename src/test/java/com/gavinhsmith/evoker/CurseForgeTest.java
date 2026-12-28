package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CurseForgeTest {
    static final String SODIUM = "https://www.curseforge.com/minecraft/mc-mods/sodium/files/";

    @TempDir
    Path dir;

    final FakeApi api = new FakeApi();
    final CurseForge curseforge = new CurseForge(new Http(), api.apis().cfwidget());

    @AfterEach
    void close() {
        api.close();
    }

    private static Manifest.Game game(String version, String loader) {
        return new Manifest.Game(version, loader, null);
    }

    private String error(String ref, String type, Manifest.Game game) {
        return assertThrows(EvokerException.class, () -> curseforge.find(ref, type, game)).getMessage();
    }

    /** A project of one file, at path. */
    private void project(String path, String type, String slug, String tags) {
        api.bytes("/cfwidget/" + path, ("{\"title\": \"Thing\", \"game\": \"minecraft\", \"type\": \"" + type + "\","
                + "\"urls\": {\"project\": \"https://www.curseforge.com/minecraft/x/" + slug + "\"},"
                + "\"files\": [{\"name\": \"thing.zip\", \"type\": \"release\", \"uploaded_at\": \"2025-01-01T00:00:00Z\","
                + "\"url\": \"https://www.curseforge.com/f\", \"versions\": [" + tags + "]}]}").getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void newestReleaseForTheLoader() {
        api.json("/cfwidget/minecraft/mc-mods/sodium", "cfwidget-sodium.json").json("/cfwidget/394468", "cfwidget-sodium.json");
        CurseForge.Found fabric = new CurseForge.Found("Sodium", "sodium", "mod", listOf("client"),
                "sodium-fabric-0.6.13+mc1.21.4.jar", "release", "2025-04-04", SODIUM + "6382661");

        assertEquals(fabric, curseforge.find("sodium", null, game("1.21.4", "fabric")));
        assertEquals(fabric, curseforge.find("394468", null, game("1.21.4", "quilt")));
        assertEquals(SODIUM + "6382663", curseforge.find("Sodium", "mod", game("1.21.4", "neoforge")).page());
        assertTrue(error("sodium", null, game("1.20.1", "fabric")).contains("no file for fabric 1.20.1"));
        assertTrue(error("394468", null, game("1.21.4", "paper")).contains("no file for paper"), "a mod on a plugin server");
    }

    @Test
    void otherKindsOfProjects() {
        project("minecraft/texture-packs/thing", "Resource Packs", "thing", "\"1.21.4\"");
        project("minecraft/bukkit-plugins/plug", "Bukkit Plugins", "plug", "\"1.21.4\"");
        project("minecraft/mc-mods/any", "Mods", "any", "\"1.21.4\", \"Fabric\"");
        project("7", "Modpacks", "pack", "\"1.21.4\"");

        assertEquals("resourcepack", curseforge.find("thing", null, game("1.21.4", "fabric")).type());
        assertEquals(listOf("server"), curseforge.find("plug", null, game("1.21.4", "paper")).sides());
        assertNull(curseforge.find("any", null, game("1.21.4", "fabric")).sides(), "no Client or Server tag");
        assertTrue(error("thing", "mod", game("1.21.4", "fabric")).contains("no CurseForge project"));
        assertTrue(error("7", null, game("1.21.4", "fabric")).contains("not something a pack can have"));
        assertTrue(error("sodium@0.6.13", null, game("1.21.4", "fabric")).contains("without a version"));
    }

    @Test
    void addSaysWhatToDoAndChangesNothing() throws IOException {
        String manifest = "{\"name\": \"P\", \"side\": \"both\", \"game\": {\"version\": \"1.21.4\", \"loader\": \"fabric\"}, \"content\": {}}";
        Compat.writeString(dir.resolve(Manifest.FILE), manifest);
        api.json("/cfwidget/minecraft/mc-mods/sodium", "cfwidget-sodium.json");

        String out = Output.out(() -> assertEquals(1, Main.run(dir, api.apis(), "add", "curseforge:sodium")));
        assertTrue(out.contains(SODIUM + "6382661"), out);
        assertTrue(out.contains("evoker add url:sodium <url> --type mod --side client"), out);
        assertFalse(out.contains("Modrinth"), out);
        assertEquals(manifest, Compat.readString(dir.resolve(Manifest.FILE)));
        assertFalse(java.nio.file.Files.exists(dir.resolve(Lock.FILE)));

        api.json("/modrinth/v2/project/sodium", "modrinth-project-alpha.json")
                .json(FakeApi.modrinthVersions("AAAA", "1.21.4"), "modrinth-versions-alpha.json", "sha512", "ab");
        out = Output.out(() -> assertEquals(1, Main.run(dir, api.apis(), "add", "curseforge:sodium")));
        assertTrue(out.contains("  evoker add modrinth:sodium"), out);

        String err = Output.err(() -> assertEquals(1, Main.run(dir, api.apis(), "add", "lithium", "curseforge:sodium")));
        assertTrue(err.contains("one at a time"), err);
    }
}
