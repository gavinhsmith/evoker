package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The CLI itself: options, errors, and the offline list command. */
class MainTest {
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

    @Test
    void flagsTakeSpaceOrEqualsValues() {
        List<String> positional = new ArrayList<>();
        Map<String, String> flags = Main.flags(listOf("sodium", "--type", "mod", "--side=a=b", "--optional"), positional);

        assertEquals(listOf("sodium"), positional);
        assertEquals(mapOf("--type", "mod", "--side", "a=b", "--optional", ""), flags);
        assertEquals(1, run("upgrade", "--pinnd"));
        assertEquals(1, run("upgrade", "--pinned=yes"));
        assertEquals(1, run("add", "x", "--type"));
        assertEquals(1, run("upgrade", "--pinned", "--keep-pinned"));
    }

    @Test
    void outputJsonOnlyForListings() {
        String err = Output.err(() -> assertEquals(1, run("update", "--output=json")));
        assertTrue(err.contains("only works with list"), err);
        assertEquals(1, run("list", "--output=yaml"));
    }

    @Test
    void errorsExitWithOne() {
        assertEquals(1, run("add", "sodium")); // no evoker.json
        assertEquals(1, run("bogus"));
        assertEquals(1, run());
    }

    private void listPack() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{\n"
                + "  \"name\": \"My Pack\",\n"
                + "  \"author\": \"Gavin\",\n"
                + "  \"description\": \"A cozy pack\",\n"
                + "  \"side\": \"both\",\n"
                + "  \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\" },\n"
                + "  \"content\": {\n"
                + "    \"sodium\": \"latest\",\n"
                + "    \"lithium\": \"0.14.3\",\n"
                + "    \"distant-horizons\": { \"version\": \"latest\", \"optional\": true },\n"
                + "    \"ferrite-core\": \"latest\",\n"
                + "    \"url:terralith\": { \"url\": \"https://example.com/terralith.zip\", \"type\": \"datapack\" }\n"
                + "  }\n"
                + "}\n");
        Compat.writeString(dir.resolve(Lock.FILE), "{\n"
                + "  \"lockVersion\": 2,\n"
                + "  \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\", \"build\": \"0.19.5\" },\n"
                + "  \"content\": {\n"
                + "    \"modrinth:sodium\": { \"type\": \"mod\", \"sides\": [\"client\"], \"projectId\": \"AANobbMI\", \"version\": \"0.6.5\" },\n"
                + "    \"modrinth:lithium\": { \"type\": \"mod\", \"sides\": [\"server\"], \"projectId\": \"gvQqBUqZ\", \"version\": \"0.14.3\" },\n"
                + "    \"modrinth:distant-horizons\": { \"type\": \"mod\", \"sides\": [\"client\"], \"optional\": true,\n"
                + "                                   \"projectId\": \"uCdwusMi\", \"version\": \"2.3.0\" },\n"
                + "    \"modrinth:fabric-api\": { \"type\": \"mod\", \"sides\": [\"client\", \"server\"], \"projectId\": \"P7dR8mSH\",\n"
                + "                             \"version\": \"0.110.0\", \"requiredBy\": [\"modrinth:sodium\"] },\n"
                + "    \"url:terralith\": { \"type\": \"datapack\", \"sides\": [\"server\"], \"projectId\": \"terralith\" }\n"
                + "  }\n"
                + "}\n");
    }

    @Test
    void enterKeepsTheCurrentChoice() {
        for (String unclear : new String[] {null, "", "  ", "what"}) {
            assertTrue(Main.yes(unclear, true), unclear);
            assertFalse(Main.yes(unclear, false), unclear);
        }
        assertTrue(Main.yes(" Yes", false) && Main.yes("y", true));
        assertFalse(Main.yes("n", true) || Main.yes("No", false));
    }

    @Test
    void listPrintsTheGameAndContentGroupedByType() throws IOException {
        listPack();
        String out = Output.out(() -> assertEquals(0, run("list")));

        assertEquals("My Pack (both): fabric 1.21.4 build 0.19.5\n"
                + "by Gavin\n"
                + "A cozy pack\n"
                + "\n"
                + "mods (4)\n"
                + "  modrinth:distant-horizons  2.3.0    client  latest, optional\n"
                + "  modrinth:fabric-api        0.110.0  both    dependency of modrinth:sodium\n"
                + "  modrinth:lithium           0.14.3   server  pinned\n"
                + "  modrinth:sodium            0.6.5    client  latest\n"
                + "\n"
                + "datapacks (1)\n"
                + "  url:terralith              -        server  url\n"
                + "\n"
                + "not locked yet (1)\n"
                + "  modrinth:ferrite-core      latest   -       run evoker update\n", out.replace("\r\n", "\n"));

        String mods = Output.out(() -> assertEquals(0, run("list", "--type", "datapacks")));
        assertFalse(mods.contains("sodium"), mods);
        assertTrue(mods.contains("terralith"), mods);
    }

    @Test
    void listAsJson() throws IOException {
        listPack();
        String out = Output.out(() -> assertEquals(0, run("list", "--output", "json")));

        JsonNode json = Json.MAPPER.readTree(out);
        assertEquals(2, json.path("format").asInt());
        assertEquals("0.19.5", json.path("game").path("build").asText(""));
        assertFalse(json.path("game").path("pinned").asBoolean());
        JsonNode content = json.path("content");
        assertEquals(6, content.size());
        JsonNode fabricApi = content.get(1);
        assertEquals("modrinth:fabric-api", fabricApi.path("key").asText(""));
        assertTrue(fabricApi.path("pinned").isNull());
        assertEquals("modrinth:sodium", fabricApi.path("requiredBy").get(0).asText(""));
        assertEquals("server", fabricApi.path("sides").get(1).asText(""));
        assertTrue(content.get(0).path("optional").asBoolean());
        JsonNode ferrite = content.get(2);
        assertTrue(ferrite.path("sides").isNull(), "not locked yet");
        assertTrue(content.get(3).path("pinned").asBoolean());
    }

    @Test
    void installingOverPlainHttpWarns() {
        // .invalid never resolves, so nothing is reached
        String err = Output.err(() -> run("install", "http://pack.example.invalid/"));
        assertTrue(err.contains("http://pack.example.invalid/ isn't encrypted"), err);
        err = Output.err(() -> run("server", "install", "http://pack.example.invalid/"));
        assertTrue(err.contains("isn't encrypted"), err);
        err = Output.err(() -> run("install", "http://127.0.0.1:1/"));
        assertTrue(!err.contains("isn't encrypted"), "this computer: " + err);
    }
}
