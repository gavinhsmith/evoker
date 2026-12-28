package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

/**
 * Finds the file of a CurseForge project that fits a pack, through CFWidget (https://cfwidget.com), for its author to
 * get by hand. Not a Source: CFWidget has no downloads, hashes or dependencies, and doesn't say which authors turned
 * off downloads by other programs.
 */
final class CurseForge {
    private final Http http;
    private final String api;

    CurseForge(Http http, String base) {
        this.http = http;
        this.api = base;
    }

    /** A file, and the page to download it from. sides is null when CurseForge doesn't say where it runs. */
    static final class Found extends Value {
        private final String title;
        private final String slug;
        private final String type;
        private final List<String> sides;
        private final String file;
        private final String release;
        private final String date;
        private final String page;

        Found(String title, String slug, String type, List<String> sides, String file, String release, String date,
                String page) {
            this.title = title;
            this.slug = slug;
            this.type = type;
            this.sides = sides;
            this.file = file;
            this.release = release;
            this.date = date;
            this.page = page;
        }

        String title() {
            return title;
        }

        String slug() {
            return slug;
        }

        String type() {
            return type;
        }

        List<String> sides() {
            return sides;
        }

        String file() {
            return file;
        }

        String release() {
            return release;
        }

        String date() {
            return date;
        }

        String page() {
            return page;
        }

        @Override
        Object[] values() {
            return new Object[] {title, slug, type, sides, file, release, date, page};
        }
    }

    /** The newest file for this game version and loader, preferring releases. ref is a slug or project id. */
    Found find(String ref, String wantedType, Manifest.Game game) {
        if (!ref.matches("[A-Za-z0-9_-]+")) {
            throw new EvokerException("curseforge:" + ref + ": use the last part of the project's address, or its project"
                    + " id, without a version");
        }
        JsonNode project = project(ref, wantedType, game.loader());
        if (project == null) {
            throw new EvokerException("no CurseForge project \"" + ref + "\"" + (wantedType == null ? "" : " that is a " + wantedType));
        }
        String type = type(project.path("type").asText(""));
        if (type == null || !project.path("game").asText("").equals("minecraft")) {
            throw new EvokerException("curseforge:" + ref + " is not something a pack can have (it is in "
                    + project.path("game").asText("") + " " + project.path("type").asText("") + ")");
        }
        if (wantedType != null && !wantedType.equals(type)) {
            throw new EvokerException("curseforge:" + ref + " is a " + type + ", not a " + wantedType);
        }
        List<JsonNode> files = new ArrayList<>();
        project.path("files").forEach(f -> {
            if (fits(tags(f), type, game)) files.add(f);
        });
        JsonNode file = files.stream().max(Comparator.comparing((JsonNode f) -> f.path("type").asText("").equals("release"))
                .thenComparing(f -> f.path("uploaded_at").asText(""))).orElseThrow(() -> new EvokerException(
                        "curseforge:" + ref + " has no file for " + game.loader() + " " + game.version()));
        String url = project.path("urls").path("project").asText("");
        return new Found(project.path("title").asText(ref), url.substring(url.lastIndexOf('/') + 1), type,
                sides(type, tags(file)), file.path("name").asText(""), file.path("type").asText(""),
                file.path("uploaded_at").asText("").replaceFirst("T.*", ""), file.path("url").asText(""));
    }

    /** By id, or by slug: those are only unique per kind of project, so in the likeliest order. */
    private JsonNode project(String ref, String wantedType, String loader) {
        if (ref.matches("\\d+")) return http.jsonOrNull(api + "/" + ref);
        List<String> types = wantedType != null ? listOf(wantedType)
                : Main.PLUGIN_LOADERS.contains(loader) ? listOf("plugin", "datapack", "resourcepack", "shaderpack")
                : listOf("mod", "datapack", "resourcepack", "shaderpack");
        for (String type : types) {
            JsonNode project = http.jsonOrNull(api + "/minecraft/" + path(type) + "/" + ref.toLowerCase(Locale.ROOT));
            if (project != null) return project;
        }
        return null;
    }

    /** Where in curseforge.com/minecraft/ a type's projects are. */
    private static String path(String type) {
        switch (type) {
            case "mod":
                return "mc-mods";
            case "plugin":
                return "bukkit-plugins";
            case "datapack":
                return "data-packs";
            case "resourcepack":
                return "texture-packs";
            default:
                return "shaders";
        }
    }

    /** What CurseForge calls a type, or null for what isn't content (modpacks, worlds). */
    private static String type(String name) {
        switch (name) {
            case "Mods":
                return "mod";
            case "Bukkit Plugins":
                return "plugin";
            case "Data Packs":
                return "datapack";
            case "Resource Packs":
                return "resourcepack";
            case "Shaders":
                return "shaderpack";
            default:
                return null;
        }
    }

    /** A file's game versions, loaders and sides, which CurseForge keeps in one list. */
    private static List<String> tags(JsonNode file) {
        return file.path("versions").valueStream().map(v -> v.asText("").toLowerCase(Locale.ROOT)).collect(Collectors.toList());
    }

    /** Only mods say their loader. */
    private static boolean fits(List<String> tags, String type, Manifest.Game game) {
        if (!tags.contains(game.version())) return false;
        if (type.equals("plugin")) return Main.PLUGIN_LOADERS.contains(game.loader());
        return !type.equals("mod") || !Main.PLUGIN_LOADERS.contains(game.loader())
                && Modrinth.loaders(game.loader()).stream().anyMatch(tags::contains);
    }

    private static List<String> sides(String type, List<String> tags) {
        if (Manifest.defaultSides(type) != null) return Manifest.defaultSides(type);
        List<String> sides = listOf("client", "server").stream().filter(tags::contains).collect(Collectors.toList());
        return sides.isEmpty() ? null : sides;
    }
}
