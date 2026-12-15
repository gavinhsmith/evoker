package com.gavinhsmith.evoker;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;

/**
 * evoker.lock: exactly which files a pack resolves to. Written only by evoker. overrides are the pack's override
 * files, pack path (e.g. "overrides/config/a.toml") → sha256.
 */
record Lock(Game game, Server server, Map<String, Entry> content, Map<String, String> overrides) {
    static final String FILE = "evoker.lock";

    Lock {
        content = content == null ? new TreeMap<>() : new TreeMap<>(content);
        overrides = overrides == null || overrides.isEmpty() ? null : new TreeMap<>(overrides);
    }

    Lock(Game game, Server server, Map<String, Entry> content) {
        this(game, server, content, null);
    }

    /** The override files; never null. */
    Map<String, String> overrideFiles() {
        return overrides == null ? Map.of() : overrides;
    }

    static Lock empty() {
        return new Lock(null, null, null);
    }

    static Lock read(Path dir) {
        Path file = dir.resolve(FILE);
        if (!Files.exists(file)) return empty();
        try {
            return of(Json.MAPPER.readTree(file), file.toString());
        } catch (JacksonException e) {
            throw new EvokerException("invalid " + FILE + ": " + e.getOriginalMessage(), e);
        }
    }

    /** Parses an evoker.lock in any format evoker can fix; where names it in errors. */
    static Lock of(JsonNode json, String where) {
        try {
            return Json.MAPPER.treeToValue(DataFixer.fixPack(FILE, json, where), Lock.class);
        } catch (JacksonException e) {
            throw new EvokerException("invalid " + where + ": " + e.getOriginalMessage(), e);
        }
    }

    void write(Path dir) {
        DataFixer.write(dir.resolve(FILE), this);
    }

    /** The resolved game: exact loader build (null for vanilla). */
    record Game(String version, String loader, String build) {}

    /** The server jar or installer, when the pack has a server side. hash is null when upstream publishes none. */
    record Server(String url, String hash) {}

    /**
     * A resolved content entry. hash is {@code <algorithm>:<hex>}; sha1 is kept for resource packs only
     * (server.properties needs it). title / description are kept for optional entries only.
     */
    record Entry(String type, List<String> sides, Boolean optional, String title, String description,
                 String projectId, String versionId, String version, String url, String hash, String sha1,
                 List<String> requiredBy) {
        Entry withHash(String hash, String sha1) {
            return new Entry(type, sides, optional, title, description, projectId, versionId, version, url, hash, sha1,
                    requiredBy);
        }

        Entry withSides(List<String> sides) {
            return new Entry(type, sides, optional, title, description, projectId, versionId, version, url, hash, sha1,
                    requiredBy);
        }

        /** Optional entries keep their title and description, for asking players. */
        Entry withOptional(boolean optional) {
            return new Entry(type, sides, optional ? true : null, optional ? title : null, optional ? description : null,
                    projectId, versionId, version, url, hash, sha1, requiredBy);
        }

        /** An empty list is stored as null, so the lock omits it. */
        Entry withRequiredBy(List<String> requiredBy) {
            return new Entry(type, sides, optional, title, description, projectId, versionId, version, url, hash, sha1,
                    requiredBy == null || requiredBy.isEmpty() ? null : List.copyOf(requiredBy));
        }
    }
}
