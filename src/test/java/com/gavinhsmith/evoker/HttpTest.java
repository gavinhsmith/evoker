package com.gavinhsmith.evoker;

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
}
