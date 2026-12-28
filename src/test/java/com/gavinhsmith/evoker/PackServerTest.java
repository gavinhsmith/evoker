package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.Socket;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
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

    @BeforeEach
    void serve() throws IOException {
        pack = root.resolve("pack");
        Files.createDirectories(pack.resolve("overrides/config"));
        Compat.writeString(pack.resolve("overrides/config/a.toml"), "a");
        Compat.writeString(pack.resolve(Manifest.FILE), "{ \"name\": \"Served\", \"side\": \"both\", \"game\": { \"version\": \"1.21.4\", \"loader\": \"fabric\" } }\n");
        Compat.writeString(pack.resolve(Lock.FILE), "{ \"lockVersion\": 2, \"game\": { \"version\": \"1.21.4\", "
                + "\"loader\": \"fabric\", \"build\": \"0.19.5\" }, \"overrides\": "
                + Json.string(Overrides.scan(pack)) + " }");
        Compat.writeString(pack.resolve("overrides/config/unlisted.toml"), "not in the lock");
        Compat.writeString(pack.resolve("notes.txt"), "private");
        Compat.writeString(root.resolve("secret.txt"), "outside");
        server = PackServer.start(pack, null, 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private HttpURLConnection send(String method, String path) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url + path).openConnection();
        connection.setRequestMethod(method);
        return connection;
    }

    @Test
    void itsAddressIsAPackUrl() throws IOException {
        Pack fetched = Pack.fetch(new Http(), Pack.Source.of(url, null));
        assertEquals("Served", fetched.manifest().name());
        assertEquals("0.19.5", fetched.lock().game().build());

        Compat.writeString(pack.resolve(Manifest.FILE), Compat.readString(pack.resolve(Manifest.FILE)).replace("Served", "Edited"));
        assertEquals("Edited", Pack.fetch(new Http(), Pack.Source.of(url, null)).manifest().name(), "read on every request");
    }

    @Test
    void servesOnlyThePack() throws IOException {
        assertEquals("a", new String(new Http().bytesOrNull(url + "overrides/config/a.toml")));
        assertEquals(404, send("GET", "overrides/config/unlisted.toml").getResponseCode(), "not in the lock");
        assertEquals(404, send("GET", "notes.txt").getResponseCode());
        assertEquals(404, send("GET", "UPDATE.md").getResponseCode(), "not there yet");
        Compat.writeString(pack.resolve("UPDATE.md"), "news");
        assertEquals(200, send("GET", "UPDATE.md").getResponseCode());
        assertEquals(404, send("GET", "icon.png").getResponseCode(), "listed, but not there");
        assertEquals(404, send("GET", "overrides/..%2F..%2Fsecret.txt").getResponseCode());
        assertEquals(404, send("GET", "").getResponseCode());
    }

    @Test
    void getAndHeadOnly() throws IOException {
        HttpURLConnection head = send("HEAD", Manifest.FILE);
        assertEquals(200, head.getResponseCode());
        assertEquals("application/json", head.getContentType());
        assertEquals(-1, head.getInputStream().read());
        HttpURLConnection post = send("POST", Manifest.FILE);
        assertEquals(405, post.getResponseCode());
        assertTrue(post.getHeaderField("Allow").contains("GET"));
    }

    @Test
    void aSlowClientDoesNotKeepOthersWaiting() throws IOException {
        try (Socket slow = new Socket(InetAddress.getLoopbackAddress(), server.getAddress().getPort())) {
            slow.getOutputStream().write("GET /".getBytes());
            slow.getOutputStream().flush();
            HttpURLConnection other = send("GET", Manifest.FILE);
            other.setReadTimeout(10_000);
            assertEquals(200, other.getResponseCode());
        }
    }

    @Test
    void withEvokerJarItServesThePackAsAPrismInstance() throws IOException {
        assertEquals(404, send("GET", PackServer.PRISM_ZIP).getResponseCode(), "not running from a jar");

        Path jar = root.resolve("evoker.jar");
        Compat.writeString(jar, "evoker");
        HttpServer withJar = PackServer.start(pack, jar, 0);
        try {
            String base = "http://127.0.0.1:" + withJar.getAddress().getPort() + "/";
            byte[] response = new Http().bytesOrNull(base + PackServer.PRISM_ZIP);
            TreeMap<String, String> files = new TreeMap<>();
            try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(response))) {
                for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                    files.put(e.getName(), new String(Compat.readAllBytes(zip)));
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

    private static TreeMap<String, String> unzip(byte[] response) throws IOException {
        TreeMap<String, String> files = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(response))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) files.put(e.getName(), new String(Compat.readAllBytes(zip)));
        }
        return files;
    }

    @Test
    void withAUrlPrismZipFetchesThePackFromThere() throws IOException {
        Path jar = root.resolve("evoker.jar");
        Compat.writeString(jar, "evoker");
        HttpServer withUrl = PackServer.start(pack, jar, 0, "https://pack.example.com/");
        try {
            byte[] zip = new Http().bytesOrNull("http://127.0.0.1:" + withUrl.getAddress().getPort() + "/" + PackServer.PRISM_ZIP);
            String source = unzip(zip).get(".evoker/source.json");
            assertTrue(source.contains("\"url\": \"https://pack.example.com/\""), source);
        } finally {
            withUrl.stop(0);
        }
    }

    @Test
    void aHostHeaderThatIsntAHostIsntUsed() throws IOException {
        Path jar = root.resolve("evoker.jar");
        Compat.writeString(jar, "evoker");
        HttpServer withJar = PackServer.start(pack, jar, 0);
        int port = withJar.getAddress().getPort();
        try (java.net.Socket socket = new java.net.Socket("127.0.0.1", port)) {
            socket.getOutputStream().write(("GET /" + PackServer.PRISM_ZIP + " HTTP/1.0\r\nHost: evil.example/\"x\r\n\r\n")
                    .getBytes(java.nio.charset.StandardCharsets.ISO_8859_1));
            byte[] response = Compat.readAllBytes(socket.getInputStream());
            String text = new String(response, java.nio.charset.StandardCharsets.ISO_8859_1);
            byte[] body = java.util.Arrays.copyOfRange(response, text.indexOf("\r\n\r\n") + 4, response.length);
            String source = unzip(body).get(".evoker/source.json");
            assertTrue(source.contains(":" + port + "/") && !source.contains("evil"), source);
        } finally {
            withJar.stop(0);
        }
    }

    @Test
    void theUrlIsChecked() {
        String err = Output.err(() -> assertEquals(1, Main.run(pack, Apis.DEFAULT, "serve", "--url", "pack.example.com")));
        assertTrue(err.contains("--url is the address players reach the pack at"), err);
        err = Output.err(() -> assertEquals(1, Main.run(pack, Apis.DEFAULT, "serve", "--url", "https://x.example/p.zip")));
        assertTrue(err.contains("serve doesn't serve a zip"), err);
    }
}
