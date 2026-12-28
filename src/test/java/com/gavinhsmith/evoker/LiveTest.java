package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Optional;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Hits the real upstream APIs to catch drift. Run with: ./mvnw verify -Plive */
@Tag("live")
class LiveTest {
    final Server server = new Server(new Http(), Apis.DEFAULT);

    @ParameterizedTest
    @ValueSource(strings = {"vanilla", "paper", "purpur", "fabric", "quilt", "neoforge", "spigot"})
    void resolvesEveryLoader(String loader) {
        Server.Resolved resolved = server.resolve(new Manifest.Game("1.21.4", loader, null));
        assertTrue(resolved.url().startsWith("https://"), resolved.url());
        if (!loader.equals("vanilla")) assertNotNull(resolved.build());
    }

    final Modrinth modrinth = new Modrinth(new Http(), Apis.DEFAULT.modrinth());

    @Test
    void modrinthModWithRequiredDependency() {
        // Mod Menu requires Fabric API (P7dR8mSH)
        Source.Resolution r = modrinth.resolve("modmenu", Manifest.Content.of("latest"), null, new Manifest.Game("1.21.4", "fabric", null));
        assertEquals("mod", r.entry().type());
        assertTrue(r.dependencies().contains(new Source.Dependency("P7dR8mSH", null, false)), r.dependencies().toString());
    }

    @Test
    void hangarPlugin() {
        Source.Resolution r = new Hangar(new Http(), Apis.DEFAULT.hangar()).resolve("ViaVersion",
                Manifest.Content.of("latest"), null, new Manifest.Game("1.21.4", "paper", null));
        assertEquals("plugin", r.entry().type());
        assertTrue(r.entry().url().startsWith("https://"), r.entry().url());
    }

    @Test
    void curseforgeFile() {
        CurseForge.Found found = new CurseForge(new Http(), Apis.DEFAULT.cfwidget()).find("sodium", null,
                new Manifest.Game("1.21.4", "fabric", null));
        assertEquals("mod", found.type());
        assertTrue(found.page().startsWith("https://www.curseforge.com/minecraft/mc-mods/sodium/files/"), found.page());
    }

    @Test
    void modrinthPluginAndResourcePack() {
        Manifest.Game paper = new Manifest.Game("1.21.4", "paper", null);
        assertEquals("plugin", modrinth.resolve("luckperms", Manifest.Content.of("latest"), null, paper).entry().type());
        assertEquals("resourcepack", modrinth.resolve("faithful-32x", Manifest.Content.of("latest"), null, paper).entry().type());
    }

    @Test
    void githubPublishesTheNewestEvokerJar() {
        JsonNode release = new Http().json(Apis.DEFAULT.github() + SelfUpdate.RELEASE);
        assertTrue(release.path("tag_name").asText("").matches("v\\d+\\.\\d+\\.\\d+"), release.path("tag_name").asText(""));
        Optional<JsonNode> jar = release.path("assets").valueStream().filter(a -> a.path("name").asText("").equals("evoker.jar")).findFirst();
        assertTrue(jar.isPresent(), "no evoker.jar asset");
        assertTrue(jar.get().path("browser_download_url").asText("").startsWith("https://"));
        assertTrue(jar.get().path("digest").asText("").startsWith("sha256:"), "GitHub's digest field");
    }
}
