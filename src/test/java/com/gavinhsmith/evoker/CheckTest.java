package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CheckTest {
    @TempDir
    Path dir;
    private final FakeApi api = new FakeApi();

    @AfterEach
    void stop() {
        api.close();
    }

    private String manifest(String content) {
        return "{\"format\": " + DataFixer.FORMAT + ", \"name\": \"My Pack\", \"side\": \"client\","
                + " \"game\": {\"version\": \"1.21.4\", \"loader\": \"fabric\"}, \"content\": {" + content + "}}";
    }

    private String entry(String key, String file, String more) {
        return "\"" + key + "\": {\"type\": \"mod\", \"sides\": [\"client\"], \"projectId\": \"" + file + "\", \"versionId\": \"v1\", \"version\": \"1.0\","
                + " \"url\": \"" + api.base + "/" + file + ".jar\", \"hash\": \"sha256:00\"" + more + "}";
    }

    private void lock(String... entries) throws IOException {
        Compat.writeString(dir.resolve(Lock.FILE), "{\"format\": " + DataFixer.FORMAT + ", \"game\": {\"version\": \"1.21.4\","
                + " \"loader\": \"fabric\", \"build\": \"0.19.5\"}, \"content\": {" + String.join(", ", entries) + "}}");
    }

    private static final String CONTENT = "\"sodium\": \"latest\", \"modrinth:iris\": \"1.0\"";

    @BeforeEach
    void pack() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT));
        lock(entry("modrinth:sodium", "sodium", ""), entry("modrinth:iris", "iris", ""),
                entry("modrinth:fabric-api", "api", ", \"requiredBy\": [\"modrinth:sodium\"]"));
        for (String file : listOf("sodium", "iris", "api")) api.bytes("/" + file + ".jar", new byte[] {1});
    }

    private List<String> problems(Http http) {
        List<String> texts = new ArrayList<>();
        String err = Output.err(() -> Check.run(dir, http).problems().forEach(p -> texts.add((p.error() ? "E " : "W ") + p.text())));
        assertEquals("", err, "problems are listed, not also warned about");
        return texts;
    }

    private List<String> problems() {
        return problems(null);
    }

    @Test
    void aGoodPackHasNoProblemsAndNothingChanges() throws IOException {
        String before = Compat.readString(dir.resolve(Lock.FILE));
        String out = Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "check")));
        assertEquals("My Pack (client): fabric 1.21.4, 3 entries\n\nno problems found (downloads weren't checked; --online does)",
                out.trim().replace("\r\n", "\n"));
        assertEquals(0, api.hits.get(), "offline");
        out = Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "check", "--online")));
        assertTrue(out.trim().endsWith("no problems found"), out);
        assertEquals(3, api.heads.get());
        assertEquals(3, api.hits.get());
        assertEquals(before, Compat.readString(dir.resolve(Lock.FILE)));
    }

    @Test
    void misspelledKeysAreErrorsWithAGuess() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT.replace("\"1.0\"", "{\"version\": \"1.0\", \"optinal\": true}"))
                .replace("\"side\"", "\"auhtor\": \"Me\", \"zzz\": 1, \"side\""));
        assertEquals(listOf("E evoker.json: \"auhtor\" isn't a key evoker knows, so it does nothing; did you mean \"author\"?",
                "E evoker.json: \"zzz\" isn't a key evoker knows, so it does nothing",
                "E evoker.json: modrinth:iris: \"optinal\" isn't a key evoker knows, so it does nothing; did you mean \"optional\"?"), problems());
        assertTrue(Check.close("sdie", "side") && Check.close("Side", "side") && Check.close("excludes", "exclude"));
        assertFalse(Check.close("url", "side") || Check.close("args", "game"));
    }

    @Test
    void everyBadEntryIsReported() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), manifest("\"sodium\": {\"side\": \"clint\"}, \"iris\": 5, \"modrinth:sodium\": \"1.0\","
                + " \"url:a\": {\"url\": \"https://example.com/a.jar\", \"type\": \"mod\"}, \"curseforge:jei\": \"latest\","
                + " \"lithium\": {\"version\": \"latest\", \"optional\": \"true\"}"));
        assertEquals(listOf("E evoker.json: modrinth:sodium: side must be client, server or both, not clint",
                "E evoker.json: modrinth:iris: must be a version, like \"latest\", or an object",
                "E evoker.json: modrinth:sodium: is there twice, with and without \"modrinth:\"; only the last one counts",
                "E evoker.json: url:a: needs a \"side\" (client, server or both)",
                "E evoker.json: curseforge:jei: unknown source \"curseforge\"; one of modrinth, hangar, url (evoker add curseforge:jei says how to add it)",
                "E evoker.json: modrinth:lithium: \"optional\" must be true or false, without quotes"), problems());
    }

    @Test
    void brokenFilesAreProblemsToo() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), "{\"name\": ");
        Files.delete(dir.resolve(Lock.FILE));
        List<String> problems = problems();
        assertEquals(2, problems.size(), problems.toString());
        assertTrue(problems.get(0).startsWith("E evoker.json: invalid JSON: "), problems.get(0));
        assertEquals("E evoker.lock: is missing; run evoker lock", problems.get(1));

        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT).replace("fabric", "forge"));
        problems = problems();
        assertTrue(problems.get(0).startsWith("E evoker.json: ") && problems.get(0).contains("unknown loader forge"), problems.get(0));

        Compat.writeString(dir.resolve(Manifest.FILE), manifest("\"a\": \"1\", \"a\": \"2\""));
        assertTrue(problems().get(0).endsWith("; only the last one counts"), problems().get(0));

        Compat.writeString(dir.resolve(Manifest.FILE), "{\"format\": 999}");
        assertTrue(problems().get(0).startsWith("E evoker.json: was written by a newer evoker"), problems().get(0));

        Files.delete(dir.resolve(Manifest.FILE));
        assertTrue(Output.err(() -> assertEquals(1, Main.run(dir, api.apis(), "check"))).contains("no evoker.json"));
    }

    @Test
    void theLockHasToMatch() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), manifest("\"iris\": \"2.0\", \"lithium\": \"latest\""));
        assertEquals(listOf("E evoker.lock: modrinth:iris: changed in evoker.json since it was locked; run evoker lock",
                "E evoker.lock: modrinth:lithium: isn't locked yet; run evoker lock",
                "E evoker.lock: modrinth:fabric-api: is still locked, but nothing in evoker.json needs it; run evoker lock",
                "E evoker.lock: modrinth:sodium: is still locked, but nothing in evoker.json needs it; run evoker lock"), problems());

        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT).replace("1.21.4", "1.21.5"));
        assertEquals(listOf("E evoker.lock: is out of date: it is for fabric 1.21.4 build 0.19.5, not fabric 1.21.5; run evoker lock"), problems());
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT).replace("\"client\"", "\"both\""));
        assertEquals("E evoker.lock: is out of date: it has no server, and this is a both pack; run evoker lock", problems().get(0));

        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT).replace("\"latest\"", "{\"version\": \"latest\", \"side\": \"server\"}"));
        assertTrue(problems().contains("E evoker.json: modrinth:sodium: runs only on the server, and this is a client pack"), problems().toString());
    }

    @Test
    void theOverrideFoldersHaveToMatch() throws IOException {
        Files.createDirectories(dir.resolve("overrides/.evoker"));
        for (int i = 0; i < 4; i++) Compat.writeString(dir.resolve("overrides/" + i + ".toml"), "x");
        Compat.writeString(dir.resolve("overrides/.evoker/config.json"), "{}");
        assertEquals(listOf("W overrides/.evoker/config.json: isn't installed: a pack can't change .evoker/config.json",
                "E evoker.lock: 5 new override files, not locked yet: overrides/.evoker/config.json, overrides/0.toml and 3 more; run evoker lock"),
                problems());
        Files.delete(dir.resolve("overrides/.evoker/config.json"));
        Lock lock = Lock.read(dir);
        new Lock(lock.game(), lock.server(), lock.content(), Overrides.scan(dir)).write(dir);
        assertEquals(listOf(), problems());
        Compat.writeString(dir.resolve("overrides/0.toml"), "y");
        Files.delete(dir.resolve("overrides/1.toml"));
        assertEquals(listOf("E evoker.lock: 1 changed override file, not as locked: overrides/0.toml; run evoker lock",
                "E evoker.lock: 1 missing override file, still locked: overrides/1.toml; run evoker lock"), problems());
    }

    @Test
    void anOlderFormatAndPlainHttpAreWarnings() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT).replace("\"format\": " + DataFixer.FORMAT, "\"format\": 3"));
        lock(entry("modrinth:sodium", "sodium", ""), entry("modrinth:iris", "iris", "").replace(api.base, "http://example.com"));
        assertEquals(listOf("W evoker.lock: modrinth:iris: downloads over plain http, which isn't encrypted",
                "W evoker.json: from an older evoker; run evoker migrate to update the format"), problems());
        Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "check"), "warnings don't fail"));
    }

    @Test
    void onlineFindsWhatIsGone() throws IOException {
        lock(entry("modrinth:sodium", "sodium", ""), entry("modrinth:iris", "gone", ""),
                entry("modrinth:fabric-api", "api", ", \"requiredBy\": [\"modrinth:sodium\"]").replace(api.base, "http://127.0.0.1:1"));
        assertEquals(listOf(), problems());
        assertEquals(listOf("E modrinth:iris: its download " + api.base + "/gone.jar returned HTTP 404",
                "E can't reach 127.0.0.1, for modrinth:fabric-api"), problems(new Http()));
        api.limited.set(100);
        assertTrue(problems(new Http()).contains("W 127.0.0.1 is limiting requests, so these weren't checked: modrinth:iris, modrinth:sodium"),
                problems(new Http()).toString());
    }

    @Test
    void zipAndExportWarnAboutErrorsAndGoOn() throws IOException {
        String good = Output.err(() -> Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "zip", "good.zip"))));
        assertEquals("", good);
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT.replace("\"1.0\"", "{\"version\": \"1.0\", \"optinal\": true}")));
        for (String[] command : new String[][] {{"zip", "a.zip"}, {"export", "packwiz", "pw"}}) {
            String err = Output.err(() -> Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), command))));
            assertTrue(err.contains("warning: evoker.json: modrinth:iris: \"optinal\" isn't a key evoker knows"), err);
        }
        assertTrue(Files.exists(dir.resolve("a.zip")) && Files.exists(dir.resolve("pw/pack.toml")));

        StringBuilder many = new StringBuilder(CONTENT);
        for (int i = 0; i < 9; i++) many.append(", \"mod").append(i).append("\": \"latest\"");
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(many.toString()));
        String err = Output.err(() -> Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "zip", "b.zip"))));
        assertEquals(6, err.trim().split("\n").length, err);
        assertTrue(err.trim().endsWith("4 more like these; evoker check lists them all"), err);
    }

    /** Serves the pack in dir at /pack/, as it is now. */
    private void publish() throws IOException {
        try (java.util.stream.Stream<Path> files = Files.walk(dir)) {
            for (Path file : (Iterable<Path>) files.filter(Files::isRegularFile)::iterator) {
                api.bytes("/pack/" + dir.relativize(file).toString().replace('\\', '/').replace(" ", "%20"), Files.readAllBytes(file));
            }
        }
    }

    /** What evoker check url says in dir: its exit code, and the problems. */
    private List<String> published(String url, int exit) {
        List<String> lines = new ArrayList<>();
        String err = Output.err(() -> {
            String out = Output.out(() -> assertEquals(exit, Main.run(dir, api.apis(), "check", url)));
            for (String line : out.trim().split("\\R")) lines.add(line);
        });
        assertEquals("", err);
        assertEquals("My Pack (client): fabric 1.21.4, " + lines.get(0).replaceFirst(".*1.21.4, ", ""), lines.get(0));
        assertTrue(lines.get(1).startsWith("published at "), lines.get(1));
        return lines.subList(3, lines.size());
    }

    private static final String FINE = "no problems found (downloads weren't checked; --online does)";

    @Test
    void aPublishedPackIsCheckedAndComparedWithTheFolder() throws IOException {
        Files.createDirectories(dir.resolve("overrides/a b"));
        Compat.writeString(dir.resolve("overrides/a b/c.toml"), "1");
        Compat.writeString(dir.resolve("README.md"), "# Hi\n");
        Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "lock")));
        publish();
        assertEquals(listOf(FINE), published(api.base + "/pack/", 0));
        assertEquals(0, api.heads.get());

        // Changed here, and not published.
        Compat.writeString(dir.resolve("README.md"), "# Hello\n");
        Files.write(dir.resolve("icon.png"), new byte[] {1});
        Compat.writeString(dir.resolve("overrides/a b/c.toml"), "2");
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT + ", \"lithium\": \"latest\""));
        Files.write(dir.resolve(Lock.FILE), Compat.readString(dir.resolve(Lock.FILE)).replace("\"versionId\": \"v1\",\n      \"version\": \"1.0\"",
                "\"versionId\": \"v2\",\n      \"version\": \"2.0\"").getBytes());
        List<String> problems = published(api.base + "/pack/", 0);
        assertEquals("warning  evoker.json: isn't the same as in this folder", problems.get(0));
        assertTrue(problems.get(1).startsWith("warning  evoker.lock: isn't the same as in this folder, which has ")
                && problems.get(1).contains("modrinth:fabric-api: 1.0 -> 2.0"), problems.get(1));
        assertEquals(listOf("warning  1 override file isn't the same as in this folder: overrides/a b/c.toml",
                "warning  icon.png: isn't published, but is in this folder", "warning  README.md: isn't the same as in this folder"),
                problems.subList(2, 5));

        // Another pack here.
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT).replace("My Pack", "Other"));
        assertEquals(listOf(FINE, "not compared with this folder, which has another pack: Other"), published(api.base + "/pack/evoker.json", 0));
    }

    @Test
    void whatWasForgottenWhenPublishingIsAnError() throws IOException {
        Files.createDirectories(dir.resolve("overrides"));
        for (String name : listOf("a", "b")) Compat.writeString(dir.resolve("overrides/" + name), "1\n");
        Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "lock")));
        api.bytes("/pack/evoker.json", Files.readAllBytes(dir.resolve(Manifest.FILE)));
        assertEquals("error    evoker.lock: isn't published, so nobody can install the pack", published(api.base + "/pack/", 1).get(0));

        api.bytes("/pack/evoker.lock", Files.readAllBytes(dir.resolve(Lock.FILE))).bytes("/pack/overrides/a", "1\r\n".getBytes());
        List<String> problems = published(api.base + "/pack/", 1);
        assertEquals("error    evoker.lock: 1 changed override file, not as locked (does Git change their line endings?): overrides/a;"
                + " run evoker lock and publish it again", problems.get(0));
        assertEquals("error    evoker.lock: 1 override file can't be downloaded: overrides/b (" + api.base
                + "/pack/overrides/b returned HTTP 404)", problems.get(1));

        String err = Output.err(() -> assertEquals(1, Main.run(dir, api.apis(), "check", api.base + "/nowhere/")));
        assertTrue(err.contains("no evoker.json at"), err);
    }

    @Test
    void aZipOrAnotherFolderIsCheckedToo() throws IOException {
        Files.createDirectories(dir.resolve("overrides"));
        Compat.writeString(dir.resolve("overrides/a"), "1");
        Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "zip", "out/p.zip")));
        api.bytes("/p.zip", Files.readAllBytes(dir.resolve("out/p.zip")));
        assertEquals(listOf(FINE), published(api.base + "/p.zip", 0));
        assertEquals(listOf(FINE), published("out/p.zip", 0));
        assertEquals(listOf(FINE), published(".", 0));
        Files.delete(dir.resolve("overrides/a"));
        assertEquals("warning  1 override file isn't the same as in this folder: overrides/a", published(api.base + "/p.zip", 0).get(0));
        String out = Output.out(() -> assertEquals(0, Main.run(dir, api.apis(), "check", api.base + "/p.zip", "--online", "--output=json")));
        assertEquals(api.base + "/p.zip", Json.MAPPER.readTree(out).path("pack").asText());
        assertEquals(3, api.heads.get(), "--online asks for the downloads of a published pack too");
    }

    @Test
    void asJson() throws IOException {
        Compat.writeString(dir.resolve(Manifest.FILE), manifest(CONTENT + ", \"lithium\": \"latest\""));
        String out = Output.out(() -> assertEquals(1, Main.run(dir, api.apis(), "check", "--output=json")));
        JsonNode json = Json.MAPPER.readTree(out);
        assertEquals(1, json.path("format").asInt());
        assertFalse(json.path("online").asBoolean(true));
        assertEquals(1, json.path("problems").size());
        JsonNode problem = json.path("problems").get(0);
        assertEquals("error evoker.lock modrinth:lithium", problem.path("level").asText() + " " + problem.path("file").asText()
                + " " + problem.path("key").asText());
        assertTrue(problem.path("message").asText().startsWith("isn't locked yet"));
        assertEquals(4, problem.size());
        assertTrue(json.path("pack").isNull() && json.has("pack"));
    }
}
