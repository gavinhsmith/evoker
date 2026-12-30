package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.nio.file.Path;
import java.util.TreeMap;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** update and upgrade end to end against a fake Modrinth and Fabric. */
class UpdateTest {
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

    /** Publishes these versions of project "beta" (BBBB) for a game version, newest last. */
    private void betaVersions(String gameVersion, String... versions) {
        StringBuilder json = new StringBuilder("[");
        for (int i = versions.length - 1; i >= 0; i--) {
            String v = versions[i];
            String version = String.format("{\"id\": \"b%s\", \"project_id\": \"BBBB\", \"version_number\": \"%s\", \"version_type\": \"release\",\n"
                    + " \"date_published\": \"2026-01-0%dT00:00:00Z\", \"loaders\": [\"fabric\"],\n"
                    + " \"files\": [{\"url\": \"%s/files/beta-%s.jar\", \"primary\": true, \"hashes\": {\"sha512\": \"b%s\"}}]}\n", v, v, i + 1, api.base, v, v);
            api.bytes("/modrinth/v2/version/b" + v, version.getBytes());
            json.append(version).append(i > 0 ? "," : "");
        }
        api.bytes(FakeApi.modrinthVersions("BBBB", gameVersion), json.append("]").toString().getBytes());
    }

    @BeforeEach
    void fabricPack() {
        api.json("/fabric/v2/versions/loader/1.21.4", "fabric-loaders.json")
                .json("/fabric/v2/versions/installer", "fabric-installers.json")
                .json("/modrinth/v2/project/beta", "modrinth-project-beta.json")
                .json("/modrinth/v2/project/BBBB", "modrinth-project-beta.json");
        assertEquals(0, run("create", "P", "fabric", "1.21.4"));
    }

    private String locked() {
        return Lock.read(dir).content().get("modrinth:beta").version();
    }

    private String wanted() {
        return Manifest.read(dir).content().get("modrinth:beta").version();
    }

    @Test
    void updateMovesLatestEntriesAndUpdateListOnlyShowsIt() throws IOException {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta"));
        betaVersions("1.21.4", "1.0", "2.0");
        String lock = Compat.readString(dir.resolve(Lock.FILE));

        String out = Output.out(() -> assertEquals(0, run("update", "--dry-run", "--output=json")));
        JsonNode change = Json.MAPPER.readTree(out).path("content").get(0);
        assertEquals("updated", change.path("change").asText(""));
        assertEquals("1.0", change.path("from").asText(""));
        assertEquals("2.0", change.path("to").asText(""));
        assertEquals(false, change.path("pinned").asBoolean());
        assertEquals(lock, Compat.readString(dir.resolve(Lock.FILE)));

        assertEquals(0, run("update"));
        assertEquals("2.0", locked());
        assertEquals("latest", wanted());
    }

    @Test
    void lockRecordsWhatWasChangedAndUpdatesNothing() throws IOException {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta"));
        betaVersions("1.21.4", "1.0", "2.0", "3.0");
        java.nio.file.Files.createDirectories(dir.resolve("overrides"));
        Compat.writeString(dir.resolve("overrides/a.toml"), "a");
        String lock = Compat.readString(dir.resolve(Lock.FILE));
        Output.out(() -> assertEquals(1, run("check")));

        int hits = api.hits.get();
        String out = Output.out(() -> assertEquals(0, run("lock", "--dry-run")));
        assertTrue(out.contains("1 override file changed: overrides/a.toml") && out.contains("nothing was changed"), out);
        assertEquals(lock, Compat.readString(dir.resolve(Lock.FILE)));
        Output.out(() -> assertEquals(0, run("lock")));
        assertEquals("1.0", locked(), "there is a newer one, but nobody asked for it");
        assertEquals(hits, api.hits.get(), "nothing to look up");
        Output.out(() -> assertEquals(0, run("check")));

        String manifest = Compat.readString(dir.resolve(Manifest.FILE)).replace("\"modrinth:beta\": \"latest\"", "\"modrinth:beta\": \"2.0\"");
        Compat.writeString(dir.resolve(Manifest.FILE), manifest);
        out = Output.out(() -> assertEquals(0, run("lock")));
        assertTrue(out.contains("1.0 -> 2.0") && !out.contains("override"), out);
        assertEquals("2.0", locked());
        assertEquals(manifest, Compat.readString(dir.resolve(Manifest.FILE)), "evoker.json is the author's");
        Output.out(() -> assertEquals(0, run("check")));

        out = Output.out(() -> assertEquals(0, run("lock")));
        assertTrue(out.contains("content is up to date"), out);
    }

    @Test
    void updateReplacesABuildToolsUrlThatIsGone() {
        api.json("/github/repos/SpigotMC/BuildTools/releases/latest", "buildtools-release.json", "digest", "\"sha256:abc\"");
        String old = "https://hub.spigotmc.org/jenkins/job/BuildTools/195/artifact/target/BuildTools.jar";
        new Manifest("P", "server", new Manifest.Game("1.21.4", "spigot", "4458"), null).write(dir);
        new Lock(new Lock.Game("1.21.4", "spigot", "4458"), new Lock.Server(old, null), new TreeMap<>()).write(dir);

        assertEquals(0, run("update"));

        assertEquals("4458", Lock.read(dir).game().build());
        assertEquals(new Lock.Server(api.base + "/files/BuildTools.jar", "sha256:abc"), Lock.read(dir).server());
    }

