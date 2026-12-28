package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

/** evoker self-update against a fake GitHub: the newest release's evoker.jar replaces the running one. */
class SelfUpdateTest {
    @TempDir
    Path dir;

    final FakeApi api = new FakeApi();
    final byte[] newJar = "new evoker".getBytes();
    Path jar;

    @BeforeEach
    void install() throws IOException {
        jar = dir.resolve("evoker.jar");
        Compat.writeString(jar, "old evoker");
        api.bytes("/dl/evoker.jar", newJar);
    }

    @AfterEach
    void close() {
        api.close();
    }

    private void release(String tag, String digest) {
        api.json("/github" + SelfUpdate.RELEASE, "github-release.json", "tag", tag, "digest", digest);
    }

    private void run(String version, boolean dryRun) {
        SelfUpdate.run(new Http(), api.base + "/github", jar, version, null, null, dryRun);
    }

    @Test
    void replacesTheJarWithTheNewestRelease() throws IOException {
        release("v0.10.0", "sha256:" + FakeServer.hash("SHA-256", newJar));

        String out = Output.out(() -> run("0.9.2", false));

        assertTrue(out.contains("updated evoker 0.9.2 -> 0.10.0"), out);
        assertEquals("new evoker", Compat.readString(jar));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(1, files.count(), "no temp file left behind");
        }
    }

    @Test
    void dryRunAndUpToDateChangeNothing() throws IOException {
        release("v0.7.0", "sha256:" + FakeServer.hash("SHA-256", newJar));

        String out = Output.out(() -> run("0.6.0", true));
        assertTrue(out.contains("evoker 0.7.0 is available"), out);
        out = Output.out(() -> run("0.7.0", false));
        assertTrue(out.contains("is up to date"), out);
        out = Output.out(() -> run("0.8.0", false));
        assertTrue(out.contains("is up to date"), out);

        assertEquals("old evoker", Compat.readString(jar));
    }

    @Test
    void aJarThatDoesNotMatchGitHubsHashIsNotInstalled() throws IOException {
        release("v0.7.0", "sha256:" + String.join("", Collections.nCopies(64, "0")));

        EvokerException e = assertThrows(EvokerException.class, () -> Output.out(() -> run("0.6.0", false)));

        assertTrue(e.getMessage().contains("doesn't match the sha256"), e.getMessage());
        assertEquals("old evoker", Compat.readString(jar));
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(1, files.count(), "the download is deleted");
        }
    }

    @Test
    void developmentBuildsAndNonJarsAreRefused() {
        release("v0.7.0", "x");
        EvokerException e = assertThrows(EvokerException.class, () -> run("0.0.0-SNAPSHOT", false));
        assertTrue(e.getMessage().contains("development build"), e.getMessage());
        assertTrue(e.getMessage().contains(SelfUpdate.DOWNLOAD), e.getMessage());
        e = assertThrows(EvokerException.class, () -> SelfUpdate.run(new Http(), api.base + "/github", dir, "0.6.0", null, null, false));
        assertTrue(e.getMessage().contains("isn't running from a jar"), e.getMessage());
    }

    @Test
    void comparesVersionsByNumber() {
        assertTrue(SelfUpdate.compare("0.10.0", "0.9.1") > 0);
        assertTrue(SelfUpdate.compare("1.0", "1.0.0") == 0);
        assertTrue(SelfUpdate.compare("0.6.0", "0.6.1") < 0);
        assertTrue(SelfUpdate.compare("0.12.0-beta.14", "0.12.0-beta.9") > 0);
        assertTrue(SelfUpdate.compare("0.12.0-beta.14", "0.12.0") < 0);
        assertTrue(SelfUpdate.compare("0.12.0-beta.14", "0.11.9") > 0);
    }

    private void beta(String version) {
        api.json("/github" + SelfUpdate.BETA, "github-release.json", "tag", "evoker " + version,
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar));
    }

    private String updated(String version, Boolean beta) throws IOException {
        Compat.writeString(jar, "old evoker");
        return Output.out(() -> SelfUpdate.run(new Http(), api.base + "/github", jar, version, beta, null, false));
    }

    private String wanted(String version, Boolean beta, String wanted) {
        return Output.out(() -> SelfUpdate.run(new Http(), api.base + "/github", jar, version, beta, wanted, false));
    }

    private String refused(Boolean beta, String wanted) {
        return assertThrows(EvokerException.class, () -> wanted("0.12.0", beta, wanted)).getMessage();
    }

    @Test
    void versionPicksARelease() throws IOException {
        api.json("/github" + SelfUpdate.TAG + "0.10.0", "github-release.json", "tag", "v0.10.0",
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar));

        assertTrue(wanted("0.12.0", null, "0.10.0").contains("updated evoker 0.12.0 -> 0.10.0"));
        assertEquals("new evoker", Compat.readString(jar));
        assertTrue(wanted("0.12.0-beta.3", null, "v0.10.0").contains("-> 0.10.0"), "a beta, without --release");
        assertTrue(wanted("0.10.0", false, "0.10.0").contains("already"));

        assertTrue(refused(null, "0.10.1").contains("there is no evoker 0.10.1"));
        assertTrue(refused(null, "newest").contains("not a version"));
        assertTrue(refused(true, "0.10.0").contains("not a beta"));
        assertTrue(refused(null, "0.12.0-beta.3").contains("add --beta"));
    }

    @Test
    void versionPicksABeta() throws IOException {
        String jars = "";
        for (String name : new String[] {"evoker.jar", "evoker-0.12.0-beta.3.jar", "evoker-0.12.0-beta.4.jar"}) {
            byte[] content = name.getBytes();
            api.bytes("/dl/" + name, content);
            jars += (jars.isEmpty() ? "" : ",") + "{\"name\": \"" + name + "\", \"digest\": \"sha256:" + FakeServer.hash("SHA-256", content)
                    + "\", \"browser_download_url\": \"" + api.base + "/dl/" + name + "\"}";
        }
        api.bytes("/github" + SelfUpdate.BETA, ("{\"name\": \"evoker 0.12.0-beta.4\", \"assets\": [" + jars + "]}").getBytes());

        assertTrue(wanted("0.12.0-beta.4", true, "0.12.0-beta.3").contains("-> 0.12.0-beta.3"));
        assertEquals("evoker-0.12.0-beta.3.jar", Compat.readString(jar));
        assertTrue(wanted("0.11.1", true, "0.12.0-beta.4").contains("-> 0.12.0-beta.4"));
        assertEquals("evoker.jar", Compat.readString(jar));
        assertTrue(refused(true, "0.12.0-beta.2").contains("no evoker-0.12.0-beta.2.jar"));
    }

    /** A release in GitHub's list: its tag, whether it is a prerelease or a draft, and an evoker.jar holding content. */
    private String listed(String tag, boolean prerelease, boolean draft, String content) {
        api.bytes("/dl/" + tag + ".jar", content.getBytes());
        return "{\"tag_name\": \"" + tag + "\", \"name\": \"" + tag + "\", \"prerelease\": " + prerelease + ", \"draft\": " + draft
                + ", \"assets\": [{\"name\": \"evoker.jar\", \"digest\": \"sha256:" + FakeServer.hash("SHA-256", content.getBytes())
                + "\", \"browser_download_url\": \"" + api.base + "/dl/" + tag + ".jar\"}]}";
    }

    @Test
    void theNewestBetaIsTheHighestInTheReleaseList() throws IOException {
        // By date, as GitHub lists them: beta-build was made long ago, and a beta of an older version came out last.
        String list = "[" + String.join(",",
                listed("v0.13.1-beta.1", true, false, "0.13.1-beta.1"),
                listed("v0.14.0-beta.4", true, false, "0.14.0-beta.4"),
                listed("v0.14.0-beta.10", true, false, "0.14.0-beta.10"),
                listed("v0.14.0-beta.11", true, true, "a draft"),
                listed("v0.15.0", false, false, "a release"),
                listed("beta-build", true, false, "beta-build")) + "]";
        api.bytes("/github" + SelfUpdate.LIST, list.getBytes());

        assertTrue(updated("0.14.0-beta.4", null).contains("-> 0.14.0-beta.10"));
        assertEquals("0.14.0-beta.10", Compat.readString(jar));
        assertTrue(updated("0.14.0-beta.10", null).contains("is up to date (newest beta: 0.14.0-beta.10)"));
    }

    @Test
    void aBetaIsFoundUnderItsOwnTagThenInBetaBuild() throws IOException {
        api.bytes("/github" + SelfUpdate.TAG + "0.14.0-beta.4", listed("v0.14.0-beta.4", true, false, "own release").getBytes());
        assertTrue(wanted("0.14.0-beta.9", true, "0.14.0-beta.4").contains("-> 0.14.0-beta.4"));
        assertEquals("own release", Compat.readString(jar));

        // Earlier betas are only in beta-build.
        api.bytes("/dl/evoker-0.12.0-beta.3.jar", "in beta-build".getBytes());
        api.bytes("/github" + SelfUpdate.BETA, ("{\"name\": \"evoker 0.14.0-beta.2\", \"assets\": [{\"name\": \"evoker-0.12.0-beta.3.jar\","
                + " \"digest\": \"sha256:" + FakeServer.hash("SHA-256", "in beta-build".getBytes()) + "\", \"browser_download_url\": \""
                + api.base + "/dl/evoker-0.12.0-beta.3.jar\"}]}").getBytes());
        assertTrue(wanted("0.14.0-beta.9", true, "0.12.0-beta.3").contains("-> 0.12.0-beta.3"));
        assertEquals("in beta-build", Compat.readString(jar));
    }

    @Test
    void anEvokerThisJavaCannotRunIsNotInstalled() throws IOException {
        java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(zip)) {
            out.putNextEntry(new java.util.zip.ZipEntry("com/gavinhsmith/evoker/Main.class"));
            out.write(new byte[] {(byte) 0xCA, (byte) 0xFE, (byte) 0xBA, (byte) 0xBE, 0, 0, 0, (byte) 200});
        }
        api.bytes("/dl/evoker.jar", zip.toByteArray());
        api.json("/github" + SelfUpdate.TAG + "0.8.0", "github-release.json", "tag", "v0.8.0",
                "digest", "sha256:" + FakeServer.hash("SHA-256", zip.toByteArray()));

        assertTrue(refused(null, "0.8.0").contains("needs Java 156"));
        assertEquals("old evoker", Compat.readString(jar));
    }

    @Test
    void eachStaysOnItsOwnKindUntilToldToSwitch() throws IOException {
        release("v0.12.0", "sha256:" + FakeServer.hash("SHA-256", newJar));
        beta("0.12.0-beta.9");

        assertTrue(updated("0.11.1", null).contains("updated evoker 0.11.1 -> 0.12.0"));
        assertTrue(updated("0.12.0-beta.8", null).contains("-> 0.12.0-beta.9"));
        assertTrue(updated("0.12.0-beta.9", null).contains("is up to date (newest beta"), "though 0.12.0 is out");
        assertTrue(updated("0.12.0", null).contains("is up to date (newest release"));

        assertTrue(updated("0.12.0-beta.9", false).contains("-> 0.12.0"));
        assertTrue(updated("0.11.1", true).contains("-> 0.12.0-beta.9"));
        assertTrue(updated("0.12.0-beta.9", true).contains("is up to date"));
    }

    @Test
    void switchingToAnOlderOneWarns() throws IOException {
        release("v0.11.1", "sha256:" + FakeServer.hash("SHA-256", newJar));

        String err = Output.err(() -> {
            try {
                assertTrue(updated("0.12.0-beta.9", false).contains("-> 0.11.1"));
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });

        assertTrue(err.contains("0.11.1 is older than this one"), err);
        assertEquals("new evoker", Compat.readString(jar));
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    void onWindowsTheUpdateWaitsUntilNothingHasTheJarOpen(@TempDir Path folder) throws Exception {
        Path jar = folder.resolve("it's evoker.jar"), update = folder.resolve("update");
        try (JarOutputStream out = new JarOutputStream(Files.newOutputStream(jar))) {
            out.putNextEntry(new ZipEntry("old"));
        }
        Files.write(update, new byte[] {1, 2, 3});
        Path pending = folder.resolve("it's evoker.jar.new");
        try (JarFile running = new JarFile(jar.toFile())) {
            assertFalse(SelfUpdate.replace(jar, update));
            Thread.sleep(5000);
            assertTrue(Files.exists(pending), "still waiting");
            assertEquals("old", running.entries().nextElement().getName());
        }
        for (int i = 0; i < 300 && Files.exists(pending); i++) Thread.sleep(100);
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(jar));
    }
}
