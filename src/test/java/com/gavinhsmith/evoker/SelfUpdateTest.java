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

    @TempDir
    Path user;

    private String userBefore;

    @BeforeEach
    void install() throws IOException {
        userBefore = System.getProperty("evoker.configDir"); // the channel self-update remembers, this test's own
        System.setProperty("evoker.configDir", user.toString());
        jar = dir.resolve("evoker.jar");
        Compat.writeString(jar, "old evoker");
        api.bytes("/dl/evoker.jar", newJar);
        Signing.trust();
    }

    @AfterEach
    void close() {
        Signing.untrust();
        if (userBefore == null) System.clearProperty("evoker.configDir");
        else System.setProperty("evoker.configDir", userBefore);
        api.close();
    }

    private void release(String tag, String digest) {
        api.json("/github" + SelfUpdate.RELEASE, "github-release.json", "tag", tag, "digest", digest,
                "signature", Signing.asset(api, "/dl/evoker.jar", tag.substring(1), newJar));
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
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar), "signature", Signing.asset(api, "/dl/evoker.jar", version, newJar));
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
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar), "signature", Signing.asset(api, "/dl/evoker.jar", "0.10.0", newJar));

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
                + "\", \"browser_download_url\": \"" + api.base + "/dl/" + tag + ".jar\"}"
                + (tag.startsWith("v") ? Signing.asset(api, "/dl/" + tag + ".jar", tag.substring(1), content.getBytes()) : "") + "]}";
    }

    @Test
    void theNewestBetaIsTheHighestInTheReleaseList() throws IOException {
        // By date, as GitHub lists them: beta-build was made long ago, and a beta of an older version came out last.
        String list = "[" + String.join(",",
                listed("v0.13.1-beta.1", true, false, "0.13.1-beta.1"),
                listed("v0.14.0-beta.4", true, false, "0.14.0-beta.4"),
                listed("v0.14.0-beta.10", true, false, "0.14.0-beta.10"),
                listed("v0.14.0-beta.11", true, true, "a draft"),
                listed("v0.13.0", false, false, "an older release"),
                listed("beta-build", true, false, "beta-build")) + "]";
        api.bytes("/github" + SelfUpdate.LIST, list.getBytes());

        assertTrue(updated("0.14.0-beta.4", null).contains("-> 0.14.0-beta.10"));
        assertEquals("0.14.0-beta.10", Compat.readString(jar));
        assertTrue(updated("0.14.0-beta.10", null).contains("is up to date (newest on the beta channel: 0.14.0-beta.10)"));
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
                "digest", "sha256:" + FakeServer.hash("SHA-256", zip.toByteArray()), "signature", "");

        assertTrue(refused(null, "0.8.0").contains("needs Java 156"));
        assertEquals("old evoker", Compat.readString(jar));
    }

    private void list(String... tags) {
        StringBuilder list = new StringBuilder("[");
        for (String tag : tags) list.append(list.length() > 1 ? "," : "").append(listed(tag, tag.contains("-beta."), false, tag));
        api.bytes("/github" + SelfUpdate.LIST, list.append(']').toString().getBytes());
    }

    @Test
    void aBetaTakesANewerReleaseAndStaysOnBetas() throws IOException {
        list("v0.12.0", "v0.12.0-beta.9");
        assertTrue(updated("0.12.0-beta.9", null).contains("-> 0.12.0"), "the release is newer");
        assertEquals("beta", Config.user().string("channel"), "remembered, as 0.12.0 alone would say release");

        list("v0.13.0-beta.1", "v0.12.0", "v0.12.0-beta.9");
        assertTrue(updated("0.12.0", null).contains("-> 0.13.0-beta.1"));
        assertTrue(updated("0.13.0-beta.1", null).contains("is up to date (newest on the beta channel: 0.13.0-beta.1)"));
    }

    @Test
    void releasesStayOnReleasesUntilToldToSwitch() throws IOException {
        release("v0.12.0", "sha256:" + FakeServer.hash("SHA-256", newJar));
        list("v0.13.0-beta.1", "v0.12.0");

        assertTrue(updated("0.11.1", null).contains("updated evoker 0.11.1 -> 0.12.0"));
        assertTrue(updated("0.12.0", null).contains("is up to date (newest release: 0.12.0)"));
        assertEquals("", Config.user().string("channel"), "nothing chosen, nothing written");

        assertTrue(updated("0.12.0", true).contains("-> 0.13.0-beta.1"));
        assertEquals("beta", Config.user().string("channel"));
        Output.err(() -> assertTrue(wanted("0.13.0-beta.1", false, null).contains("-> 0.12.0"), "back, older or not"));
        assertEquals("release", Config.user().string("channel"));
        Output.err(() -> assertTrue(wanted("0.13.0-beta.1", null, null).contains("-> 0.12.0"), "a beta on the release channel"));
    }

    @Test
    void aDryRunRemembersNothing() {
        release("v0.12.0", "sha256:" + FakeServer.hash("SHA-256", newJar));
        list("v0.13.0-beta.1", "v0.12.0");
        Output.out(() -> SelfUpdate.run(new Http(), api.base + "/github", jar, "0.12.0", true, null, true));
        assertEquals("", Config.user().string("channel"));
    }

    @Test
    void aChannelIsReleaseOrBeta() {
        assertTrue(assertThrows(EvokerException.class, () -> Config.user().set("channel", "nightly")).getMessage()
                .contains("channel is release or beta"));
        assertTrue(SelfUpdate.betaChannel("", "0.12.0-beta.1"));
        assertFalse(SelfUpdate.betaChannel("", "0.12.0"));
        assertTrue(SelfUpdate.betaChannel("beta", "0.12.0"));
        assertFalse(SelfUpdate.betaChannel("release", "0.12.0-beta.1"));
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

    /** The newest release, 0.20.0, its evoker.jar signed (or not) as signature says: the asset JSON after a comma. */
    private void releaseSignedAs(String signature) {
        api.json("/github" + SelfUpdate.RELEASE, "github-release.json", "tag", "v0.20.0",
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar), "signature", signature);
    }

    private String sigAsset(byte[] signature) {
        api.bytes("/dl/evoker.jar.sig", signature);
        return ", {\"name\": \"evoker.jar.sig\", \"browser_download_url\": \"" + api.base + "/dl/evoker.jar.sig\"}";
    }

    private String refusedUpdate() throws IOException {
        String message = assertThrows(EvokerException.class, () -> run("0.19.0", false)).getMessage();
        assertEquals("old evoker", Compat.readString(jar), "not installed");
        return message;
    }

    @Test
    void onlyAJarSignedForItsVersionByEvokersKeyIsInstalled() throws IOException {
        releaseSignedAs("");
        assertTrue(refusedUpdate().contains("evoker 0.20.0 isn't signed"));

        releaseSignedAs(sigAsset(Signing.sign(Signing.RELEASE, "0.20.0", "another jar".getBytes())));
        assertTrue(refusedUpdate().contains("isn't signed by evoker's release key"), "signed, but for another jar");

        releaseSignedAs(sigAsset(Signing.sign(Signing.RELEASE, "0.10.0", newJar)));
        assertTrue(refusedUpdate().contains("isn't signed by evoker's release key"), "an older release served as the newest");

        releaseSignedAs(sigAsset(Signing.sign(Signing.BETA, "0.20.0", newJar)));
        assertTrue(refusedUpdate().contains("isn't signed by evoker's release key"), "CI's key can't sign a release");

        releaseSignedAs(sigAsset("not a signature".getBytes()));
        assertTrue(refusedUpdate().contains("isn't signed by evoker's release key"));

        releaseSignedAs(sigAsset(Signing.sign(Signing.RELEASE, "0.20.0", newJar)));
        assertTrue(Output.out(() -> run("0.19.0", false)).contains("-> 0.20.0"));
        assertEquals("new evoker", Compat.readString(jar));
    }

    @Test
    void aBetaIsSignedByEitherKey() {
        byte[] sha = newJar;
        String hash = FakeServer.hash("SHA-256", sha);
        assertTrue(SelfUpdate.verify("0.20.0-beta.1", hash, Signing.sign(Signing.BETA, "0.20.0-beta.1", sha)));
        assertTrue(SelfUpdate.verify("0.20.0-beta.1", hash, Signing.sign(Signing.RELEASE, "0.20.0-beta.1", sha)));
        assertFalse(SelfUpdate.verify("0.20.0", hash, Signing.sign(Signing.BETA, "0.20.0", sha)));
        assertFalse(SelfUpdate.verify("0.20.0-beta.2", hash, Signing.sign(Signing.BETA, "0.20.0-beta.1", sha)));
    }

    @Test
    void anEvokerFromBeforeSigningIsInstalledOnlyWhenAskedFor() {
        api.json("/github" + SelfUpdate.TAG + "0.10.0", "github-release.json", "tag", "v0.10.0",
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar), "signature", "");
        String err = Output.err(() -> assertTrue(wanted("0.12.0", null, "0.10.0").contains("-> 0.10.0")));
        assertTrue(err.contains("from before evoker was signed"), err);

        api.json("/github" + SelfUpdate.RELEASE, "github-release.json", "tag", "v0.13.0",
                "digest", "sha256:" + FakeServer.hash("SHA-256", newJar), "signature", "");
        String message = assertThrows(EvokerException.class, () -> run("0.12.0", false)).getMessage();
        assertTrue(message.contains("to install it anyway, evoker self-update --version 0.13.0"), message);
    }

    @Test
    void evokerIsBundledWithItsKeys() {
        assertFalse(SelfUpdate.keys(SelfUpdate.RELEASE_KEYS).isEmpty(), "src/main/resources/com/gavinhsmith/evoker/release-keys.pem");
        assertFalse(SelfUpdate.keys(SelfUpdate.BETA_KEYS).isEmpty(), "src/main/resources/com/gavinhsmith/evoker/beta-keys.pem");
        assertTrue(SelfUpdate.keys("no-such-keys.pem").isEmpty());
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
