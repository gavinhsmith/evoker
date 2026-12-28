package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.JsonNode;
import java.beans.ConstructorProperties;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** evoker.json: a pack, as its author describes it. */
final class Manifest extends Value {
    static final String FILE = "evoker.json";
    static final List<String> SIDES = listOf("client", "server", "both");
    static final List<String> LOADERS = listOf("vanilla", "fabric", "quilt", "neoforge", "paper", "purpur", "spigot");
    static final List<String> TYPES = listOf("mod", "plugin", "datapack", "resourcepack", "shaderpack");

    private final String name;
    private final String author;
    private final String description;
    private final String side;
    private final Game game;
    private final Jvm jvm;
    private final Map<String, Content> content;

    @ConstructorProperties({"name", "author", "description", "side", "game", "jvm", "content"})
    Manifest(String name, String author, String description, String side, Game game, Jvm jvm, Map<String, Content> content) {
        if (name == null || name.trim().isEmpty()) throw new EvokerException(FILE + " is missing \"name\"");
        side = checkSide(side, "\"side\"");
        if (side == null) throw new EvokerException(FILE + " is missing \"side\" (client, server or both)");
        if (game == null) throw new EvokerException(FILE + " is missing \"game\"");
        Map<String, Content> normalized = new LinkedHashMap<>();
        if (content != null) content.forEach((k, v) -> normalized.put(key(k), v));
        content = normalized;
        this.name = name;
        this.author = line(author);
        this.description = line(description);
        this.side = side;
        this.game = game;
        this.jvm = jvm == null || jvm.client() == null && jvm.server() == null ? null : jvm;
        this.content = content;
    }

    Manifest(String name, String side, Game game, Map<String, Content> content) {
        this(name, null, null, side, game, null, content);
    }

    /** Text on one line, or null if there is none. */
    private static String line(String text) {
        return text == null || text.trim().isEmpty() ? null : text.trim().replaceAll("\\s+", " ");
    }

    String name() {
        return name;
    }

    /** Who made the pack, or null. */
    String author() {
        return author;
    }

    /** What the pack is, in a sentence or two, or null. */
    String description() {
        return description;
    }

    String side() {
        return side;
    }

    Game game() {
        return game;
    }

    /** The author's suggestions for running the game, or null. */
    Jvm jvm() {
        return jvm;
    }

    Map<String, Content> content() {
        return content;
    }

    @Override
    Object[] values() {
        return new Object[] {name, author, description, side, game, jvm, content};
    }

    /** "sodium" means "modrinth:sodium". */
    static String key(String key) {
        return key.contains(":") ? key : "modrinth:" + key;
    }

    /** The sides this pack is installed on. */
    List<String> sides() {
        return sides(side);
    }

    /** "both" → [client, server]. */
    static List<String> sides(String side) {
        return side.equals("both") ? listOf("client", "server") : listOf(side);
    }

    /** The sides in both a and b, client first. */
    static List<String> sides(Collection<String> a, Collection<String> b) {
        return listOf("client", "server").stream().filter(s -> a.contains(s) && b.contains(s)).collect(Collectors.toList());
    }

    /** Where a type of content runs, or null for mods (which say so themselves). */
    static List<String> defaultSides(String type) {
        switch (type) {
            case "plugin":
            case "datapack":
                return listOf("server");
            case "resourcepack":
            case "shaderpack":
                return listOf("client");
            default:
                return null;
        }
    }

    static String checkSide(String side, String what) {
        if (side != null && !SIDES.contains(side)) throw new EvokerException(what + " must be client, server or both, not " + side);
        return side;
    }

    static String checkType(String type) {
        if (type != null && !TYPES.contains(type)) throw new EvokerException("unknown type " + type + "; one of " + TYPES);
        return type;
    }

    static Manifest read(Path dir) {
        Path file = dir.resolve(FILE);
        if (!Files.exists(file)) throw new EvokerException("no " + FILE + " in " + dir + " (run evoker create)");
        try {
            return of(Json.MAPPER.readTree(file.toFile()), file.toString());
        } catch (IOException e) {
            throw new EvokerException("invalid " + FILE + ": " + Json.message(e), e);
        }
    }

    /** Parses an evoker.json in any format evoker can fix; where names it in errors. */
    static Manifest of(JsonNode json, String where) {
        try {
            return Json.MAPPER.treeToValue(DataFixer.fixPack(FILE, json, where), Manifest.class);
        } catch (IOException e) {
            Throwable cause = e.getCause() instanceof EvokerException ? e.getCause() : e;
            throw new EvokerException("invalid " + where + ": " + cause.getMessage(), e);
        }
    }

    Manifest withAbout(String author, String description) {
        return new Manifest(name, author, description, side, game, jvm, content);
    }

