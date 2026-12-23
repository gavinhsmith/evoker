package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;

/** Hangar (https://hangar.papermc.io/api-docs): Paper plugins. */
final class Hangar implements Source {
    private final Http http;
    private final String api;

    Hangar(Http http, String base) {
        this.http = http;
        this.api = base + "/api/v1";
    }

    @Override
    public Resolution resolve(String ref, Manifest.Content wanted, String exactVersionId, Manifest.Game game) {
        if (!listOf("paper", "purpur").contains(game.loader())) {
            throw new EvokerException("hangar:" + ref + ": Hangar plugins need paper or purpur, not " + game.loader());
        }
        JsonNode project = http.jsonOrNull(api + "/projects/" + Http.enc(ref));
        if (project == null) throw new EvokerException("no Hangar project \"" + ref + "\"");
        String slug = project.path("namespace").path("slug").asText("");
        String key = "hangar:" + slug;

        JsonNode chosen;
        if (exactVersionId != null) {
            chosen = http.json(api + "/versions/" + Http.enc(exactVersionId));
        } else if (wanted.version().equals("latest")) {
            // Newest release; only if there is none, the newest of any channel (snapshots, betas).
            String query = api + "/projects/" + Http.enc(slug) + "/versions?limit=1&platform=PAPER&platformVersion="
                    + Http.enc(game.version());
            JsonNode versions = http.json(query + "&channel=Release").path("result");
            if (versions.isEmpty()) versions = http.json(query).path("result");
            if (versions.isEmpty()) throw new EvokerException(key + " has no version for paper " + game.version());
            chosen = versions.get(0);
        } else {
            chosen = http.jsonOrNull(api + "/projects/" + Http.enc(slug) + "/versions/" + Http.enc(wanted.version()));
            if (chosen == null) throw new EvokerException(key + " has no version " + wanted.version());
            if (chosen.path("platformDependencies").path("PAPER").valueStream()
                    .noneMatch(v -> v.asText("").equals(game.version()))) Main.warn(key + " " + wanted.version() + " is not marked compatible with paper " + game.version());
        }

        JsonNode download = chosen.path("downloads").path("PAPER");
        if (download.isMissingNode()) throw new EvokerException(key + " " + chosen.path("name").asText("") + " has no Paper download");
        String url = download.path("downloadUrl").asText(null);
        if (url == null) url = download.path("externalUrl").asText("");
        String sha256 = download.path("fileInfo").path("sha256Hash").asText(null);

        List<Source.Dependency> dependencies = new ArrayList<>();
        for (JsonNode d : chosen.path("pluginDependencies").path("PAPER")) {
            if (!d.path("required").asBoolean()) continue;
            if (d.path("projectId").isNumber()) {
                dependencies.add(new Dependency(d.path("projectId").asText(""), null, false));
            } else {
                Main.warn(key + " requires " + d.path("name").asText("") + " from outside Hangar ("
                        + d.path("externalUrl").asText("no link") + "); add it yourself");
            }
        }

        Lock.Entry entry = new Lock.Entry("plugin", listOf("server"), null, project.path("name").asText(null),
                project.path("description").asText(null), project.path("id").asText(""), chosen.path("id").asText(""),
                chosen.path("name").asText(""), url, sha256 == null ? null : "sha256:" + sha256, null, null);
        return new Resolution(slug, entry, chosen.path("createdAt").asText(""), dependencies);
    }
}
