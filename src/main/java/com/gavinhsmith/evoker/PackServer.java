package com.gavinhsmith.evoker;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * evoker serve: a plain-HTTP server for one pack folder, so its address is a pack URL. It serves what a pack URL
 * needs and nothing else: evoker.json, evoker.lock, the icon, and the override files the lock lists, read from disk
 * on every request, so edits show without a restart. One request at a time; GET and HEAD only.
 */
final class PackServer {
    private PackServer() {}

    /** Starts serving pack on port (0: any free one) on every network interface; stop it with server.stop(0). */
    static HttpServer start(Path pack, int port) {
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (IOException e) {
            throw new EvokerException("cannot serve on port " + port + ": " + e.getMessage(), e);
        }
        server.createContext("/", exchange -> {
            try (exchange) {
                respond(pack, exchange);
            }
        });
        server.start();
        return server;
    }

    private static void respond(Path pack, HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        if (!method.equals("GET") && !method.equals("HEAD")) {
            exchange.getResponseHeaders().set("Allow", "GET, HEAD");
            exchange.sendResponseHeaders(405, -1);
            return;
        }
        String path = exchange.getRequestURI().getPath().substring(1); // decoded, without the leading /
        byte[] body = served(pack, path) ? read(pack, path) : null;
        if (body == null) {
            exchange.sendResponseHeaders(404, -1);
            return;
        }
        if (path.endsWith(".json") || path.endsWith(".lock")) {
            exchange.getResponseHeaders().set("Content-Type", "application/json");
        }
        exchange.sendResponseHeaders(200, method.equals("HEAD") ? -1 : body.length);
        if (method.equals("GET")) exchange.getResponseBody().write(body);
    }

    /** Is path part of the pack, as a pack URL serves it? */
    private static boolean served(Path pack, String path) {
        if (List.of(Manifest.FILE, Lock.FILE, "icon.png", "icon.jpg").contains(path)) return true;
        try {
            return Lock.read(pack).overrideFiles().containsKey(path);
        } catch (EvokerException e) {
            return false; // a lock being rewritten, or broken: serve no overrides until it reads again
        }
    }

    /** The file's bytes, or null if it isn't there. */
    private static byte[] read(Path pack, String path) {
        try {
            Path file = Overrides.inside(pack, path);
            return Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        } catch (IOException | EvokerException e) {
            return null;
        }
    }
}
