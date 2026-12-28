package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * evoker serve: a plain-HTTP server for one pack folder, so its address is a pack URL. It serves what a pack URL
 * needs and nothing else: evoker.json, evoker.lock, the icon, README.md, UPDATE.md, and the override files the lock lists, read from disk
 * on every request, so edits show without a restart. One request at a time; GET and HEAD only.
 * <p>
 * With evoker.jar, it also serves {@value #PRISM_ZIP}: the pack as a Prism instance (see export prism) fetching the
 * pack from the address it was requested at.
 */
final class PackServer {
    static final String PRISM_ZIP = "prism.zip";

    private PackServer() {}

    /**
     * Starts serving pack on port (0: any free one) on every network interface, with jar (or null) in the Prism
     * instance zip; stop it with server.stop(0). evoker serve runs with java.net.preferIPv4Stack (see Main.main).
     */
    static HttpServer start(Path pack, Path jar, int port) {
        return start(pack, jar, port, null);
    }

    /**
     * start, with the address players reach the pack at (a folder URL ending in /) for the instances in prism.zip; null
     * for http:// and the Host each request names, which is right only when nothing (an HTTPS proxy) is in between.
     */
    static HttpServer start(Path pack, Path jar, int port, String url) {
        HttpServer server;
        try {
            server = HttpServer.create(new InetSocketAddress(port), 0);
        } catch (IOException e) {
            throw new EvokerException("cannot serve on port " + port + ": " + e.getMessage(), e);
        }
        server.createContext("/", exchange -> {
            try {
                respond(pack, jar, url, exchange);
            } finally {
                exchange.close();
            }
        });
        server.setExecutor(Http.threads(16)); // or it answers one request at a time
        server.start();
        return server;
    }

    private static void respond(Path pack, Path jar, String url, HttpExchange exchange) throws IOException {
        String method = exchange.getRequestMethod();
        if (!method.equals("GET") && !method.equals("HEAD")) {
            exchange.getResponseHeaders().set("Allow", "GET, HEAD");
            exchange.sendResponseHeaders(405, -1);
            return;
        }
        String path = exchange.getRequestURI().getPath().substring(1); // decoded, without the leading /
        byte[] body = path.equals(PRISM_ZIP) ? prismZip(pack, jar, url, exchange) : served(pack, path) ? read(pack, path) : null;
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

    /**
     * The pack as a Prism instance that fetches it from url, or without one from this server at the address the client
     * used; null without jar.
     */
    private static byte[] prismZip(Path pack, Path jar, String url, HttpExchange exchange) {
        if (jar == null) return null;
        if (url == null) {
            String host = exchange.getRequestHeaders().getFirst("Host");
            if (host == null || !host.matches("[A-Za-z0-9.:\\[\\]-]+")) {
                host = exchange.getLocalAddress().getHostString() + ":" + exchange.getLocalAddress().getPort();
            }
            url = "http://" + host + "/";
        }
        try {
            Http http = new Http();
            Pack.Source local = Pack.Source.of(null, pack.toString());
            Pack p = Pack.fetch(http, local);
            return Main.zip(PrismInstance.export(p.manifest(), p.lock(), Pack.Source.of(url, null),
                    Pack.icon(http, local), jar));
        } catch (EvokerException e) {
            return null; // not a client pack, or a lock being rewritten
        }
    }

    /** Is path part of the pack, as a pack URL serves it? */
    private static boolean served(Path pack, String path) {
        if (listOf(Manifest.FILE, Lock.FILE).contains(path) || Pack.EXTRAS.contains(path)) return true;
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
