package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChangelogTest {
    @TempDir
    Path temp;
    private Path dir;
    private Path old;
    private final FakeApi api = new FakeApi();

    @AfterEach
    void stop() {
        api.close();
    }

    private static String entry(String source, String slug, String type, String version, String more) {
        return "\"" + source + ":" + slug + "\": {\"type\": \"" + type + "\", \"sides\": [\"client\"], \"projectId\": \"" + slug.toUpperCase()
                + "\", \"versionId\": \"" + version + "\", \"version\": \"" + version.substring(1) + "\", \"url\": \"https://x.y/" + slug
                + ".jar\", \"hash\": \"sha256:00\"" + more + "}";
    }

    private static String mod(String slug, String version) {
        return entry("modrinth", slug, "mod", version, "");
    }

    private static final String LIBRARY = ", \"requiredBy\": [\"modrinth:alpha\"]";

    private void write(Path pack, String loader, String gameVersion, String content, String... entries) throws IOException {
        Files.createDirectories(pack);
        Compat.writeString(pack.resolve(Manifest.FILE), "{\"format\": " + DataFixer.FORMAT + ", \"name\": \"My Pack\", \"side\": \"client\","
                + " \"game\": {\"version\": \"" + gameVersion + "\", \"loader\": \"" + loader + "\"}, \"content\": {" + content + "}}");
        Compat.writeString(pack.resolve(Lock.FILE), "{\"format\": " + DataFixer.FORMAT + ", \"game\": {\"version\": \"" + gameVersion + "\","
                + " \"loader\": \"" + loader + "\", \"build\": \"1\"}, \"content\": {" + String.join(", ", entries) + "}}");
    }

    private void versions(String slug, String gameVersions, String... idTypeText) {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < idTypeText.length; i += 3) { // oldest first: evoker sorts them by date
            json.append(i == 0 ? "" : ",").append("{\"id\": \"").append(idTypeText[i]).append("\", \"version_number\": \"")
                    .append(idTypeText[i].substring(1)).append("\", \"version_type\": \"").append(idTypeText[i + 1])
                    .append("\", \"date_published\": \"2026-01-0").append(i / 3 + 1).append("\", \"changelog\": \"").append(idTypeText[i + 2]).append("\"}");
        }
        api.bytes("/modrinth/v2/project/" + slug.toUpperCase() + "/version?include_changelog=true&loaders=" + Http.enc("[\"fabric\"]")
                + "&game_versions=" + Http.enc(gameVersions), json.append("]").toString().getBytes());
    }

    private void names(String... slugs) {
        String ids = java.util.Arrays.stream(slugs).map(s -> "\"" + s + "\"").collect(Collectors.joining(",", "[", "]"));
        String json = java.util.Arrays.stream(slugs).map(s -> "{\"id\": \"" + s.toUpperCase() + "\", \"slug\": \"" + s + "\", \"title\": \"The "
                + s + "\", \"description\": \"What " + s + " does.\"}").collect(Collectors.joining(",", "[", "]"));
        api.bytes("/modrinth/v2/projects?ids=" + Http.enc(ids), json.getBytes());
    }

    @BeforeEach
    void packs() throws IOException {
        dir = temp.resolve("new");
        old = temp.resolve("old");
        write(old, "fabric", "1.21.4", "\"alpha\": \"latest\", \"beta\": \"latest\", \"gone\": \"latest\", \"same\": \"latest\"",
                mod("alpha", "v1.0"), mod("beta", "v1.0"), mod("gone", "v1.0"), mod("same", "v1.0"), entry("modrinth", "lib", "mod", "v1.0", LIBRARY));
        write(dir, "fabric", "1.21.4", "\"alpha\": \"latest\", \"beta\": \"latest\", \"fresh\": \"latest\", \"same\": \"latest\"",
                mod("alpha", "v1.3"), mod("beta", "v2.0"), mod("fresh", "v1.0"), mod("same", "v1.0"), entry("modrinth", "lib", "mod", "v2.0", LIBRARY));
        versions("alpha", "[\"1.21.4\"]", "v1.0", "release", "- Old", "v1.1", "release", "# Fixes\\n- One\\n- Two", "v1.2", "beta", "- A beta",
                "v1.3", "release", "- Three\\n\\n**Full Changelog**: https://x.y/z");
        versions("beta", "[\"1.21.4\"]", "v1.0", "release", "- Old", "v2.0", "release", "[Read it](https://x.y)");
        names("alpha", "beta", "fresh", "gone");
    }

    private String run(int exit, String... args) {
        String[] out = new String[1];
        String err = Output.err(() -> out[0] = Output.out(() -> assertEquals(exit, Main.run(dir, api.apis(), args))));
        return (out[0] + err).replace("\r\n", "\n").trim();
    }

    @Test
    void everythingSinceThePublishedPack() {
        assertEquals("Since the published pack: 1 added, 2 updated, 1 removed, 1 dependency changed\n"
                + "\n+ The fresh 1.0\n    What fresh does.\n"
                + "\n~ The alpha 1.0 -> 1.3\n    1.3  Three\n    1.1  One\n         Two\n"
                + "\n~ The beta 1.0 -> 2.0\n    no text: https://modrinth.com/project/beta/changelog\n"
                + "\n- The gone", run(0, "changelog", old.toString()));
        assertEquals(3, api.hits.get(), "the names at once, and each updated mod's versions");
        assertFalse(Files.exists(dir.resolve(Pack.UPDATE)));
        assertEquals("nothing changed since the published pack", run(0, "changelog", "."));
    }

    @Test
    void writeDraftsTheUpdateMessage() throws IOException {
        Path file = dir.resolve(Pack.UPDATE);
        String out = run(0, "changelog", old.toString(), "--write");
        assertTrue(out.contains("drafted UPDATE.md"), out);
        String draft = "## New\n\n- **The fresh**: What fresh does.\n\n## Removed\n\n- The gone\n\n## Updated\n\n"
                + "- **The alpha**: Three ([more](https://modrinth.com/project/alpha/changelog))\n"
                + "\nAlso: The beta and 1 library.\n";
        assertEquals(draft, Compat.readString(file));

        Compat.writeString(file, "Mine");
        int hits = api.hits.get();
        assertEquals("error: UPDATE.md already exists; add --force to replace it", run(1, "changelog", old.toString(), "--write"));
        assertEquals("Mine", Compat.readString(file));
        assertEquals(hits, api.hits.get());
        run(0, "changelog", old.toString(), "--write", "--force");
        assertEquals(draft, Compat.readString(file));

        // Only a config changed: nothing to tell players.
        Files.delete(file);
        Files.createDirectories(dir.resolve("overrides"));
        Compat.writeString(dir.resolve("overrides/a"), "1");
        out = run(0, "changelog", ".", "--write");
        assertTrue(out.startsWith("Since the published pack: 1 override file changed") && out.contains("so no UPDATE.md"), out);
        assertFalse(Files.exists(file));
    }

    @Test
    void theDraftSkipsWhatIsNotAboutTheUpdate() throws IOException {
        versions("alpha", "[\"1.21.4\"]", "v1.0", "release", "", "v1.3", "release", "The alpha 1.3 for Minecraft 1.21.4 fixes bugs.\\n\\n"
                + "Make a backup of your world first.\\n\\nReport bugs on Discord\\n\\n- Faster chests");
        versions("beta", "[\"1.21.4\"]", "v1.0", "release", "", "v2.0", "release", "Please report any issues");
        run(0, "changelog", old.toString(), "--write");
        assertTrue(Compat.readString(dir.resolve(Pack.UPDATE)).endsWith("## Updated\n\n- **The alpha**: Faster chests"
                + " ([more](https://modrinth.com/project/alpha/changelog))\n\nAlso: The beta and 1 library.\n"));
    }

    @Test
    void anotherGameVersionAndWhatCannotBeLookedUp() throws IOException {
        write(dir, "fabric", "1.21.5", "\"alpha\": \"latest\", \"beta\": \"latest\"", mod("alpha", "v1.3"), mod("beta", "v2.0"));
        versions("alpha", "[\"1.21.4\",\"1.21.5\"]", "v1.0", "release", "- Old", "v1.3", "release", "- Three");
        api.bytes("/modrinth/v2/projects?ids=" + Http.enc("[\"alpha\",\"beta\",\"gone\",\"same\"]"), "<html>".getBytes());
        String out = run(0, "changelog", old.toString(), "--write");
        assertTrue(out.contains("game  1.21.4 build 1 -> 1.21.5 build 1"), out);
        assertTrue(out.contains("can't look up the names"), out);
        assertTrue(out.contains("~ alpha 1.0 -> 1.3\n    Three"), out);
        assertTrue(out.contains("warning: no changelogs for beta ("), out);
        assertTrue(Compat.readString(dir.resolve(Pack.UPDATE)).startsWith("Now for Minecraft 1.21.5.\n\n## Removed"));
    }

    @Test
    void latestShowsWhatUpdateWouldBring() throws IOException {
        api.json("/modrinth/v2/project/beta", "modrinth-project-beta.json")
                .json(FakeApi.modrinthVersions("BBBB", "1.21.4"), "modrinth-versions-beta.json", "sha512", "S")
                .json("/fabric/v2/versions/loader/1.21.4", "fabric-loaders.json")
                .json("/fabric/v2/versions/installer", "fabric-installers.json");
        String locked = entry("modrinth", "beta", "mod", "b0", "").replace("\"BETA\"", "\"BBBB\"");
        write(dir, "fabric", "1.21.4", "\"beta\": \"latest\"", locked);
        api.bytes("/modrinth/v2/project/BBBB/version?include_changelog=true&loaders=" + Http.enc("[\"fabric\"]") + "&game_versions="
                + Http.enc("[\"1.21.4\"]"), ("[{\"id\": \"b1\", \"version_number\": \"1.0\", \"version_type\": \"release\","
                + " \"date_published\": \"2\", \"changelog\": \"Newer\"}, {\"id\": \"b0\", \"date_published\": \"1\"}]").getBytes());
        String before = Compat.readString(dir.resolve(Lock.FILE));
        String out = run(0, "changelog", "--latest");
        assertTrue(out.startsWith("evoker update would bring: 1 updated\n\ngame  1.21.4 build 1 -> 1.21.4 build "), out);
        assertTrue(out.contains("~ beta 0 -> 1.0\n    Newer"), out);
        assertEquals(before, Compat.readString(dir.resolve(Lock.FILE)));

        run(0, "update");
        assertEquals("nothing to update", run(0, "changelog", "--latest"));
        assertTrue(run(1, "changelog", "--latest", "--write").contains("usage"));
        assertTrue(run(1, "changelog").contains("usage"));
    }

    @Test
    void hangar() throws IOException {
        write(old, "paper", "1.21.4", "\"hangar:ViaVersion\": \"latest\"", entry("hangar", "ViaVersion", "plugin", "500", ""));
        write(dir, "paper", "1.21.4", "\"hangar:ViaVersion\": \"latest\"", entry("hangar", "ViaVersion", "plugin", "502", ""));
        api.json("/hangar/api/v1/projects/ViaVersion", "hangar-project-via.json")
                .json("/hangar/api/v1/projects/ViaVersion/versions?limit=25&platform=PAPER", "hangar-changelogs-via.json");
        assertEquals("Since the published pack: 1 updated\n\n~ ViaVersion 00 -> 02\n    Newest fix", run(0, "changelog", old.toString()));
    }

    @Test
    void theVersionsBetweenTwo() {
        List<Source.Release> all = listOf(release("5", true), release("4", false), release("3", true), release("2", false), release("1", true));
        assertEquals("5 3", between(all, "1", "5"));
        assertEquals("4 3 2", between(all, "1", "4"), "to a beta, the betas count");
        assertEquals("3", between(all, "gone", "3"), "only the new one if the old one isn't there");
        assertEquals("", between(all, "5", "3"), "back to an older one");
        assertEquals("", between(all, "1", "gone"));
    }

    private static Source.Release release(String id, boolean stable) {
        return new Source.Release(id, id, stable, "");
    }

    private static String between(List<Source.Release> all, String from, String to) {
        return Changelog.between(all, from, to).stream().map(Source.Release::id).collect(Collectors.joining(" "));
    }
}
