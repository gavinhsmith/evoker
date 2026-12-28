package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class InstallerTest {
    @TempDir
    Path dir;

    final FakeApi api = new FakeApi();

    @AfterEach
    void close() {
        api.close();
    }

    private Installer installer() {
        return new Installer(dir, new Http());
    }

    private static String hash(String algo, String data) {
        return Http.hash(algo, FakeServer.hash(algo, data.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void fetchWithoutAHashInstallsAndReturnsTheSha256ToPin() throws IOException {
        api.bytes("/files/a.jar", "v1".getBytes());
        Path target = dir.resolve("mods/a.jar");

        assertEquals(hash("SHA-256", "v1"), installer().fetch("a", api.base + "/files/a.jar", target, null));
        assertEquals("v1", Compat.readString(target));
    }

    @Test
    void fetchChecksTheLockHash() throws IOException {
        api.bytes("/files/a.jar", "v1".getBytes());
        Path target = dir.resolve("a.jar");

        installer().fetch("a", api.base + "/files/a.jar", target, hash("SHA-512", "v1"));

        assertEquals("v1", Compat.readString(target));
    }

    @Test
    void fetchSkipsTheDownloadWhenTheFileMatches() throws IOException {
        Path target = dir.resolve("a.jar");
        Compat.writeString(target, "v1");

        installer().fetch("a", api.base + "/files/a.jar", target, hash("SHA-512", "v1"));

        assertEquals(0, api.hits.get());
    }

    @Test
    void fetchNeverInstallsAMismatch() throws IOException {
        api.bytes("/files/a.jar", "v2".getBytes());
        Path kept = dir.resolve("kept.jar"), missing = dir.resolve("missing.jar");
        Compat.writeString(kept, "mine");

        String err = Output.err(() -> {
            installer().fetch("a", api.base + "/files/a.jar", kept, hash("SHA-512", "v1"));
            installer().fetch("b", api.base + "/files/a.jar", missing, hash("SHA-512", "v1"));
        });

        assertEquals("mine", Compat.readString(kept));
        assertFalse(Files.exists(missing));
        assertTrue(err.contains("keeping the existing file") && err.contains("not installing it"), err);
        try (Stream<Path> files = Files.list(dir)) {
            assertEquals(1, files.count(), "temp files cleaned up");
        }
    }

    @Test
    void propertiesSetsOnlyListedKeys() throws IOException {
        Compat.writeString(dir.resolve("server.properties"), "motd=mine\nlevel-name=survival\n");
        Map<String, String> wanted = new LinkedHashMap<>();
        wanted.put("resource-pack", "https://x/pack.zip");
        wanted.put("resource-pack-sha1", "abc");

        installer().properties(wanted);

        Properties p = load();
        assertEquals("https://x/pack.zip", p.getProperty("resource-pack"));
        assertEquals("mine", p.getProperty("motd"));
        assertEquals("survival", installer().levelName());
    }

    @Test
    void propertiesLeavesTheFileAloneWhenNothingChanged() throws IOException {
        String original = "# hand written\nresource-pack=same\n";
        Compat.writeString(dir.resolve("server.properties"), original);

        installer().properties(mapOf("resource-pack", "same"));

        assertEquals(original, Compat.readString(dir.resolve("server.properties")));
    }

    @Test
    void eula() throws IOException {
        assertFalse(installer().eulaAccepted());
        installer().acceptEula();
        assertTrue(installer().eulaAccepted());
        assertTrue(Compat.readString(dir.resolve("eula.txt")).contains("remain responsible"));
    }

    private Properties load() throws IOException {
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(dir.resolve("server.properties"))) {
            p.load(in);
        }
        return p;
    }

    private static Lock.Entry mod(String url, String content) {
        return new Lock.Entry("mod", listOf("client"), null, null, null, "id", "v", "1", url, hash("SHA-512", content), null, null);
    }

    /** Installs mods a, b, ... with these contents from url/a.jar, url/b.jar, ... */
    private void install(Installer installer, String url, String... contents) {
        Installer.Placed placed = new Installer.Placed(dir, listOf(), Lock.empty());
        for (boolean ahead : new boolean[] {true, false}) {
            for (int i = 0; i < contents.length; i++) {
                String name = (char) ('a' + i) + ".jar";
                Lock.Entry entry = mod(url + "/" + name, contents[i]);
                if (ahead) installer.expect("modrinth:" + name, entry, dir.resolve("mods"), name, placed);
                else installer.place("modrinth:" + name, entry, dir.resolve("mods"), name, placed, (from, to) -> { });
            }
            if (ahead) installer.start();
        }
        installer.finish();
    }

    private String files() throws IOException {
        try (Stream<Path> files = Files.list(dir.resolve("mods"))) {
            return files.map(f -> f.getFileName().toString()).sorted().collect(Collectors.joining(" "));
        }
    }

    @Test
    void sixFilesDownloadAtOnce() throws Exception {
        CountDownLatch six = new CountDownLatch(6);
        AtomicInteger now = new AtomicInteger(), most = new AtomicInteger();
        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Http.threads(20));
        server.createContext("/", exchange -> {
            most.accumulateAndGet(now.incrementAndGet(), Math::max);
            six.countDown();
            try {
                if (!six.await(20, TimeUnit.SECONDS)) return; // no answer
            } catch (InterruptedException e) {
                return;
            }
            now.decrementAndGet();
            byte[] body = exchange.getRequestURI().getPath().substring(1, 2).getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            install(installer(), "http://127.0.0.1:" + server.getAddress().getPort(), "a", "b", "c", "d", "e", "f", "g", "h");
        } finally {
            server.stop(0);
        }
        assertEquals("a.jar b.jar c.jar d.jar e.jar f.jar g.jar h.jar", files());
        assertEquals("g", Compat.readString(dir.resolve("mods/g.jar")));
        assertEquals(6, most.get());
    }

    @Test
    void onlyWhatIsMissingDownloadsAndAFailureLeavesTheOthers() throws IOException {
        Files.createDirectories(dir.resolve("mods"));
        Compat.writeString(dir.resolve("mods/a.jar"), "a");
        api.bytes("/c.jar", "changed".getBytes());
        api.bytes("/d.jar", "d".getBytes());

        String err = Output.err(() -> install(installer(), api.base, "a", "b", "c", "d"));

        assertTrue(err.contains("/b.jar returned HTTP 404"), err);
        assertTrue(err.contains("modrinth:c.jar 1: download does not match"), err);
        assertEquals("a.jar d.jar", files(), "and no temp files");
        assertEquals(3, api.hits.get());
    }

    @Test
    void aBusyUpstreamIsAskedAgainButNotForLong() throws IOException {
        api.bytes("/a.jar", "a".getBytes());
        api.limitedHeaders.put("Retry-After", "1");
        api.limited.set(1);
        String err = Output.err(() -> install(installer(), api.base, "a"));
        assertTrue(err.contains("HTTP 429; trying again"), err);
        assertEquals("a.jar", files());

        Files.delete(dir.resolve("mods/a.jar"));
        api.limitedHeaders.put("Retry-After", "60");
        api.limited.set(1);
        err = Output.err(() -> install(installer(), api.base, "a"));
        assertTrue(err.contains("HTTP 429; keeping what is installed"), err);
        assertEquals("", files());
    }
}
