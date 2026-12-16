package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** evoker serve: the pack folder over plain HTTP, as a pack URL. */
class PackServerTest {
    @TempDir
    Path root;

    Path pack;
    HttpServer server;
    String url;
    final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void serve() throws IOException {
        pack = root.resolve("pack");
        Files.createDirectories(pack.resolve("overrides/config"));
        Files.writeString(pack.resolve("overrides/config/a.toml"), "a");
        Files.writeString(pack.resolve(Manifest.FILE), """
                { "name": "Served", "side": "both", "game": { "version": "1.21.4", "loader": "fabric" } }
                """);
        Files.writeString(pack.resolve(Lock.FILE), "{ \"lockVersion\": 2, \"game\": { \"version\": \"1.21.4\", "
                + "\"loader\": \"fabric\", \"build\": \"0.19.5\" }, \"overrides\": "
                + Json.MAPPER.writeValueAsString(Overrides.scan(pack)) + " }");
        Files.writeString(pack.resolve("overrides/config/unlisted.toml"), "not in the lock");
        Files.writeString(pack.resolve("notes.txt"), "private");
        Files.writeString(root.resolve("secret.txt"), "outside");
        server = PackServer.start(pack, null, 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private HttpResponse<String> send(String method, String path) throws IOException, InterruptedException {
        return client.send(HttpRequest.newBuilder(URI.create(url + path)).method(method, HttpRequest.BodyPublishers.noBody())
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void itsAddressIsAPackUrl() throws IOException {
        Pack fetched = Pack.fetch(new Http(), Pack.Source.of(url, null));
        assertEquals("Served", fetched.manifest().name());
        assertEquals("0.19.5", fetched.lock().game().build());

        Files.writeString(pack.resolve(Manifest.FILE), Files.readString(pack.resolve(Manifest.FILE)).replace("Served", "Edited"));
        assertEquals("Edited", Pack.fetch(new Http(), Pack.Source.of(url, null)).manifest().name(), "read on every request");
    }

    @Test
    void servesOnlyThePack() throws Exception {
        assertEquals("a", send("GET", "overrides/config/a.toml").body());
        assertEquals(404, send("GET", "overrides/config/unlisted.toml").statusCode(), "not in the lock");
        assertEquals(404, send("GET", "notes.txt").statusCode());
        assertEquals(404, send("GET", "icon.png").statusCode(), "listed, but not there");
        assertEquals(404, send("GET", "overrides/..%2F..%2Fsecret.txt").statusCode());
        assertEquals(404, send("GET", "").statusCode());
    }

    @Test
    void getAndHeadOnly() throws Exception {
        var head = send("HEAD", Manifest.FILE);
        assertEquals(200, head.statusCode());
        assertEquals("application/json", head.headers().firstValue("Content-Type").orElse(null));
        assertEquals("", head.body());
        var post = send("POST", Manifest.FILE);
        assertEquals(405, post.statusCode());
        assertTrue(post.headers().firstValue("Allow").orElse("").contains("GET"));
    }

    @Test
    void withEvokerJarItServesThePackAsAPrismInstance() throws Exception {
        assertEquals(404, send("GET", PackServer.PRISM_ZIP).statusCode(), "not running from a jar");

        Path jar = root.resolve("evoker.jar");
        Files.writeString(jar, "evoker");
        HttpServer withJar = PackServer.start(pack, jar, 0);
        try {
            String base = "http://127.0.0.1:" + withJar.getAddress().getPort() + "/";
            var response = client.send(HttpRequest.newBuilder(URI.create(base + PackServer.PRISM_ZIP)).build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            assertEquals(200, response.statusCode());
            var files = new java.util.TreeMap<String, String>();
            try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(response.body()))) {
                for (var e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                    files.put(e.getName(), new String(zip.readAllBytes()));
                }
            }
            assertEquals("evoker", files.get(".evoker/evoker.jar"));
            assertTrue(files.get(".evoker/source.json").contains("\"url\": \"" + base + "\""),
                    "the pack comes from the address it was asked for at: " + files.get(".evoker/source.json"));
            assertTrue(files.get("instance.cfg").contains("name=\"Served\""), files.get("instance.cfg"));
        } finally {
            withJar.stop(0);
        }
    }

    @Test
    void thePortIsChecked() {
        String err = Output.err(() -> assertEquals(1, Main.run(pack, Apis.DEFAULT, "serve", "--port", "70000")));
        assertTrue(err.contains("--port is a number from 1 to 65535"), err);
    }
}
