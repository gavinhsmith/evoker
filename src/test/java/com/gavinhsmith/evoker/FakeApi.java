package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An in-process HTTP server standing in for every upstream API. Unknown paths return 404. */
final class FakeApi implements AutoCloseable {
    final String base;
    final AtomicInteger hits = new AtomicInteger();
    /** The HEAD requests among them that found something. */
    final AtomicInteger heads = new AtomicInteger();
    private final HttpServer server;
    private final Map<String, byte[]> routes = new ConcurrentHashMap<>();
    /** How many of the next requests get HTTP 429, and the headers those answers have. */
    final AtomicInteger limited = new AtomicInteger();
    final Map<String, String> limitedHeaders = new ConcurrentHashMap<>();

    FakeApi() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", exchange -> {
            hits.incrementAndGet();
            if (limited.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                limitedHeaders.forEach(exchange.getResponseHeaders()::set);
                // Closing with the request unread can reset the connection on Windows before the client sees the 429.
                Compat.readAllBytes(exchange.getRequestBody());
                exchange.sendResponseHeaders(429, -1);
                exchange.close();
                return;
            }
            byte[] body = routes.get(exchange.getRequestURI().toString());
            if (body == null) body = modrinthBatch(exchange.getRequestURI());
            if (body == null && exchange.getRequestURI().getPath().equals("/modrinth/v2/version_files/update")) {
                body = modrinthUpdate(Json.MAPPER.readTree(Compat.readAllBytes(exchange.getRequestBody())));
            }
            String etag = body == null ? null : "\"" + FakeServer.hash("SHA-256", body) + "\"";
            if (body == null) {
                exchange.sendResponseHeaders(404, -1);
            } else if (etag.equals(exchange.getRequestHeaders().getFirst("If-None-Match"))) {
                exchange.sendResponseHeaders(304, -1);
            } else {
                exchange.getResponseHeaders().set("ETag", etag);
                if (exchange.getRequestMethod().equals("HEAD")) {
                    heads.incrementAndGet();
                    exchange.getResponseHeaders().set("Content-Length", String.valueOf(body.length));
                    exchange.sendResponseHeaders(200, -1);
                    exchange.close();
                    return;
                }
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
            }
            exchange.close();
        });
        server.start();
        base = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Modrinth's /projects and /versions: whichever of the ids have a route of their own; null for other paths. */
    private byte[] modrinthBatch(URI uri) {
        Matcher path = Pattern.compile("/modrinth/v2/(project|version)s").matcher(uri.getPath());
        if (!path.matches()) return null;
        List<String> found = new ArrayList<>();
        Matcher id = Pattern.compile("\"([^\"]+)\"").matcher(uri.getQuery());
        while (id.find()) {
            byte[] one = routes.get("/modrinth/v2/" + path.group(1) + "/" + id.group(1));
            if (one != null) found.add(new String(one, StandardCharsets.UTF_8));
        }
        return ("[" + String.join(",", found) + "]").getBytes(StandardCharsets.UTF_8);
    }

    /** Modrinth's /version_files/update: the newest fitting version of the project each file hash belongs to. */
    private byte[] modrinthUpdate(JsonNode query) throws IOException {
        List<JsonNode> versions = new ArrayList<>();
        for (Map.Entry<String, byte[]> r : routes.entrySet()) {
            if (r.getKey().startsWith("/modrinth/v2/version/")) versions.add(Json.MAPPER.readTree(r.getValue()));
        }
        Map<String, String> projects = new HashMap<>();
        for (JsonNode v : versions) {
            projects.put(v.path("files").path(0).path("hashes").path("sha512").asText(""), v.path("project_id").asText(""));
        }
        ObjectNode found = Json.MAPPER.createObjectNode();
        for (JsonNode hash : query.path("hashes")) {
            versions.stream().filter(v -> v.path("project_id").asText("").equals(projects.get(hash.asText(""))))
                    .filter(v -> overlap(v.path("loaders"), query.path("loaders")))
                    .filter(v -> overlap(v.path("game_versions"), query.path("game_versions")))
                    .filter(v -> !query.has("version_types") || overlap(Json.MAPPER.createArrayNode().add(v.path("version_type")),
                            query.path("version_types")))
                    .max(Comparator.comparing(v -> v.path("date_published").asText("")))
                    .ifPresent(v -> found.set(hash.asText(""), v));
        }
        return Json.string(found).getBytes(StandardCharsets.UTF_8);
    }

    private static boolean overlap(JsonNode a, JsonNode b) {
        return a.valueStream().anyMatch(x -> b.valueStream().anyMatch(x::equals));
    }

    Apis apis() {
        return new Apis(base + "/mojang", base + "/paper", base + "/purpur", base + "/fabric", base + "/quilt",
                base + "/neoforge", base + "/spigot", base + "/modrinth",
                base + "/hangar", base + "/cfwidget", base + "/github");
    }

    FakeApi bytes(String path, byte[] body) {
        routes.put(path, body);
        return this;
    }

    /** Serves fixtures/name with {base} and the given {key} → value pairs substituted. */
    FakeApi json(String path, String fixture, String... vars) {
        String text;
        try (InputStream in = FakeApi.class.getResourceAsStream("/fixtures/" + fixture)) {
            if (in == null) throw new IllegalArgumentException("no fixture " + fixture);
            text = new String(Compat.readAllBytes(in), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        text = text.replace("{base}", base);
        for (int i = 0; i < vars.length; i += 2) text = text.replace("{" + vars[i] + "}", vars[i + 1]);
        return bytes(path, text.getBytes(StandardCharsets.UTF_8));
    }

    /** The path Modrinth's client requests for a project's versions on a game version. */
    static String modrinthVersions(String projectId, String gameVersion) {
        return "/modrinth/v2/project/" + projectId + "/version?game_versions="
                + Http.enc("[\"" + gameVersion + "\"]");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
