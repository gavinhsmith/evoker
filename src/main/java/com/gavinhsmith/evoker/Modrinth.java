package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Modrinth (https://docs.modrinth.com/api/): mods, plugins, data packs, resource packs and shaders. */
final class Modrinth implements Source {
    private final Http http;
    private final String api;

    /** Looked up in this run: projects by id and slug, versions by id. */
    private final Map<String, JsonNode> projects = new HashMap<>();
    private final Map<String, JsonNode> versions = new HashMap<>();
    /** The version "latest" means, by "<project id> <type>", as far as batches told. */
    private final Map<String, JsonNode> newest = new HashMap<>();

    Modrinth(Http http, String base) {
        this.http = http;
        this.api = base + "/v2";
    }

    /** Modrinth takes a few hundred ids at once; this many keep the URL below 8 KB. */
    private static final int BATCH = 100;

    /** From how many new entries on two batches beat asking for each one's version list. */
    private static final int FEW = 3;

    /** Fetches the projects, and the versions known by id, in batches. A batch that fails leaves it to resolve. */
    @Override
    public void prepare(List<Lookup> lookups, Manifest.Game game) {
        Set<String> projectIds = new TreeSet<>(), versionIds = new TreeSet<>();
        for (Lookup l : lookups) {
            projectIds.add(l.ref());
            if (l.exactVersionId() != null) versionIds.add(l.exactVersionId());
            else if (l.wanted().pinned() && l.locked() != null) versionIds.add(l.locked().versionId());
        }
        try {
            fetchProjects(projectIds);
            fetchVersions(versionIds);
            fetchNewest(lookups, game);
        } catch (RateLimitedException e) {
            throw e;
        } catch (EvokerException e) {
            // resolve asks for each one, and knows what to do about those that fail
        }
    }

    private void fetchProjects(Collection<String> refs) {
        batches("/projects?ids=", refs, projects).forEach(p -> {
            projects.put(p.path("id").asText(""), p);
            projects.put(p.path("slug").asText(""), p);
        });
    }

    private void fetchVersions(Collection<String> ids) {
        batches("/versions?ids=", ids, versions).forEach(this::remember);
    }

    /**
     * What choose would pick for "latest", by the hash of a file of each project: the locked one, or for new entries one
     * of any version (which takes a request more, so only for several). The first type the project can be is the one that
     * counts. What isn't answered, like a project whose mod is for other game versions but not its data pack, is left to
     * choose.
     */
    private void fetchNewest(List<Lookup> lookups, Manifest.Game game) {
        Map<String, Map<String, String>> projectByHash = new TreeMap<>(); // per type
        Map<String, String> typeByVersion = new TreeMap<>();
        for (Lookup l : lookups) {
            JsonNode project = projects.get(l.ref());
            if (project == null || l.exactVersionId() != null || l.wanted().pinned() || !lists(project, game.version())) continue;
            String type = type(project, game.loader(), l.wanted().type());
            if (type == null) continue;
            projectByHash.putIfAbsent(type, new TreeMap<>());
            String hash = l.locked() == null ? null : l.locked().hash();
            if (hash != null && hash.startsWith("sha512:")) {
                projectByHash.get(type).put(hash.substring("sha512:".length()), project.path("id").asText(""));
            } else if (!project.path("versions").isEmpty()) {
                typeByVersion.put(project.path("versions").get(project.path("versions").size() - 1).asText(""), type);
            }
        }
        if (typeByVersion.size() >= FEW) {
            fetchVersions(typeByVersion.keySet());
            typeByVersion.forEach((id, type) -> {
                JsonNode v = versions.getOrDefault(id, Json.MAPPER.createObjectNode());
                String sha512 = v.path("files").path(0).path("hashes").path("sha512").asText("");
                if (!sha512.isEmpty()) projectByHash.get(type).put(sha512, v.path("project_id").asText(""));
            });
        }
        projectByHash.forEach((type, hashes) -> {
            fetchNewest(type, hashes, game, true);
            hashes.values().removeIf(project -> newest.containsKey(project + " " + type));
            fetchNewest(type, hashes, game, false); // no release: the newest beta or alpha
        });
    }

    /** Asks for the newest versions of one type, only among releases or of any kind, and keeps the answers that fit. */
    private void fetchNewest(String type, Map<String, String> projectByHash, Manifest.Game game, boolean releases) {
        List<String> hashes = new ArrayList<>(projectByHash.keySet());
        for (int i = 0; i < hashes.size(); i += BATCH) {
            Map<String, Object> query = new LinkedHashMap<>();
            query.put("hashes", hashes.subList(i, Math.min(i + BATCH, hashes.size())));
            query.put("algorithm", "sha512");
            query.put("loaders", loaders(type, game.loader()));
            query.put("game_versions", listOf(game.version()));
            if (releases) query.put("version_types", listOf("release"));
            http.postJson(api + "/version_files/update", query).properties().forEach(e -> {
                JsonNode v = e.getValue();
                String project = v.path("project_id").asText("");
                // A release that only the second question finds would mean Modrinth ignored version_types: ask choose.
                if (project.equals(projectByHash.get(e.getKey())) && isRelease(v) == releases
                        && lists(v, game.version()) && type(v, game.loader(), type) != null) newest.put(project + " " + type, v);
            });
        }
    }

    private static boolean isRelease(JsonNode version) {
        return version.path("version_type").asText("").equals("release");
    }

    private void remember(JsonNode version) {
        versions.put(version.path("id").asText(""), version);
    }

    /** What path answers for the ids that aren't known yet. */
    private List<JsonNode> batches(String path, Collection<String> ids, Map<String, JsonNode> known) {
        List<String> missing = ids.stream().filter(id -> !known.containsKey(id)).distinct().sorted().collect(Collectors.toList());
        List<JsonNode> found = new ArrayList<>();
        for (int i = 0; i < missing.size(); i += BATCH) {
            String batch = quoted(missing.subList(i, Math.min(i + BATCH, missing.size())));
            http.json(api + path + Http.enc(batch)).forEach(found::add);
        }
        return found;
    }

    /** A project by id or slug, or null. */
    @Override
    public String slug(String projectId) {
        JsonNode project = project(projectId);
        return project == null ? projectId : project.path("slug").asText(projectId);
    }

    private JsonNode project(String ref) {
        JsonNode project = projects.get(ref);
        return project != null ? project : http.jsonOrNull(api + "/project/" + Http.enc(ref));
    }

    private JsonNode version(String id) {
        JsonNode version = versions.get(id);
        if (version == null) {
            version = http.json(api + "/version/" + Http.enc(id));
            versions.put(id, version);
        }
        return version;
    }

    @Override
    public Resolution resolve(String ref, Manifest.Content wanted, String exactVersionId, Manifest.Game game) {
        JsonNode project = project(ref);
        if (project == null) throw new EvokerException("no Modrinth project \"" + ref + "\"");
        String slug = project.path("slug").asText("");
        JsonNode chosen = exactVersionId != null
                ? version(exactVersionId)
                : choose(slug, project, wanted, game);

        String type = type(chosen, game.loader(), wanted.type());
        if (type == null) {
            throw new EvokerException("modrinth:" + slug + " " + chosen.path("version_number").asText("")
                    + (wanted.type() == null ? " does not run on " + game.loader() : " is not a " + wanted.type()));
        }
        JsonNode file = chosen.path("files").get(0);
        for (JsonNode f : chosen.path("files")) {
            if (f.path("primary").asBoolean()) file = f;
        }
        if (file == null) throw new EvokerException("modrinth:" + slug + " version has no files");

        List<Source.Dependency> dependencies = new ArrayList<>();
        for (JsonNode d : chosen.path("dependencies")) {
            String kind = d.path("dependency_type").asText("");
            String projectId = d.path("project_id").asText(null);
            String versionId = d.path("version_id").asText(null);
            if (!kind.equals("required") && !kind.equals("incompatible")) continue; // optional, embedded
            if (projectId == null && versionId != null) {
                projectId = version(versionId).path("project_id").asText("");
            }
            if (projectId == null) {
                if (kind.equals("required")) {
                    Main.warn("modrinth:" + slug + " requires " + d.path("file_name").asText("a file")
                            + " from outside Modrinth; add it yourself");
                }
                continue;
            }
            dependencies.add(new Dependency(projectId, versionId, kind.equals("incompatible")));
        }

        String sha512 = file.path("hashes").path("sha512").asText(null);
        Lock.Entry entry = new Lock.Entry(type,
                sides(type, project.path("client_side").asText(""), project.path("server_side").asText("")), null,
                project.path("title").asText(null), project.path("description").asText(null),
                project.path("id").asText(""), chosen.path("id").asText(""), chosen.path("version_number").asText(""),
                file.path("url").asText(""), sha512 == null ? null : "sha512:" + sha512,
                type.equals("resourcepack") ? file.path("hashes").path("sha1").asText(null) : null, null);
        return new Resolution(slug, entry, chosen.path("date_published").asText(""), dependencies);
    }

    @Override
    public Map<String, About> about(Collection<String> slugs) {
        fetchProjects(slugs);
        Map<String, About> about = new HashMap<>();
        for (String slug : slugs) {
            JsonNode p = projects.get(slug);
            if (p != null) about.put(slug, new About(p.path("title").asText(slug), p.path("description").asText("")));
        }
        return about;
    }

    @Override
    public Releases releases(String slug, Lock.Entry entry, String loader, Set<String> gameVersions) {
        String url = api + "/project/" + Http.enc(entry.projectId()) + "/version?include_changelog=true&loaders="
                + Http.enc(quoted(loaders(entry.type(), loader))) + "&game_versions=" + Http.enc(quoted(new TreeSet<>(gameVersions)));
        List<JsonNode> sorted = new ArrayList<>();
        http.json(url).forEach(sorted::add);
        sorted.sort(Comparator.comparing((JsonNode v) -> v.path("date_published").asText("")).reversed());
        return new Releases("https://modrinth.com/project/" + slug + "/changelog", sorted.stream()
                .map(v -> new Release(v.path("id").asText(""), v.path("version_number").asText(""), isRelease(v), v.path("changelog").asText("")))
                .collect(Collectors.toList()));
    }

    private static String quoted(Collection<String> values) {
        return values.stream().map(v -> "\"" + v + "\"").collect(Collectors.joining(",", "[", "]"));
    }

    /**
     * Where a project runs. Types decide for everything but mods; mods go by Modrinth's client_side / server_side:
     * every side not marked unsupported. "optional" means a mod works on that side without being needed there, and
     * some that say so are needed after all (Create's client, to join a Create server), so it is installed.
     */
    static List<String> sides(String type, String client, String server) {
        List<String> byType = Manifest.defaultSides(type);
        if (byType != null) return byType;
        boolean c = !client.equals("unsupported"), s = !server.equals("unsupported");
        if (c && !s) return listOf("client");
        if (s && !c) return listOf("server");
        return listOf("client", "server");
    }

    /** Modrinth versions by the sha512 of one of their files, for the hashes Modrinth knows. */
    Map<String, JsonNode> versionsByHash(List<String> sha512) {
        Map<String, JsonNode> found = new HashMap<>();
        if (sha512.isEmpty()) return found;
        http.postJson(api + "/version_files", mapOf("hashes", sha512, "algorithm", "sha512"))
                .properties().forEach(e -> {
                    found.put(e.getKey(), e.getValue());
                    remember(e.getValue());
                });
        return found;
    }

    /** Project slugs by project id. */
    Map<String, String> slugs(Collection<String> projectIds) {
        Map<String, String> slugs = new HashMap<>();
        fetchProjects(projectIds);
        for (String id : projectIds) {
            if (projects.containsKey(id)) slugs.put(id, projects.get(id).path("slug").asText(""));
        }
        return slugs;
    }

    /** The .mrpack of a modpack project's newest release (or newest version). */
    String packUrl(String slug) {
        JsonNode versions = http.jsonOrNull(api + "/project/" + Http.enc(slug) + "/version");
        if (versions == null || versions.isEmpty()) throw new EvokerException("no Modrinth modpack \"" + slug + "\"");
        JsonNode chosen = versions.get(0);
        for (JsonNode v : versions) {
            if (v.path("version_type").asText("").equals("release")) {
                chosen = v;
                break;
            }
        }
        return mrpack(chosen, "modrinth:" + slug);
    }

    /** The .mrpack of one modpack version, by its id; name says which pack in errors. */
    String packVersionUrl(String versionId, String name) {
        JsonNode version = http.jsonOrNull(api + "/version/" + Http.enc(versionId));
        if (version == null) throw new EvokerException("Modrinth has no version " + versionId + " of " + name);
        return mrpack(version, name);
    }

    private static String mrpack(JsonNode version, String name) {
        for (JsonNode f : version.path("files")) {
            if (f.path("url").asText("").endsWith(".mrpack")) return f.path("url").asText("");
        }
        throw new EvokerException(name + " " + version.path("version_number").asText("") + " has no .mrpack file");
    }

    /** Pinned: that version (warning if not marked compatible). latest: newest compatible, preferring releases. */
    private JsonNode choose(String slug, JsonNode project, Manifest.Content wanted, Manifest.Game game) {
        String projectId = project.path("id").asText(""), version = wanted.version();
        // A pinned version seen already (the pack's lock or an imported file has it) saves asking for the project's list.
        JsonNode known = wanted.pinned() ? known(projectId, wanted, game) : null;
        if (known != null && lists(known, game.version())) return known;
        JsonNode latest = newest.get(projectId + " " + type(project, game.loader(), wanted.type()));
        if (version.equals("latest") && latest != null) return latest;
        String versions = api + "/project/" + projectId + "/version";
        boolean none = project.has("game_versions") && !lists(project, game.version());
        List<JsonNode> compatible = none ? listOf() : byPreference(
                http.json(versions + "?game_versions=" + Http.enc("[\"" + game.version() + "\"]")), game.loader(),
                wanted.type());
        if (version.equals("latest")) {
            if (compatible.isEmpty()) {
                throw new EvokerException("modrinth:" + slug + " has no version for " + game.loader() + " "
                        + game.version());
            }
            return compatible.stream().filter(Modrinth::isRelease)
                    .findFirst().orElse(compatible.get(0));
        }
        for (JsonNode v : compatible) {
            if (matches(v, version)) return v;
        }
        for (JsonNode v : known != null ? listOf(known) : http.json(versions)) {
            if (matches(v, version) && type(v, game.loader(), wanted.type()) != null) {
                Main.warn("modrinth:" + slug + " " + version + " is not marked compatible with "
                        + game.loader() + " " + game.version());
                return v;
            }
        }
        throw new EvokerException("modrinth:" + slug + " has no version " + version + " for " + game.loader());
    }

    /** The pinned version among those looked up by id or hash, if it runs on this loader; preferably for this game version. */
    private JsonNode known(String projectId, Manifest.Content wanted, Manifest.Game game) {
        JsonNode known = null;
        for (JsonNode v : versions.values()) {
            if (!v.path("project_id").asText("").equals(projectId) || !matches(v, wanted.version())
                    || type(v, game.loader(), wanted.type()) == null) continue;
            if (known == null || lists(v, game.version())) known = v;
        }
        return known;
    }

    /** Is a version, or any version of a project, for gameVersion? */
    private static boolean lists(JsonNode versionOrProject, String gameVersion) {
        return versionOrProject.path("game_versions").valueStream().anyMatch(g -> g.asText("").equals(gameVersion));
    }

    private static boolean matches(JsonNode v, String version) {
        return v.path("version_number").asText("").equals(version) || v.path("id").asText("").equals(version);
    }

    /**
     * Versions usable with this loader, newest first, grouped by preference: the loader's own mods or plugins
     * first, then data packs, resource packs, shaders (or only the wanted type). Only the best non-empty group is
     * kept, so a project published both as a mod and as a data pack installs as the mod.
     */
    private static List<JsonNode> byPreference(JsonNode versions, String loader, String wantedType) {
        List<JsonNode> sorted = new ArrayList<>();
        versions.forEach(sorted::add);
        sorted.sort(Comparator.comparing((JsonNode v) -> v.path("date_published").asText("")).reversed());
        for (String type : wantedType != null ? listOf(wantedType) : Manifest.TYPES) {
            List<JsonNode> group = sorted.stream().filter(v -> types(v, loader).contains(type)).collect(Collectors.toList());
            if (!group.isEmpty()) return group;
        }
        return listOf();
    }

    /** What a version (or a project, by all its versions) is with this loader: the wanted type, if it can be that, or null. */
    static String type(JsonNode version, String loader, String wantedType) {
        List<String> types = types(version, loader);
        if (wantedType != null) return types.contains(wantedType) ? wantedType : null;
        return types.isEmpty() ? null : types.get(0);
    }

    /** Every type a version can be with this loader, best first. */
    private static List<String> types(JsonNode version, String loader) {
        List<String> loaders = new ArrayList<>();
        version.path("loaders").forEach(l -> loaders.add(l.asText("")));
        return Manifest.TYPES.stream().filter(type -> loaders(type, loader).stream().anyMatch(loaders::contains))
                .collect(Collectors.toList());
    }

    /** The Modrinth loaders of a type of content, on a pack with this loader. */
    private static List<String> loaders(String type, String loader) {
        switch (type) {
            case "datapack":
                return listOf("datapack");
            case "resourcepack":
                return listOf("minecraft");
            case "shaderpack":
                return listOf("iris", "optifine", "canvas");
            default:
                return type.equals(modded(loader) ? "mod" : "plugin") ? loaders(loader) : listOf();
        }
    }

    /** Modrinth loaders whose mods or plugins run with this loader. */
    static List<String> loaders(String loader) {
        switch (loader) {
            case "fabric":
                return listOf("fabric");
            case "quilt":
                return listOf("quilt", "fabric");
            case "neoforge":
                return listOf("neoforge");
            case "spigot":
                return listOf("spigot", "bukkit");
            case "paper":
                return listOf("paper", "spigot", "bukkit");
            case "purpur":
                return listOf("purpur", "paper", "spigot", "bukkit");
            default:
                return listOf();
        }
    }

    private static boolean modded(String loader) {
        return listOf("fabric", "quilt", "neoforge").contains(loader);
    }
}
