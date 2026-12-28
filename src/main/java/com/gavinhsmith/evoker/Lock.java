package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.mapOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.beans.ConstructorProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * evoker.lock: exactly which files a pack resolves to. Written only by evoker. overrides are the pack's override
 * files, pack path (e.g. "overrides/config/a.toml") → sha256.
 */
final class Lock extends Value {
    static final String FILE = "evoker.lock";

    private final Game game;
    private final Server server;
    private final Map<String, Entry> content;
    private final Map<String, String> overrides;

    @ConstructorProperties({"game", "server", "content", "overrides"})
    Lock(Game game, Server server, Map<String, Entry> content, Map<String, String> overrides) {
        content = content == null ? new TreeMap<>() : new TreeMap<>(content);
        overrides = overrides == null || overrides.isEmpty() ? null : new TreeMap<>(overrides);
        this.game = game;
        this.server = server;
        this.content = content;
        this.overrides = overrides;
    }

    Game game() {
        return game;
    }

    Server server() {
        return server;
    }

    Map<String, Entry> content() {
        return content;
    }

    Map<String, String> overrides() {
        return overrides;
    }

    @Override
    Object[] values() {
        return new Object[] {game, server, content, overrides};
    }

    Lock(Game game, Server server, Map<String, Entry> content) {
        this(game, server, content, null);
    }

    /** The override files; never null. */
    Map<String, String> overrideFiles() {
        return overrides == null ? mapOf() : overrides;
    }

    static Lock empty() {
        return new Lock(null, null, null);
    }

    static Lock read(Path dir) {
        Path file = dir.resolve(FILE);
        if (!Files.exists(file)) return empty();
        try {
            return of(Json.MAPPER.readTree(file.toFile()), file.toString());
        } catch (IOException e) {
            throw new EvokerException("invalid " + FILE + ": " + Json.message(e), e);
        }
    }

    /** Parses an evoker.lock in any format evoker can fix; where names it in errors. */
    static Lock of(JsonNode json, String where) {
        try {
            return Json.MAPPER.treeToValue(DataFixer.fixPack(FILE, json, where), Lock.class);
        } catch (IOException e) {
            throw new EvokerException("invalid " + where + ": " + Json.message(e), e);
        }
    }

    void write(Path dir) {
        DataFixer.write(dir.resolve(FILE), this);
    }

    /** The resolved game: exact loader build (null for vanilla). */
    static final class Game extends Value {
        private final String version;
        private final String loader;
        private final String build;

        /**
         * What a game version or loader build may be: 1.21.4, 25w14a, 0.19.5, 21.1.77-beta, 232. They come from the
         * pack's lock and end up in paths and installer arguments (NeoForge's @libraries/.../<build>/unix_args.txt).
         */
        private static final java.util.regex.Pattern SAFE = java.util.regex.Pattern.compile("[A-Za-z0-9][A-Za-z0-9._+-]{0,63}");

        @ConstructorProperties({"version", "loader", "build"})
        Game(String version, String loader, String build) {
            if (version != null && !SAFE.matcher(version).matches()) throw new EvokerException("\"" + version + "\" isn't a game version");
            if (build != null && !SAFE.matcher(build).matches()) throw new EvokerException("\"" + build + "\" isn't a " + loader + " build");
            this.version = version;
            this.loader = loader;
            this.build = build;
        }

        String version() {
            return version;
        }

        String loader() {
            return loader;
        }

        String build() {
            return build;
        }

        @Override
        Object[] values() {
            return new Object[] {version, loader, build};
        }
    }

    /** The server jar or installer, when the pack has a server side. hash is null when upstream publishes none. */
    static final class Server extends Value {
        private final String url;
        private final String hash;

        @ConstructorProperties({"url", "hash"})
        Server(String url, String hash) {
            this.url = url;
            this.hash = hash;
        }

        String url() {
            return url;
        }

        String hash() {
            return hash;
        }

        @Override
        Object[] values() {
            return new Object[] {url, hash};
        }
    }

    /**
     * A resolved content entry. hash is {@code <algorithm>:<hex>}; sha1 is kept for resource packs only
     * (server.properties needs it). group, title and description are kept for optional entries only.
     */
    static final class Entry extends Value {
        private final String type;
        private final List<String> sides;
        private final Boolean optional;
        private final String group;
        private final String title;
        private final String description;
        private final String projectId;
        private final String versionId;
        private final String version;
        private final String url;
        private final String hash;
        private final String sha1;
        private final List<String> requiredBy;

        @ConstructorProperties({"type", "sides", "optional", "group", "title", "description", "projectId", "versionId",
                "version", "url", "hash", "sha1", "requiredBy"})
        Entry(String type, List<String> sides, Boolean optional, String group, String title, String description, String projectId,
                String versionId, String version, String url, String hash, String sha1, List<String> requiredBy) {
            this.type = type;
            this.sides = sides;
            this.optional = optional;
            this.group = group;
            this.title = title;
            this.description = description;
            this.projectId = projectId;
            this.versionId = versionId;
            this.version = version;
            this.url = url;
            this.hash = hash;
            this.sha1 = sha1;
            this.requiredBy = requiredBy;
        }

        Entry(String type, List<String> sides, Boolean optional, String title, String description, String projectId,
                String versionId, String version, String url, String hash, String sha1, List<String> requiredBy) {
            this(type, sides, optional, null, title, description, projectId, versionId, version, url, hash, sha1, requiredBy);
        }

        String type() {
            return type;
        }

        List<String> sides() {
            return sides;
        }

        Boolean optional() {
            return optional;
        }

        /** Optional entries of the same group are one choice; null for one that is its own. */
        String group() {
            return group;
        }

        String title() {
            return title;
        }

        String description() {
            return description;
        }

        String projectId() {
            return projectId;
        }

        String versionId() {
            return versionId;
        }

        String version() {
            return version;
        }

        String url() {
            return url;
        }

        String hash() {
            return hash;
        }

        String sha1() {
            return sha1;
        }

        List<String> requiredBy() {
            return requiredBy;
        }

        @Override
        Object[] values() {
            return new Object[] {type, sides, optional, group, title, description, projectId, versionId, version, url, hash,
                    sha1, requiredBy};
        }

        Entry withHash(String hash, String sha1) {
            return new Entry(type, sides, optional, group, title, description, projectId, versionId, version, url, hash, sha1,
                    requiredBy);
        }

        Entry withSides(List<String> sides) {
            return new Entry(type, sides, optional, group, title, description, projectId, versionId, version, url, hash, sha1,
                    requiredBy);
        }

        /** Optional entries keep their title and description, for asking players. */
        Entry withOptional(boolean optional, String group) {
            return new Entry(type, sides, optional ? true : null, optional ? group : null, optional ? title : null,
                    optional ? description : null, projectId, versionId, version, url, hash, sha1, requiredBy);
        }

        /** An empty list is stored as null, so the lock omits it. */
        Entry withRequiredBy(List<String> requiredBy) {
            return new Entry(type, sides, optional, group, title, description, projectId, versionId, version, url, hash, sha1,
                    requiredBy == null || requiredBy.isEmpty() ? null : Compat.copyOf(requiredBy));
        }
    }
}
