package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
        SelfUpdate.run(new Http(), api.base + "/github", jar, version, null, dryRun);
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
        e = assertThrows(EvokerException.class, () -> SelfUpdate.run(new Http(), api.base + "/github", dir, "0.6.0", null, false));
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
        return Output.out(() -> SelfUpdate.run(new Http(), api.base + "/github", jar, version, beta, false));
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
}