    Manifest withContent(Map<String, Content> content) {
        return new Manifest(name, author, description, side, game, jvm, content);
    }

    Manifest withJvm(Jvm jvm) {
        return new Manifest(name, author, description, side, game, jvm, content);
    }

    Manifest withGame(Game game) {
        return new Manifest(name, author, description, side, game, jvm, content);
    }

    void write(Path dir) {
        DataFixer.write(dir.resolve(FILE), this);
    }

    static final class Game extends Value {
        private final String version;
        private final String loader;
        private final String build;

        @ConstructorProperties({"version", "loader", "build"})
        Game(String version, String loader, String build) {
            if (version == null || loader == null) throw new EvokerException("game needs \"version\" and \"loader\"");
            loader = loader.toLowerCase();
            if (!LOADERS.contains(loader)) throw new EvokerException("unknown loader " + loader + "; one of " + LOADERS);
            if (build == null) build = "latest";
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

    /**
     * A content entry: a version ("latest" or pinned) plus optional settings; url entries have a url instead. force
     * (add --force): its dependencies that can't be resolved are left out, with a warning, instead of failing.
     * group: optional entries of the same group are one choice for players, shown by that name.
     * exclude: keys of dependencies this entry says it needs, but that aren't installed for it.
     */
    static final class Content extends Value {
        private final String version;
        private final String side;
        private final Boolean optional;
        private final String type;
        private final String url;
        private final Boolean force;
        private final String group;
        private final List<String> exclude;

        Content(String version, String side, Boolean optional, String type, String url, Boolean force, String group,
                List<String> exclude) {
            checkSide(side, "side");
            checkType(type);
            if (group != null) {
                group = group.trim();
                if (group.isEmpty()) throw new EvokerException("a group needs a name");
                optional = true;
            }
            if (Boolean.FALSE.equals(optional)) optional = null;
            if (Boolean.FALSE.equals(force)) force = null;
            this.version = version;
            this.side = side;
            this.optional = optional;
            this.type = type;
            this.url = url;
            this.force = force;
            this.group = group;
            this.exclude = exclude == null ? listOf() : exclude.stream().map(Manifest::key).distinct().collect(Collectors.toList());
        }

        String version() {
            return version;
        }

        String side() {
            return side;
        }

        Boolean optional() {
            return optional;
        }

        String type() {
            return type;
        }

        String url() {
            return url;
        }

        Boolean force() {
            return force;
        }

        String group() {
            return group;
        }

        List<String> exclude() {
            return exclude;
        }

        @Override
        Object[] values() {
            return new Object[] {version, side, optional, type, url, force, group, exclude};
        }

        Content(String version, String side, Boolean optional, String type, String url) {
            this(version, side, optional, type, url, null);
        }

        Content(String version, String side, Boolean optional, String type, String url, Boolean force) {
            this(version, side, optional, type, url, force, null, null);
        }

        static Content of(String version) {
            return new Content(version, null, null, null, null);
        }

        boolean forced() {
            return Boolean.TRUE.equals(force);
        }

        boolean pinned() {
            return url == null && !"latest".equals(version);
        }

        boolean isOptional() {
            return Boolean.TRUE.equals(optional);
        }

        Content withVersion(String version) {
            return new Content(version, side, optional, type, url, force, group, exclude);
        }

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        static Content of(JsonNode node) {
            if (node.isTextual()) return of(node.asText(""));
            return new Content(node.path("version").asText(null), node.path("side").asText(null),
                    node.path("optional").asBoolean(false), node.path("type").asText(null),
                    node.path("url").asText(null), node.path("force").asBoolean(false),
                    node.path("group").asText(null), strings(node.path("exclude")));
        }

        private static List<String> strings(JsonNode list) {
            if (list.isMissingNode()) return null;
            List<String> strings = new ArrayList<>();
            for (JsonNode s : list) strings.add(s.asText(""));
            if (!list.isArray() || strings.contains("")) throw new EvokerException("\"exclude\" must be a list of entries");
            return strings;
        }

        /** Just the version when nothing else is set. */
        @JsonValue
        Object json() {
            if (side == null && optional == null && type == null && url == null && force == null && exclude.isEmpty()) return version;
            Map<String, Object> map = new LinkedHashMap<>();
            if (version != null) map.put("version", version);
            if (side != null) map.put("side", side);
            if (optional != null) map.put("optional", true);
            if (group != null) map.put("group", group);
            if (type != null) map.put("type", type);
            if (url != null) map.put("url", url);
            if (force != null) map.put("force", true);
            if (!exclude.isEmpty()) map.put("exclude", exclude);
            return map;
        }
    }
}
