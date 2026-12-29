package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** schema/evoker-FORMAT.json, for editors, says about an evoker.json what evoker does. */
class SchemaTest {
    private static final Path FILE = Paths.get("schema", "evoker-" + DataFixer.FORMAT + ".json");

    @TempDir
    Path dir;

    private static Schema schema() throws IOException {
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_7).getSchema(Json.MAPPER.readTree(FILE.toFile()));
    }

    private static void valid(JsonNode json) throws IOException {
        assertEquals(listOf(), schema().validate(json), json.toString());
    }

    /** A small pack whose key (of the pack, or "game.build" of its game) is set to value, in JSON. */
    private static JsonNode pack(String key, String value) throws IOException {
        ObjectNode pack = (ObjectNode) Json.MAPPER.readTree("{\"name\": \"x\", \"side\": \"both\","
                + " \"game\": {\"version\": \"1.21.4\", \"loader\": \"fabric\"}, \"content\": {}}");
        String[] path = key.split("\\.", 2);
        ObjectNode in = path.length == 1 ? pack : (ObjectNode) pack.get(path[0]);
        in.set(path[path.length - 1], Json.MAPPER.readTree(value));
        return pack;
    }

    @Test
    void acceptsEverythingEvokerWrites() throws IOException {
        Map<String, Manifest.Content> content = new LinkedHashMap<>();
        content.put("modrinth:sodium", Manifest.Content.of("latest"));
        for (String side : Manifest.SIDES) {
            for (String type : Manifest.TYPES) {
                content.put("hangar:" + side + type, new Manifest.Content("1.0", side, true, type, null, true, "Group", listOf("lib")));
                content.put("url:" + side + type, new Manifest.Content(null, side, true, type, "https://example.com/a.jar", null, "Group", null));
            }
        }
        content.put("url:plugin", new Manifest.Content(null, null, null, "plugin", "http://example.com/a.jar"));
        Jvm.Options options = new Jvm.Options("6g", listOf("-XX:+UseZGC", "-Dname=a b"));
        for (String side : Manifest.SIDES) {
            for (String loader : Manifest.LOADERS) {
                new Manifest("My Pack", "Me", "A **pack**.", side, new Manifest.Game("1.21.4", loader, null),
                        new Jvm(options, options), content).write(dir);
                JsonNode json = Json.MAPPER.readTree(dir.resolve(Manifest.FILE).toFile());
                valid(json);
                assertEquals("$schema", json.fieldNames().next());
                assertEquals(json.path("$schema").asText(), Json.MAPPER.readTree(FILE.toFile()).path("$id").asText());
                assertTrue(json.path("$schema").asText().endsWith("/release/schema/" + FILE.getFileName()), json.toString());
            }
        }
        new Manifest("Bare", "client", new Manifest.Game("1.21.4", "vanilla", null), null).write(dir);
        valid(Json.MAPPER.readTree(dir.resolve(Manifest.FILE).toFile()));
    }

    @Test
    void acceptsTheWikisExamples() throws IOException {
        Matcher examples = Pattern.compile("```json\n(\\{.*?\n})\n```", Pattern.DOTALL)
                .matcher(Compat.readString(Paths.get("wiki", "evoker-json.md")).replace("\r\n", "\n"));
        assertTrue(examples.find());
        do valid(Json.MAPPER.readTree(examples.group(1))); while (examples.find());
    }

    @Test
    void checkKnowsTheSameKeys() throws IOException {
        JsonNode schema = Json.MAPPER.readTree(FILE.toFile()), top = schema.path("properties"), parts = schema.path("definitions");
        assertEquals(new java.util.TreeSet<>(Check.PACK), keys(top));
        assertEquals(new java.util.TreeSet<>(Check.GAME), keys(top.path("game").path("properties")));
        assertEquals(new java.util.TreeSet<>(Check.JVM), keys(top.path("jvm").path("properties")));
        assertEquals(new java.util.TreeSet<>(Check.JVM_SIDE), keys(parts.path("jvm").path("properties")));
        assertEquals(new java.util.TreeSet<>(Check.ENTRY), keys(parts.path("entry").path("properties")));
        assertEquals(new java.util.TreeSet<>(Check.URL_ENTRY), keys(parts.path("urlEntry").path("properties")));
    }

    private static java.util.Set<String> keys(JsonNode json) {
        java.util.Set<String> keys = new java.util.TreeSet<>();
        json.fieldNames().forEachRemaining(keys::add);
        return keys;
    }

    @Test
    void refusesMistakes() throws IOException {
        valid(pack("content.sodium", "\"latest\""));
        String[][] mistakes = {
                {"nmae", "\"x\""}, {"name", "\" \""}, {"format", "3"}, {"side", "\"clint\""},
                {"game.loader", "\"forge\""}, {"game.build", "5"}, {"game", "{\"version\": \"1.21.4\"}"},
                {"jvm", "{\"client\": {\"memory\": \"6 GB\"}}"}, {"jvm", "{\"client\": {\"args\": [\"-Xmx6G\"]}}"},
                {"jvm", "{\"client\": {\"args\": \"-XX:+UseZGC\"}}"},
                {"content.curseforge:jei", "\"latest\""}, {"content.sodium", "5"}, {"content.sodium", "{\"optional\": true}"},
                {"content.sodium", "{\"version\": \"latest\", \"optinal\": true}"},
                {"content.sodium", "{\"version\": \"latest\", \"exclude\": \"lib\"}"},
                {"content.sodium", "{\"version\": \"latest\", \"group\": \"\"}"},
                {"content.url:a", "\"latest\""}, {"content.url:a", "{\"url\": \"https://example.com/a.jar\"}"},
                {"content.url:a", "{\"url\": \"https://example.com/a.jar\", \"type\": \"mod\"}"},
                {"content.url:a", "{\"url\": \"a.jar\", \"type\": \"plugin\"}"},
        };
        for (String[] m : mistakes) {
            assertFalse(schema().validate(pack(m[0], m[1])).isEmpty(), "accepted " + m[0] + ": " + m[1]);
            if (m[0].equals("format") || m[1].equals("5")) continue; // the older format is a warning, and evoker reads 5 as "5"
            Json.write(dir.resolve(Manifest.FILE), pack(m[0], m[1]));
            assertTrue(Check.run(dir, null).problems().stream().anyMatch(p -> p.error() && p.text().startsWith(Manifest.FILE)),
                    "evoker check accepted " + m[0] + ": " + m[1]);
        }
    }

    @Test
    void onlyEvokerJsonNamesASchema() throws IOException {
        JsonNode old = Json.MAPPER.readTree("{\"$schema\": \"https://example.com/old.json\", \"format\": 3}");
        assertEquals(DataFixer.SCHEMA, DataFixer.fix(Manifest.FILE, old).path("$schema").asText(), "the format's own");
        assertFalse(DataFixer.stamped(new Lock(null, null, null, null)).has("$schema"));
    }
}
