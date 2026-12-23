package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.node.ArrayNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.function.UnaryOperator;

/** The game remembers selected resource packs and shaders by file name: carries that over when evoker renames one. */
final class GameOptions {
    private GameOptions() {}

    /** The file of an entry of this type in the game folder was called from, and is now called to. */
    static void renamed(Path game, String type, String from, String to) {
        try {
            if (type.equals("resourcepack")) {
                lines(game.resolve("options.txt"), StandardCharsets.UTF_8, line -> resourcePacks(line, from, to));
            } else if (type.equals("shaderpack")) {
                for (String file : new String[] {"iris.properties", "oculus.properties"}) {
                    lines(game.resolve("config").resolve(file), StandardCharsets.ISO_8859_1, line -> shader(line, from, to));
                }
                Path options = game.resolve("shaderpacks").resolve(from + ".txt"), moved = options.resolveSibling(to + ".txt");
                if (Files.exists(options) && !Files.exists(moved)) Files.move(options, moved);
            }
        } catch (IOException e) {
            Main.warn("cannot keep " + to + " selected in the game (" + e.getMessage() + "); select it again there");
        }
    }

    /** Rewrites file when change changes a line of it. */
    private static void lines(Path file, Charset charset, UnaryOperator<String> change) throws IOException {
        if (!Files.exists(file)) return;
        String text = new String(Files.readAllBytes(file), charset);
        StringBuilder out = new StringBuilder();
        for (String line : text.split("(?<=\n)")) {
            String content = line.replaceFirst("[\r\n]+$", "");
            out.append(change.apply(content)).append(line.substring(content.length()));
        }
        if (!out.toString().equals(text)) Files.write(file, out.toString().getBytes(charset));
    }

    /** {@code resourcePacks:["vanilla","file/Old.zip"]}; before Minecraft 1.13 without file/. */
    private static String resourcePacks(String line, String from, String to) {
        if (!line.matches("(resourcePacks|incompatibleResourcePacks):\\[.*")) return line;
        int colon = line.indexOf(':');
        try {
            ArrayNode packs = (ArrayNode) Json.MAPPER.readTree(line.substring(colon + 1));
            boolean changed = false;
            for (int i = 0; i < packs.size(); i++) {
                String pack = packs.get(i).asText("");
                if (!pack.equals("file/" + from) && !pack.equals(from)) continue;
                packs.set(i, packs.textNode(pack.substring(0, pack.length() - from.length()) + to));
                changed = true;
            }
            return changed ? line.substring(0, colon + 1) + Json.MAPPER.writer().without(
                    com.fasterxml.jackson.databind.SerializationFeature.INDENT_OUTPUT).writeValueAsString(packs) : line;
        } catch (IOException | ClassCastException e) {
            return line; // not what the game writes
        }
    }

    private static String shader(String line, String from, String to) {
        try {
            Properties property = new Properties();
            property.load(new StringReader(line));
            if (!from.equals(property.getProperty("shaderPack"))) return line;
            property.setProperty("shaderPack", to);
            ByteArrayOutputStream out = new ByteArrayOutputStream(); // a Writer would not escape other alphabets
            property.store(out, null); // a line with the date, then the property, escaped as Iris reads it
            for (String written : out.toString("ISO-8859-1").split("\\R")) {
                if (written.startsWith("shaderPack=")) return written;
            }
            return line;
        } catch (IOException | IllegalArgumentException e) {
            return line;
        }
    }
}
