package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** The ids mods declare inside their jars, to notice two builds of the same mod in one mods folder. */
final class ModIds {
    /** Loaders accept line breaks inside strings, and some mods' descriptions have them. */
    private static final ObjectReader JSON = Json.MAPPER.reader().with(JsonReadFeature.ALLOW_UNESCAPED_CONTROL_CHARS);

    private ModIds() {}

    /** Warns about jars in mods with the same mod id. keys: the entry each file evoker installed belongs to. */
    static void warnAboutDuplicates(Path mods, String loader, Map<String, String> keys) {
        if (!Files.isDirectory(mods)) return;
        Map<String, List<String>> byId = new TreeMap<>();
        try (Stream<Path> files = Files.list(mods)) {
            for (Path jar : files.filter(f -> f.toString().endsWith(".jar")).sorted().collect(Collectors.toList())) {
                String name = jar.getFileName().toString();
                for (String id : of(jar, loader)) {
                    byId.computeIfAbsent(id, k -> new ArrayList<>()).add(keys.getOrDefault(name, "mods/" + name));
                }
            }
        } catch (IOException e) {
            Main.warn("cannot look for duplicate mods in " + mods + ": " + e.getMessage());
        }
        byId.forEach((id, jars) -> {
            if (jars.size() > 1) {
                Main.warn(String.join(" and ", jars) + " are the same mod (" + id + "), which can stop the game from starting;"
                        + " the pack should have one of them (\"exclude\" leaves out a dependency)");
            }
        });
    }

    /** The ids of the mods in a jar for a loader; none if it isn't readable, which is for the loader to complain about. */
    static List<String> of(Path jar, String loader) {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            switch (loader) {
                case "quilt": {
                    String id = read(zip, "quilt.mod.json").path("quilt_loader").path("id").asText("");
                    if (!id.isEmpty()) return listOf(id);
                }
                // fall through: Quilt runs Fabric's mods too
                case "fabric": {
                    String id = read(zip, "fabric.mod.json").path("id").asText("");
                    return id.isEmpty() ? listOf() : listOf(id);
                }
                case "neoforge": {
                    JsonNode toml = read(zip, "META-INF/neoforge.mods.toml");
                    if (toml.isMissingNode()) toml = read(zip, "META-INF/mods.toml"); // before 1.20.5
                    return toml.path("mods").valueStream().map(m -> m.path("modId").asText(""))
                            .filter(id -> !id.isEmpty()).distinct().collect(Collectors.toList());
                }
                default:
                    return listOf();
            }
        } catch (IOException e) {
            return listOf();
        }
    }

    private static JsonNode read(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        if (entry == null) return Json.MAPPER.missingNode();
        try (InputStream in = zip.getInputStream(entry)) {
            return name.endsWith(".toml") ? Packwiz.TOML.readTree(in) : JSON.readTree(in);
        }
    }
}
