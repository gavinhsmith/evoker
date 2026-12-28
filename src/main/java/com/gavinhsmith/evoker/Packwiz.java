package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.dataformat.toml.TomlMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * A packwiz pack (https://packwiz.infra.link/reference/pack-format/): pack.toml, index.toml, a .pw.toml metafile per
 * mod, and plain files (configs). Read into the same shape as a .mrpack, so import treats both alike; written by
 * export.
 */
final class Packwiz {
    static final TomlMapper TOML = new TomlMapper();

    /** A plain file of the pack, with its index hash. */
    private static final class Plain extends Value {
        private final String path;
        private final String algo;
        private final String hash;

        Plain(String path, String algo, String hash) {
            this.path = path;
            this.algo = algo;
            this.hash = hash;
        }

        String path() {
            return path;
        }

        String algo() {
            return algo;
        }

        String hash() {
            return hash;
        }

        @Override
        Object[] values() {
            return new Object[] {path, algo, hash};
        }
    }

    private final Http http;
    private final String url;
    private final Path dir;
    private final List<Plain> plain = new ArrayList<>();

    /** A pack.toml at a URL (url, its folder ending in /) or on disk (dir, the folder holding it). */
    private Packwiz(Http http, String url, Path dir) {
        this.http = http;
        this.url = url;
        this.dir = dir;
    }

    /** Is ref a packwiz pack: a pack.toml (URL or file), or a folder with one? */
    static boolean is(String ref, Path cwd) {
        if (ref.endsWith("pack.toml")) return true;
        Path local = Main.localPath(cwd, ref);
        return local != null && Files.isRegularFile(local.resolve("pack.toml"));
    }

    static Packwiz of(Http http, String ref, Path cwd) {
        if (ref.startsWith("https://") || ref.startsWith("http://")) {
            return new Packwiz(http, ref.substring(0, ref.length() - "pack.toml".length()), null);
        }
        Path p = cwd.resolve(ref).toAbsolutePath().normalize();
        return new Packwiz(http, null, Files.isDirectory(p) ? p : p.getParent());
    }

    /**
     * Reads pack.toml, index.toml and the metafiles. Mods, resource packs and shaders become pack files (packwiz's
     * side and option.optional as env); CurseForge-only files (no download URL) are skipped; plain files are kept for
     * {@link #copyOverrides}.
     */
    Mrpack read() {
        JsonNode pack = toml("pack.toml");
        JsonNode versions = pack.path("versions");
        String minecraft = versions.path("minecraft").asText(null);
        if (minecraft == null) throw new EvokerException("pack.toml has no minecraft version");
        Manifest.Game game;
        if (versions.has("fabric")) game = new Manifest.Game(minecraft, "fabric", versions.path("fabric").asText(""));
        else if (versions.has("quilt")) game = new Manifest.Game(minecraft, "quilt", versions.path("quilt").asText(""));
        else if (versions.has("neoforge")) game = new Manifest.Game(minecraft, "neoforge", versions.path("neoforge").asText(""));
        else if (versions.has("forge")) throw new EvokerException("Forge packs aren't supported (evoker runs neoforge, not forge)");
        else game = new Manifest.Game(minecraft, "vanilla", null);

        JsonNode index = toml(pack.path("index").path("file").asText("index.toml"));
        String indexAlgo = index.path("hash-format").asText("sha256");
        List<Mrpack.PackFile> files = new ArrayList<>();
        List<String> curseforge = new ArrayList<>();
        for (JsonNode f : index.path("files")) {
            String path = f.path("file").asText("");
            if (!f.path("metafile").asBoolean(false)) {
                plain.add(new Plain(path, f.path("hash-format").asText(indexAlgo), f.path("hash").asText("")));
                continue;
            }
            JsonNode meta = toml(path);
            JsonNode download = meta.path("download");
            String fileUrl = download.path("url").asText(null);
            if (fileUrl == null) {
                curseforge.add(meta.path("name").asText(path));
                continue;
            }
            String folder = path.contains("/") ? path.substring(0, path.lastIndexOf('/') + 1) : "";
            files.add(file(folder + meta.path("filename").asText(""),
                    download.path("hash-format").asText("").equals("sha512") ? download.path("hash").asText("") : null,
                    fileUrl, meta));
        }
        if (!curseforge.isEmpty()) {
            Main.warn("skipping " + curseforge.size() + " CurseForge files (evoker doesn't use CurseForge): " + curseforge);
        }
        return new Mrpack(pack.path("name").asText(""), pack.path("author").asText(null),
                pack.path("description").asText(null), pack.path("version").asText(""), game, files, plain.size());
    }

    /**
     * A pack file with a metafile's side and option.optional as its env. "both" is packwiz's default, so it says
     * nothing: env "unknown" lets evoker work the side out.
     */
    static Mrpack.PackFile file(String path, String sha512, String url, JsonNode meta) {
        String side = meta.path("side").asText("both");
        boolean optional = meta.path("option").path("optional").asBoolean(false);
        return new Mrpack.PackFile(path, sha512, url,
                side.equals("server") ? "unsupported" : optional ? "optional" : side.equals("both") ? "unknown" : "required",
                side.equals("client") ? "unsupported" : side.equals("both") ? "unknown" : "required");
    }

    /** Copies the pack's plain files (configs, mostly) into the new pack's overrides/, checking each against the index. */
    void copyOverrides(Path pack) {
        for (Plain p : plain) {
            byte[] data = bytes(p.path());
            String hex = hex(p.algo(), data);
            if (hex != null && !hex.equalsIgnoreCase(p.hash())) {
                Main.warn(p.path() + " doesn't match index.toml; skipping it");
                continue;
            }
            Path target = Overrides.inside(pack, "overrides/" + p.path());
            try {
                Files.createDirectories(target.getParent());
                Files.write(target, data);
            } catch (IOException e) {
                throw new EvokerException("cannot write " + target + ": " + e.getMessage(), e);
            }
        }
    }

    /**
     * Writes the pack as a packwiz pack in out: pack.toml, index.toml, a .pw.toml per mod, resource pack and shader
     * (with its locked hash, so nothing is downloaded), and overrides/ as plain files. packwiz's plain files have no
     * side, so client-overrides/ and server-overrides/ are left out (warning). An earlier export in out is replaced.
     */
    static void write(Path pack, Manifest manifest, Lock lock, Path out) {
        clear(out);
        TreeMap<String, byte[]> files = new TreeMap<>();
        Set<String> metafiles = new HashSet<>();
        for (Map.Entry<String, String> exported : Mrpack.exported(lock).entrySet()) {
            String key = exported.getKey(), path = exported.getValue();
            Lock.Entry e = lock.content().get(key);
            String folder = path.substring(0, path.indexOf('/'));
            String meta = folder + "/" + Resolver.ref(key) + ".pw.toml";
            if (files.containsKey(meta)) meta = folder + "/" + Resolver.source(key) + "-" + Resolver.ref(key) + ".pw.toml";
            int colon = e.hash().indexOf(':');
            StringBuilder toml = new StringBuilder()
                    .append("name = ").append(quote(e.title() != null ? e.title() : Resolver.ref(key)))
                    .append("\nfilename = ").append(quote(path.substring(folder.length() + 1)))
                    .append("\nside = ").append(quote(e.sides().size() > 1 ? "both" : e.sides().get(0)))
                    .append("\n\n[download]\nurl = ").append(quote(e.url()))
                    .append("\nhash-format = ").append(quote(e.hash().substring(0, colon)))
                    .append("\nhash = ").append(quote(e.hash().substring(colon + 1))).append('\n');
            if (Boolean.TRUE.equals(e.optional())) {
                toml.append("\n[option]\noptional = true\n");
                if (e.description() != null) toml.append("description = ").append(quote(e.description())).append('\n');
            }
            if (key.startsWith("modrinth:")) {
                toml.append("\n[update.modrinth]\nmod-id = ").append(quote(e.projectId()))
                        .append("\nversion = ").append(quote(e.versionId())).append('\n');
            }
            files.put(meta, toml.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            metafiles.add(meta);
        }
        List<String> sided = new ArrayList<>();
        for (String p : lock.overrideFiles().keySet()) {
            if (p.startsWith("overrides/")) files.put(p.substring("overrides/".length()), Main.read(Overrides.inside(pack, p)));
            else sided.add(p);
        }
        if (!sided.isEmpty()) {
            Main.warn("leaving out " + sided + ": packwiz files have no side; move them to overrides/ to include them");
        }

        StringBuilder index = new StringBuilder("hash-format = \"sha256\"\n");
        files.forEach((path, data) -> {
            index.append("\n[[files]]\nfile = ").append(quote(path)).append("\nhash = ").append(quote(hex("sha256", data)));
            index.append(metafiles.contains(path) ? "\nmetafile = true\n" : "\n");
        });
        byte[] indexData = index.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
        StringBuilder packToml = new StringBuilder()
                .append("name = ").append(quote(manifest.name()))
                .append(manifest.author() == null ? "" : "\nauthor = " + quote(manifest.author()))
                .append(manifest.description() == null ? "" : "\ndescription = " + quote(manifest.description()))
                .append("\nversion = ").append(quote(Mrpack.versionId(pack)))
                .append("\npack-format = \"packwiz:1.1.0\"\n\n[index]\nfile = \"index.toml\"\nhash-format = \"sha256\"")
                .append("\nhash = ").append(quote(hex("sha256", indexData)))
                .append("\n\n[versions]\nminecraft = ").append(quote(lock.game().version())).append('\n');
        String loader = Mrpack.loaderKey(lock.game().loader(), true);
        if (loader != null) packToml.append(loader).append(" = ").append(quote(lock.game().build())).append('\n');
        files.put("index.toml", indexData);
        files.put("pack.toml", packToml.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));

        try {
            for (Map.Entry<String, byte[]> f : files.entrySet()) {
                Path target = Overrides.inside(out, f.getKey());
                Files.createDirectories(target.getParent());
                Files.write(target, f.getValue());
            }
        } catch (IOException e) {
            throw new EvokerException("cannot write " + out + ": " + e.getMessage(), e);
        }
    }

    /**
     * Makes out ready for an export: missing, empty, or an earlier packwiz pack, whose indexed files, index.toml and
     * pack.toml are deleted. Anything else in it (a README, .git) stays. Refuses a folder that holds something else.
     */
    private static void clear(Path out) {
        try {
            if (!Files.exists(out)) return;
            if (!Files.exists(out.resolve("pack.toml"))) {
                try (Stream<Path> list = Files.list(out)) {
                    if (list.findAny().isPresent()) {
                        throw new EvokerException(out + " isn't empty and isn't a packwiz pack; export into another folder");
                    }
                }
                return;
            }
            Packwiz old = new Packwiz(null, null, out);
            for (JsonNode f : old.toml(old.toml("pack.toml").path("index").path("file").asText("index.toml")).path("files")) {
                Files.deleteIfExists(Overrides.inside(out, f.path("file").asText("")));
            }
            Files.deleteIfExists(out.resolve("index.toml"));
            Files.deleteIfExists(out.resolve("pack.toml"));
        } catch (IOException e) {
            throw new EvokerException("cannot clear " + out + ": " + e.getMessage(), e);
        }
    }

    /** A TOML basic string. */
    private static String quote(String s) {
        StringBuilder out = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                    break;
            }
        }
        return out.append('"').toString();
    }

    private JsonNode toml(String path) {
        try {
            return TOML.readTree(bytes(path));
        } catch (IOException e) {
            throw new EvokerException("invalid " + path + ": " + Json.message(e), e);
        }
    }

    /** A file of the pack, relative to pack.toml. */
    private byte[] bytes(String path) {
        if (url != null) {
            byte[] data = http.bytesOrNull(url + Overrides.encode(path));
            if (data == null) throw new EvokerException("the pack has no " + path + " at " + url);
            return data;
        }
        Path file = Overrides.inside(dir, path);
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
    }

    /** The hex digest for a packwiz hash format, or null for one evoker can't check (murmur2). */
    private static String hex(String algo, byte[] data) {
        String name;
        switch (algo) {
            case "sha1":
                name = "SHA-1";
                break;
            case "sha256":
                name = "SHA-256";
                break;
            case "sha512":
                name = "SHA-512";
                break;
            case "md5":
                name = "MD5";
                break;
            default:
                name = null;
                break;
        }
        if (name == null) return null;
        try {
            return Http.hex(MessageDigest.getInstance(name).digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