    @Test
    void updateKeepsPinsUnlessNamed() {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta@1.0"));
        betaVersions("1.21.4", "1.0", "2.0");

        assertEquals(0, run("update"));
        assertEquals("1.0", locked());

        String out = Output.out(() -> assertEquals(0, run("update", "beta", "--dry-run")));
        assertTrue(out.contains("1.0 -> 2.0"), out);
        assertEquals("1.0", locked());
        assertEquals("1.0", wanted());

        assertEquals(0, run("update", "beta"));
        assertEquals("2.0", locked());
        assertEquals("2.0", wanted(), "the pin moves");
    }

    @Test
    void upgradeMovesTheGameVersion() {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta"));
        api.json("/fabric/v2/versions/loader/1.21.5", "fabric-loaders.json");
        betaVersions("1.21.5", "3.0");

        Output.out(() -> assertEquals(0, run("upgrade", "1.21.5")));

        assertEquals("1.21.5", Manifest.read(dir).game().version());
        assertEquals("1.21.5", Lock.read(dir).game().version());
        assertEquals("3.0", locked());
    }

    @Test
    void upgradeAsksAboutPinsAndKeepsThemWithoutAConsole() {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta@1.0"));
        betaVersions("1.21.4", "1.0", "2.0");

        String err = Output.err(() -> assertEquals(0, run("upgrade", "1.21.4")));
        assertTrue(err.contains("modrinth:beta"), err);
        assertTrue(err.contains("--pinned"), err);
        assertEquals("1.0", wanted());

        assertEquals(0, run("upgrade", "1.21.4", "--pinned"));
        assertEquals("2.0", wanted());
        assertEquals("2.0", locked());
    }

    @Test
    void upgradeListMarksPinsAndChangesNothing() throws IOException {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta@1.0"));
        betaVersions("1.21.4", "1.0", "2.0");
        String manifest = Compat.readString(dir.resolve(Manifest.FILE)), lock = Compat.readString(dir.resolve(Lock.FILE));

        String all = Output.out(() -> assertEquals(0, run("upgrade", "1.21.4", "--dry-run", "--output=json")));
        String keep = Output.out(() -> assertEquals(0, run("upgrade", "1.21.4", "--dry-run", "--keep-pinned", "--output", "json")));

        JsonNode upgraded = Json.MAPPER.readTree(all).path("content").get(0);
        assertEquals("updated", upgraded.path("change").asText(""));
        assertTrue(upgraded.path("pinned").asBoolean());
        JsonNode kept = Json.MAPPER.readTree(keep).path("content").get(0);
        assertEquals("kept", kept.path("change").asText(""));
        assertTrue(Json.MAPPER.readTree(keep).path("game").isNull());
        assertEquals(manifest, Compat.readString(dir.resolve(Manifest.FILE)));
        assertEquals(lock, Compat.readString(dir.resolve(Lock.FILE)));
    }

    @Test
    void upgradeFailsWithoutALoaderBuildForTheNewVersion() throws IOException {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta"));
        api.bytes("/fabric/v2/versions/loader/1.21.5", "[]".getBytes());
        String manifest = Compat.readString(dir.resolve(Manifest.FILE)), lock = Compat.readString(dir.resolve(Lock.FILE));

        String err = Output.err(() -> assertEquals(1, run("upgrade", "1.21.5")));

        assertTrue(err.contains("fabric has no loader for 1.21.5"), err);
        assertEquals(manifest, Compat.readString(dir.resolve(Manifest.FILE)));
        assertEquals(lock, Compat.readString(dir.resolve(Lock.FILE)));
    }

    @Test
    void upgradeKeepsContentWithoutACompatibleVersion() {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta"));
        api.json("/fabric/v2/versions/loader/1.21.5", "fabric-loaders.json")
                .bytes(FakeApi.modrinthVersions("BBBB", "1.21.5"), "[]".getBytes());

        String err = Output.err(() -> assertEquals(0, run("upgrade", "1.21.5")));

        assertTrue(err.contains("modrinth:beta has no version for fabric 1.21.5; keeping modrinth:beta 1.0"), err);
        assertEquals("1.21.5", Manifest.read(dir).game().version());
        assertEquals("1.0", locked());
    }

    @Test
    void onlyUpdateAcceptsAChangedUrlFile() {
        betaVersions("1.21.4", "1.0");
        api.bytes("/dl/geyser.jar", "v1".getBytes());
        assertEquals(0, run("add", "url:geyser", api.base + "/dl/geyser.jar", "--type", "plugin"));
        String v1 = Lock.read(dir).content().get("url:geyser").hash();

        api.bytes("/dl/geyser.jar", "v2".getBytes());
        assertEquals(0, run("add", "beta"));
        assertEquals(v1, Lock.read(dir).content().get("url:geyser").hash(), "other commands keep the locked hash");

        assertEquals(0, run("update"));
        assertEquals("sha256:" + FakeServer.hash("SHA-256", "v2".getBytes()),
                Lock.read(dir).content().get("url:geyser").hash());
    }

    @Test
    void aRateLimitedUpdateWaitsOrStopsWithoutChangingThePack() throws IOException {
        betaVersions("1.21.4", "1.0");
        assertEquals(0, run("add", "beta"));
        betaVersions("1.21.4", "1.0", "2.0");
        String lock = Compat.readString(dir.resolve(Lock.FILE));
        api.limitedHeaders.put("Retry-After", "0");

        api.limited.set(Integer.MAX_VALUE);
        String err = Output.err(() -> assertEquals(1, run("update")));
        assertTrue(err.contains("error: 127.0.0.1 is still limiting requests"), err);
        assertEquals(lock, Compat.readString(dir.resolve(Lock.FILE)));

        api.limited.set(2);
        assertEquals(0, run("update"));
        assertEquals("2.0", locked());
    }
}
