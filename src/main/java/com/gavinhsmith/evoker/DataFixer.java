package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Brings evoker's files from older formats to the current ones. There are two numbers, each going up only when its
 * own files change shape:
 * <ul>
 * <li>the pack format, "format" in a pack's evoker.json and evoker.lock (also kept in .evoker/); a file without one is
 * in evoker 0.6.0's format (0);
 * <li>the config format, "configFormat" in evoker's own files: a server's or an instance's .evoker/ state and
 * config.json, the user's config.json. Until 0.14.0 those carried the pack format; a file without a configFormat is 0.
 * </ul>
 * Each fixer takes one format to the next.
 * <p>
 * A file from a newer evoker is refused, pointing at the download. A pack in an older format is fixed in memory when
 * it is read, with a warning to run evoker migrate ({@link #upgrade} on the pack folder). evoker's own state (a
 * server's or an instance's .evoker/, the user's config) is upgraded without asking, when it is opened.
 */
final class DataFixer {
    /** The files that carry the pack format; every other file evoker writes for itself carries the config format. */
    static final List<String> PACK_FILES = listOf(Manifest.FILE, Lock.FILE);

    /** The files upgrade looks at: a pack's (also kept in .evoker/), and the state in .evoker/ and config.json. */
    static final List<String> FILES = listOf(Manifest.FILE, Lock.FILE, "source.json", "installed.json", "options.json",
            Pack.ZIP_STATE, PrismInstance.SELF_UPDATE, "config.json");

    /**
     * FIXERS.get(n) takes a pack file (its name, its JSON) from format n to n + 1, in place. Add one, and bump nothing
     * else: FORMAT is their count.
     */
    private static final List<BiConsumer<String, ObjectNode>> FIXERS = listOf(
            // 0.6.0 → 1: the shared format number replaces evoker.lock's lockVersion.
            (name, json) -> {
                if (!name.equals(Lock.FILE)) return;
                if (json.path("lockVersion").asInt(1) < 2) {
                    throw new EvokerException(Lock.FILE + " is from evoker 0.3 or older; start the pack again with evoker create");
                }
                json.remove("lockVersion");
            },
            // 1 → 2: evoker.json entries may say "force" (add --force). Nothing to change; the new number keeps
            // 0.7.0 from rewriting a pack and silently dropping the key it doesn't know.
            (name, json) -> { },
            // 2 → 3: optional entries may have a "group" (add --group), entries an "exclude" (add --exclude).
            // evoker.json a "jvm", a server's config.json a "memory". Nothing to change; 0.9.0 would drop them.
            (name, json) -> { },
            // 3 → 4: evoker.json may have an "author" and a "description". Nothing to change; 0.11.1 would drop them.
            (name, json) -> { }
            // (Format 5 is skipped: see BETA_FIVE. The next fixer, 4 → 5, changes nothing, and the one after it is 5 → 6.)
    );

    /** The pack format. */
    static final int FORMAT = FIXERS.size();

    /** CONFIG_FIXERS.get(n) takes one of evoker's own files from config format n to n + 1, in place. */
    private static final List<BiConsumer<String, ObjectNode>> CONFIG_FIXERS = listOf(
            // 0 → 1 (0.14.0): its own number, so the pack format follows only the pack. The shared number it had goes.
            (name, json) -> json.remove("format"));

    /** The config format. */
    static final int CONFIG_FORMAT = CONFIG_FIXERS.size();

    /** The JSON Schema of this format's evoker.json, which evoker.json names so that editors can help write it. */
    static final String SCHEMA = "https://raw.githubusercontent.com/gavinhsmith/evoker/release/schema/evoker-" + FORMAT + ".json";

    /** The evoker version that introduced each format: SINCE.get(n) for format n. Add one with every fixer. */
    static final List<String> SINCE = listOf("0.6.0", "0.7.0", "0.8.0", "0.10.0", "0.12.0");

    /**
     * Betas 0.14.0-beta.3 to beta.8 wrote pack format 5 for what is format 4: the number was shared then, and they
     * added a "channel" to evoker's own settings. Read as 4, while that is the current format; so the next pack format
     * change makes it 6.
     */
    static final int BETA_FIVE = 5;

    /** A file from a newer evoker than this one: updating evoker is the fix. */
    static final class NewerFormat extends EvokerException {
        NewerFormat(String message) {
            super(message);
        }
    }

    /** Packs already warned about in this run, by folder or URL. */
    private static final Set<String> warned = new HashSet<>();

    private DataFixer() {}

    /** json (a file called name) in the current format, stamped with it; refuses a file from a newer evoker. */
    static ObjectNode fix(String name, JsonNode json) {
        return fix(name, json, name);
    }

    /** fix, naming the file as where (a path or URL) in errors. */
    private static ObjectNode fix(String name, JsonNode json, String where) {
        if (!(json instanceof ObjectNode)) throw new EvokerException("invalid " + where + ": not a JSON object");
        ObjectNode object = (ObjectNode) json;
        boolean pack = PACK_FILES.contains(name);
        String key = pack ? "format" : "configFormat";
        int current = pack ? FORMAT : CONFIG_FORMAT;
        int format = object.path(key).asInt(0);
        if (pack && format == BETA_FIVE && FORMAT == 4) format = 4;
        if (format > current) {
            throw new NewerFormat(where + " was written by a newer evoker (" + (pack ? "format " : "config format ") + format
                    + "; evoker " + Main.VERSION + " reads up to " + current + "). Download the newest evoker: " + SelfUpdate.DOWNLOAD);
        }
        ObjectNode fixed = object.deepCopy();
        for (int n = format; n < current; n++) (pack ? FIXERS : CONFIG_FIXERS).get(n).accept(name, fixed);
        return stamp(name, fixed);
    }

    /**
     * fix, for a pack file at where (a path or URL): a pack in an older format is warned about once per run, with
     * the command that migrates it.
     */
    static ObjectNode fixPack(String name, JsonNode json, String where) {
        ObjectNode fixed = fix(name, json, where);
        int format = json.path("format").asInt(0);
        String pack = where.endsWith(name) ? where.substring(0, where.length() - name.length()) : where;
        if (format == BETA_FIVE && FORMAT == 4 && warned.add(pack)) {
            boolean remote = pack.startsWith("http://") || pack.startsWith("https://");
            Main.warn("the pack " + (remote ? "at " : "in ") + pack + " was written by a beta of evoker 0.14.0 (format 5), which "
                    + "evoker 0.13.0 and older can't read; " + (remote ? "its author can fix that by running evoker migrate in the pack folder"
                    : "fix that by running evoker migrate in that folder"));
        } else if (format < FORMAT && warned.add(pack)) {
            boolean remote = pack.startsWith("http://") || pack.startsWith("https://");
            Main.warn("the pack " + (remote ? "at " : "in ") + pack + " is in evoker " + SINCE.get(format) + "'s format; "
                    + (remote ? "its author can update it by running evoker migrate in the pack folder"
                    : "update it to evoker " + SINCE.get(FORMAT) + "'s by running evoker migrate in that folder"));
        }
        return fixed;
    }

    /** Writes value (a record or JSON object) as file, stamped with the current format. */
    static void write(Path file, Object value) {
        Json.write(file, stamp(file.getFileName().toString(), Json.MAPPER.valueToTree(value)));
    }

    /** value (evoker's own state, not a pack's evoker.json) as JSON, stamped with the current config format. */
    static ObjectNode stamped(Object value) {
        return stamp("", Json.MAPPER.valueToTree(value));
    }

    /** Whether json (a file called name) isn't in its current format, so upgrade rewrites it. */
    private static boolean outdated(String name, JsonNode json) {
        if (PACK_FILES.contains(name)) return json.path("format").asInt(0) != FORMAT;
        return json.path("configFormat").asInt(0) != CONFIG_FORMAT || json.has("format");
    }

    /** Rewrites, in the current format, every evoker file in folder that is in an older one; returns their names. */
    static List<String> upgrade(Path folder) {
        List<String> upgraded = new ArrayList<>();
        for (String name : FILES) {
            Path file = folder.resolve(name);
            if (!Files.isRegularFile(file)) continue;
            JsonNode json;
            try {
                json = Json.MAPPER.readTree(file.toFile());
            } catch (IOException e) {
                throw new EvokerException("invalid " + file + ": " + Json.message(e), e);
            }
            if (outdated(name, json)) {
                Json.write(file, fix(name, json, file.toString()));
                upgraded.add(name);
            }
        }
        return upgraded;
    }

    /**
     * json (a file called name) with its current format first, after evoker.json's schema: the pack format for a
     * pack's files, the config format for the rest.
     */
    private static ObjectNode stamp(String name, ObjectNode json) {
        ObjectNode stamped = Json.MAPPER.createObjectNode();
        boolean pack = PACK_FILES.contains(name);
        if (name.equals(Manifest.FILE)) stamped.put("$schema", SCHEMA);
        if (pack) stamped.put("format", FORMAT);
        else stamped.put("configFormat", CONFIG_FORMAT);
        json.properties().forEach(e -> {
            String key = e.getKey();
            if (!key.equals("format") && !key.equals("configFormat") && !key.equals("$schema")) stamped.set(key, e.getValue());
        });
        return stamped;
    }
}
