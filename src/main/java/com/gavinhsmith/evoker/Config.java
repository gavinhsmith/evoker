package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * How evoker itself behaves: one server's settings (.evoker/config.json) or the user's. Never a pack, a server's
 * own configuration or a game's settings.
 */
final class Config {
    static final Map<String, JsonNode> SERVER = defaults("java", "java", "memory", "", "jvmArgs", listOf(), "syncOnStart", true);
    /** An empty instanceDir means Prism's usual folder; an empty channel, the kind of evoker this is (see SelfUpdate). */
    static final Map<String, JsonNode> USER = defaults("instanceDir", "", "channel", "");

    private final Path file;
    private final Map<String, JsonNode> defaults;
    private final String scope;

    private Config(Path file, Map<String, JsonNode> defaults, String scope) {
        this.file = file;
        this.defaults = defaults;
        this.scope = scope;
        DataFixer.upgrade(file.getParent());
    }

    static Config server(Path dir) {
        return new Config(dir.resolve(ServerFolder.STATE).resolve("config.json"), SERVER, "server");
    }

    static Config user() {
        return new Config(userDir().resolve("config.json"), USER, "user");
    }

    /** Where user settings live; the evoker.configDir system property overrides it (tests). */
    static Path userDir() {
        String override = System.getProperty("evoker.configDir");
        if (override != null) return Paths.get(override);
        String home = System.getProperty("user.home"), os = System.getProperty("os.name");
        if (os.startsWith("Windows")) {
            String appData = System.getenv("APPDATA");
            return (appData != null ? Paths.get(appData) : Paths.get(home, "AppData", "Roaming")).resolve("evoker");
        }
        if (os.startsWith("Mac")) return Paths.get(home, "Library", "Application Support", "evoker");
        String xdg = System.getenv("XDG_CONFIG_HOME");
        return (xdg != null && !xdg.isEmpty() ? Paths.get(xdg) : Paths.get(home, ".config")).resolve("evoker");
    }

    JsonNode get(String key) {
        check(key);
        JsonNode value = stored().get(key);
        return value != null ? value : defaults.get(key);
    }

    /** Was it set, or is it the default? */
    boolean isSet(String key) {
        check(key);
        return stored().has(key);
    }

    /** Back to the default. */
    void unset(String key) {
        check(key);
        ObjectNode stored = stored();
        stored.remove(key);
        DataFixer.write(file, stored);
    }

    String string(String key) {
        return get(key).asText("");
    }

    List<String> strings(String key) {
        List<String> list = new ArrayList<>();
        get(key).forEach(n -> list.add(n.asText("")));
        return list;
    }

    boolean bool(String key) {
        return get(key).asBoolean();
    }

    /** Sets key from what was typed: JSON for list and true/false settings, the text itself for the others. */
    void set(String key, String text) {
        check(key);
        if (key.equals("memory")) text = Jvm.checkMemory(text);
        if (key.equals("channel") && !text.equals("release") && !text.equals("beta")) {
            throw new EvokerException("channel is release or beta, not " + text);
        }
        JsonNode kind = defaults.get(key), value;
        if (kind.isTextual()) {
            value = Json.MAPPER.valueToTree(text);
        } else {
            try {
                value = Json.MAPPER.readTree(text);
            } catch (IOException e) {
                value = Json.MAPPER.valueToTree(text);
            }
            boolean fits = kind.isBoolean() ? value.isBoolean()
                    : value.isArray() && value.valueStream().allMatch(JsonNode::isTextual);
            if (!fits) {
                throw new EvokerException(key + " takes " + (kind.isBoolean() ? "true or false" : "a list like [\"-Xmx4G\"]")
                        + ", not " + text);
            }
        }
        ObjectNode stored = stored();
        stored.set(key, value);
        DataFixer.write(file, stored);
    }

    /** Which settings these are and where they are stored, e.g. "# server settings: /srv/mc/.evoker/config.json". */
    String where() {
        return "# " + scope + " settings: " + file.toAbsolutePath();
    }

    /** Every setting, one "key = value" per line. */
    String show() {
        StringBuilder out = new StringBuilder();
        defaults.keySet().forEach(key -> out.append(key).append(" = ").append(get(key)).append('\n'));
        return Compat.stripTrailing(out.toString());
    }

    private void check(String key) {
        if (!defaults.containsKey(key)) {
            throw new EvokerException("unknown " + scope + " setting " + key + "; one of " + defaults.keySet()
                    + (scope.equals("server") ? " (--user for your user settings)" : ""));
        }
    }

    private ObjectNode stored() {
        if (!Files.exists(file)) return Json.MAPPER.createObjectNode();
        try {
            return (ObjectNode) Json.MAPPER.readTree(file.toFile());
        } catch (IOException | ClassCastException e) {
            throw new EvokerException("invalid " + file + ": " + e.getMessage(), e);
        }
    }

    private static Map<String, JsonNode> defaults(Object... keyValues) {
        Map<String, JsonNode> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) map.put((String) keyValues[i], Json.MAPPER.valueToTree(keyValues[i + 1]));
        return map;
    }
}
