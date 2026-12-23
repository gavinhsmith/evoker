package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ManifestTest {
    @Test
    void excludeIsAListOfEntries() {
        assertEquals(java.util.Collections.singletonList("modrinth:lib"), new Manifest.Content("latest", null, null, null, null,
                null, null, java.util.Arrays.asList("lib", "modrinth:lib")).exclude());
        for (String bad : java.util.Arrays.asList("\"lib\"", "[\"\"]")) {
            EvokerException e = org.junit.jupiter.api.Assertions.assertThrows(EvokerException.class, () -> Manifest.of(
                    Json.MAPPER.readTree("{\"format\": " + DataFixer.FORMAT + ", \"name\": \"x\", \"side\": \"both\", \"game\":"
                            + " {\"version\": \"1.21.4\", \"loader\": \"fabric\"}, \"content\": {\"a\": {\"version\": \"latest\","
                            + " \"exclude\": " + bad + "}}}"), "evoker.json"));
            assertTrue(e.getMessage().contains("must be a list"), e.getMessage());
        }
    }

    @TempDir
    Path dir;

    @Test
    void readsEveryField() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{\n"
                + "  \"name\": \"My Pack\",\n"
                + "  \"side\": \"both\",\n"
                + "  \"game\": { \"version\": \"1.21.1\", \"loader\": \"Fabric\", \"build\": \"0.16.5\" },\n"
                + "  \"content\": {\n"
                + "    \"sodium\": \"latest\",\n"
                + "    \"modrinth:distant-horizons\": { \"version\": \"latest\", \"optional\": true },\n"
                + "    \"hangar:ViaVersion\": { \"version\": \"5.0.3\", \"side\": \"server\" },\n"
                + "    \"url:geyser\": { \"url\": \"https://example.com/Geyser.jar\", \"type\": \"plugin\" }\n"
                + "  }\n"
                + "}\n");
        Manifest m = Manifest.read(dir);

        assertEquals("My Pack", m.name());
        assertEquals(listOf("client", "server"), m.sides());
        assertEquals(new Manifest.Game("1.21.1", "fabric", "0.16.5"), m.game());
        assertEquals(listOf("modrinth:sodium", "modrinth:distant-horizons", "hangar:ViaVersion", "url:geyser"),
                Compat.copyOf(m.content().keySet()));
        assertEquals(Manifest.Content.of("latest"), m.content().get("modrinth:sodium"));
        assertTrue(m.content().get("modrinth:distant-horizons").isOptional());
        assertEquals(new Manifest.Content("5.0.3", "server", null, null, null), m.content().get("hangar:ViaVersion"));
        assertEquals(new Manifest.Content(null, null, null, "plugin", "https://example.com/Geyser.jar"),
                m.content().get("url:geyser"));
    }

    @Test
    void roundTripsWithTheShortFormForPlainVersions() throws IOException {
        Map<String, Manifest.Content> content = new LinkedHashMap<>();
        content.put("modrinth:sodium", Manifest.Content.of("latest"));
        content.put("modrinth:iris", new Manifest.Content("1.8.0", "client", true, null, null));
        content.put("url:x", new Manifest.Content(null, "server", false, "datapack", "https://example.com/x.zip"));
        content.put("modrinth:grouped", new Manifest.Content("latest", null, null, null, null, null, " Extra Visuals ", null));
        content.put("modrinth:excluding", new Manifest.Content("latest", null, null, null, null, null, null, listOf("lib", "modrinth:lib")));
        content.put("hangar:forced", new Manifest.Content("latest", null, null, null, null, true));
        Manifest m = new Manifest("Pack", "server", new Manifest.Game("1.21.4", "paper", null), content);
        m.write(dir);

        assertEquals(m, Manifest.read(dir));
        String json = Compat.readString(dir.resolve(Manifest.FILE));
        assertTrue(json.contains("\"modrinth:sodium\": \"latest\""), json);
        assertTrue(json.contains("\"build\": \"latest\""), json);
        assertTrue(!json.contains("\"optional\": false"), json);
        assertTrue(json.contains("\"force\": true"), json);
    }

    @Test
    void pins() {
        assertTrue(Manifest.Content.of("1.0").pinned());
        assertTrue(!Manifest.Content.of("latest").pinned());
        assertTrue(!new Manifest.Content(null, null, null, "mod", "https://x").pinned());
    }

    @Test
    void sides() {
        assertEquals(listOf("server"), Manifest.sides(listOf("client", "server"), listOf("server")));
        assertEquals(listOf("client", "server"), Manifest.sides(listOf("server", "client"), listOf("client", "server")));
        assertEquals(listOf("server"), Manifest.defaultSides("plugin"));
        assertEquals(listOf("client"), Manifest.defaultSides("shaderpack"));
        assertEquals(null, Manifest.defaultSides("mod"));
    }

    @Test
    void missingFileSuggestsCreate() {
        EvokerException e = assertThrows(EvokerException.class, () -> Manifest.read(dir));
        assertTrue(e.getMessage().contains("evoker create"), e.getMessage());
    }

    @Test
    void clearErrors() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{ \"name\": \"x\", \"side\": \"both\" }");
        assertTrue(assertThrows(EvokerException.class, () -> Manifest.read(dir)).getMessage().contains("\"game\""));

        Compat.writeString(dir.resolve(Manifest.FILE), "{ \"name\": \"x\", \"side\": \"everywhere\", \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\" } }\n");
        assertTrue(assertThrows(EvokerException.class, () -> Manifest.read(dir)).getMessage().contains("client, server or both"));

        Compat.writeString(dir.resolve(Manifest.FILE), "{ \"name\": \"x\", \"side\": \"both\", \"game\": { \"version\": \"1.21.4\", \"loader\": \"forge\" } }\n");
        assertTrue(assertThrows(EvokerException.class, () -> Manifest.read(dir)).getMessage().contains("unknown loader"));
    }
}
