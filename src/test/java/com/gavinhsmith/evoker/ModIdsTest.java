package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ModIdsTest {
    @TempDir
    Path mods;

    private Path jar(String name, Map<String, String> files) throws IOException {
        Path jar = mods.resolve(name);
        try (OutputStream out = Files.newOutputStream(jar); ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> f : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(f.getKey()));
                zip.write(f.getValue().getBytes(StandardCharsets.UTF_8));
            }
        }
        return jar;
    }

    @Test
    void readsTheLoadersOwnFile() throws IOException {
        Path jar = jar("a.jar", mapOf("fabric.mod.json", "{\"id\": \"fab\"}", "quilt.mod.json", "{\"quilt_loader\": {\"id\": \"quil\"}}",
                "META-INF/neoforge.mods.toml", "modLoader = \"javafml\"\n[[mods]]\nmodId = \"one\" #mandatory\n[[mods]]\nmodId=\"two\"\n"
                        + "[[dependencies.one]]\nmodId = \"neoforge\"\n"));
        assertEquals(listOf("fab"), ModIds.of(jar, "fabric"));
        assertEquals(listOf("quil"), ModIds.of(jar, "quilt"));
        assertEquals(listOf("one", "two"), ModIds.of(jar, "neoforge"));
        assertEquals(listOf(), ModIds.of(jar, "paper"));
        assertEquals(listOf("fab"), ModIds.of(jar("b.jar", mapOf("fabric.mod.json", "{\"id\": \"fab\"}")), "quilt"));
        assertEquals(listOf("old"), ModIds.of(jar("c.jar", mapOf("META-INF/mods.toml", "[[mods]]\nmodId=\"old\"")), "neoforge"));
        assertEquals(listOf("f"), ModIds.of(jar("f.jar", mapOf("fabric.mod.json", "{\"description\": \"two\nlines\", \"id\": \"f\"}")), "fabric"));
        assertEquals(listOf(), ModIds.of(jar("d.jar", mapOf("fabric.mod.json", "{broken")), "fabric"));
        assertEquals(listOf(), ModIds.of(Files.write(mods.resolve("e.jar"), new byte[] {1}), "fabric"));
    }

    @Test
    void warnsAboutTheSameModTwice() throws IOException {
        jar("modrinth-A.jar", mapOf("fabric.mod.json", "{\"id\": \"tacz\"}"));
        jar("mine.jar", mapOf("fabric.mod.json", "{\"id\": \"tacz\"}"));
        jar("other.jar", mapOf("fabric.mod.json", "{\"id\": \"other\"}"));

        String err = Output.err(() -> ModIds.warnAboutDuplicates(mods, "fabric", mapOf("modrinth-A.jar", "modrinth:tacz")));

        assertTrue(err.contains("mods/mine.jar and modrinth:tacz are the same mod (tacz)"), err);
        assertEquals(1, err.trim().split("\n").length, err);
        assertEquals("", Output.err(() -> ModIds.warnAboutDuplicates(mods, "neoforge", mapOf())));
    }
}
