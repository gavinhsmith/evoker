package com.gavinhsmith.evoker;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.BiConsumer;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Brings evoker's files from older formats to the current one. Every file evoker writes for itself carries the same
 * "format" number; a file without one is in evoker 0.6.0's format (0). Each fixer takes one format to the next.
 * <p>
 * A file from a newer evoker is refused. Files evoker owns (a pack folder's, a server's or an instance's .evoker/,
 * the user's config) are rewritten in the current format by {@link #upgrade}; a pack fetched from elsewhere is only
 * fixed in memory, when it is read.
 */
final class DataFixer {
    /** The files that carry a format: a pack's (also kept in .evoker/), and the state in .evoker/ and config.json. */
    static final List<String> FILES = List.of(Manifest.FILE, Lock.FILE, "source.json", "installed.json", "options.json",
            Pack.ZIP_STATE, "config.json");

    /**
     * FIXERS.get(n) takes a file (its name, its JSON) from format n to n + 1, in place. Add one, and bump nothing
     * else: FORMAT is their count.
     */
    private static final List<BiConsumer<String, ObjectNode>> FIXERS = List.of(
            // 0.6.0 → 1: the shared format number replaces evoker.lock's lockVersion.
            (name, json) -> {
                if (!name.equals(Lock.FILE)) return;
                if (json.path("lockVersion").asInt(1) < 2) {
                    throw new EvokerException(Lock.FILE + " is from evoker 0.3 or older; start the pack again with evoker create");
                }
                json.remove("lockVersion");
            });

    static final int FORMAT = FIXERS.size();

    private DataFixer() {}

    /** json (a file called name) in the current format, "format" first; refuses a file from a newer evoker. */
    static ObjectNode fix(String name, JsonNode json) {
        if (!(json instanceof ObjectNode object)) throw new EvokerException("invalid " + name + ": not a JSON object");
        int format = object.path("format").asInt(0);
        if (format > FORMAT) {
            throw new EvokerException(name + " was written by a newer evoker (format " + format + "); update evoker");
        }
        ObjectNode fixed = object.deepCopy();
        for (int n = format; n < FORMAT; n++) FIXERS.get(n).accept(name, fixed);
        return stamp(fixed);
    }

    /** Writes value (a record or JSON object) as file, stamped with the current format. */
    static void write(Path file, Object value) {
        Json.write(file, stamp(Json.MAPPER.valueToTree(value)));
    }

    /** Rewrites, in the current format, every evoker file in folder that is in an older one. */
    static void upgrade(Path folder) {
        for (String name : FILES) {
            Path file = folder.resolve(name);
            if (!Files.isRegularFile(file)) continue;
            JsonNode json;
            try {
                json = Json.MAPPER.readTree(file);
            } catch (JacksonException e) {
                throw new EvokerException("invalid " + file + ": " + e.getOriginalMessage(), e);
            }
            if (json.path("format").asInt(0) != FORMAT) Json.write(file, fix(name, json));
        }
    }

    private static ObjectNode stamp(ObjectNode json) {
        ObjectNode stamped = Json.MAPPER.createObjectNode().put("format", FORMAT);
        json.properties().forEach(e -> {
            if (!e.getKey().equals("format")) stamped.set(e.getKey(), e.getValue());
        });
        return stamped;
    }
}
