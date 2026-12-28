package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What evoker relies on from HTTP, beyond what HttpURLConnection does. */
class HttpTest {
    @TempDir
    Path dir;

    final Http http = new Http();
    HttpServer server;
    String base;

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        base = "http://127.0.0.1:" + server.getAddress().getPort();
        redirect("/relative", 302, "file");
        redirect("/absolute", 308, base + "/relative");
        redirect("/loop", 301, "/loop");
        server.createContext("/file", exchange -> {
            byte[] body = (exchange.getRequestMethod() + " " + exchange.getRequestHeaders().getFirst("User-Agent")).getBytes();
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    private void redirect(String path, int status, String location) {
        server.createContext(path, exchange -> {
            exchange.getResponseHeaders().set("Location", location);
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void followsRedirects() throws IOException {
        byte[] body = ("GET " + Http.USER_AGENT).getBytes();
        assertArrayEquals(body, http.bytesOrNull(base + "/absolute"));
        assertArrayEquals(body, Files.readAllBytes(http.download(base + "/absolute", dir, null).file()));
        EvokerException e = assertThrows(EvokerException.class, () -> http.bytesOrNull(base + "/loop"));
        assertTrue(e.getMessage().contains("too many redirects"), e.getMessage());
    }

    @Test
    void reportsErrorsAndInvalidJson() {
        assertNull(http.jsonOrNull(base + "/nothing"));
        EvokerException e = assertThrows(EvokerException.class, () -> http.download(base + "/nothing", dir, null));
        assertEquals(base + "/nothing returned HTTP 404", e.getMessage());
        e = assertThrows(EvokerException.class, () -> http.json(base + "/file"));
        assertTrue(e.getMessage().startsWith(base + "/file returned invalid JSON: "), e.getMessage());
    }

    @Test
    void waitsWhenLimitedAndThenGivesUp() {
        List<Integer> waited = new ArrayList<>();
        Http patient = new Http(waited::add);
        try (FakeApi api = new FakeApi()) {
            api.bytes("/x", "{}".getBytes());

            api.limitedHeaders.put("X-Ratelimit-Reset", "7");
            api.limited.set(1);
            Output.err(() -> patient.json(api.base + "/x"));
            api.limitedHeaders.put("Retry-After", "3600");
            api.limited.set(1);
            Output.err(() -> patient.postJson(api.base + "/x", "body"));
            assertEquals(listOf(7, 60), waited, "Retry-After first, at most a minute");

            waited.clear();
            api.limitedHeaders.clear();
            api.limited.set(4);
            String err = Output.err(() -> assertThrows(RateLimitedException.class, () -> patient.json(api.base + "/x")));
            assertEquals(listOf(10, 20, 40), waited);
            assertTrue(err.contains("127.0.0.1 is limiting requests; trying again in 10 seconds"), err);

            api.limited.set(1);
            EvokerException e = assertThrows(EvokerException.class, () -> http.json(api.base + "/x"));
            assertTrue(e.getMessage().endsWith("returned HTTP 429"), "installs don't wait: " + e.getMessage());
        }
    }

    @Test
    void aDownloadCutShortFails() throws IOException {
        try (ServerSocket dropping = new ServerSocket(0, 0, InetAddress.getLoopbackAddress())) {
            Thread answers = new Thread(() -> {
                try (Socket s = dropping.accept()) {
                    s.getInputStream().read(new byte[8192]);
                    s.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nhalf".getBytes(StandardCharsets.US_ASCII));
                } catch (IOException ignored) {
                    // the assertion below fails
                }
            });
            answers.start();
            String url = "http://127.0.0.1:" + dropping.getLocalPort() + "/file";
            assertThrows(EvokerException.class, () -> http.download(url, dir, null));
        }
        try (Stream<Path> left = Files.list(dir)) {
            assertEquals(0, left.count(), "no temp file is left");
        }
    }

    @Test
    void plainHttpToTheInternetIsUnencrypted() {
        for (String url : new String[] {"http://example.com/pack/", "http://pack.example.com:8080/", "http://8.8.8.8/",
                "http://[2001:4860::8888]/", "http://example.com./", "http://100.128.0.1/", "http://localhost.example.com/"}) {
            assertTrue(Http.unencrypted(url), url);
        }
        for (String url : new String[] {"https://example.com/", "http://localhost:8810/", "http://LOCALHOST/", "http://127.0.0.1/",
                "http://[::1]:8080/", "http://192.168.1.20/", "http://10.0.0.5:80/", "http://172.16.4.4/", "http://169.254.1.1/",
                "http://100.101.102.103/", "http://[fd12::1]/", "http://myserver:8080/", "http://pc.local/", "http://nas.lan/",
                "http://box.home.arpa/", "http://0.0.0.0/"}) {
            org.junit.jupiter.api.Assertions.assertFalse(Http.unencrypted(url), url);
        }
    }
}
