package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Files a pack ships as they are, mostly configs: overrides/ (both sides), client-overrides/ and server-overrides/
 * (which win over overrides/ on their side). Once a player or server owner changes one, it is theirs.
 */
final class Overrides {
    static final List<String> FOLDERS = listOf("overrides", "client-overrides", "server-overrides");

    private Overrides() {}

    /** Every file in the pack's override folders: pack path (e.g. "overrides/config/a.toml") → sha256. */
    static Map<String, String> scan(Path pack) {
        Map<String, String> files = hashes(pack);
        files.keySet().stream().map(path -> refusal(path) == null ? null : path + " " + refusal(path))
                .filter(java.util.Objects::nonNull).forEach(Main::warn);
        return files;
    }

    /** Why a pack path isn't installed, or null when it is. */
    static String refusal(String path) {
        String folder = path.substring(0, path.indexOf('/')), target = path.substring(folder.length() + 1);
        boolean server = !folder.equals("client-overrides") && refused(target, "server");
        boolean client = !folder.equals("server-overrides") && refused(target, "client");
        return server || client ? "isn't installed" + (client ? "" : " on servers") + ": a pack can't change " + target : null;
    }

    /** scan, without warning about the files that aren't installed. */
    static Map<String, String> hashes(Path pack) {
        TreeMap<String, String> files = new TreeMap<>();
        for (String folder : FOLDERS) {
            Path root = pack.resolve(folder);
            if (!Files.isDirectory(root)) continue;
            try (Stream<Path> walk = Files.walk(root)) {
                for (Path file : walk.filter(Files::isRegularFile).collect(Collectors.toList())) {
                    String path = pack.relativize(file).toString().replace('\\', '/');
                    files.put(path, Http.hash(file, "SHA-256"));
                }
            } catch (IOException e) {
                throw new EvokerException("cannot read " + root + ": " + e.getMessage(), e);
            }
        }
        return files;
    }

    /**
     * What lands on a side: target path (inside the server or game folder) → pack path. The side's own folder wins.
     * Targets a pack may not change (see refused) are left out.
     */
    static Map<String, String> forSide(Map<String, String> overrides, String side) {
        TreeMap<String, String> targets = new TreeMap<>();
        for (String folder : listOf("overrides", side + "-overrides")) {
            overrides.keySet().stream().filter(p -> p.startsWith(folder + "/"))
                    .forEach(p -> targets.put(p.substring(folder.length() + 1), p));
        }
        targets.keySet().removeIf(target -> refused(target, side));
        return targets;
    }

    /**
     * Whether target is a file a pack may not change on side: evoker's own state and settings (.evoker/, where a
     * server's config names the java it runs), and a server's eula.txt, which only its owner accepts. Compared as
     * Windows would: case and trailing dots and spaces don't count.
     */
    static boolean refused(String target, String side) {
        StringBuilder path = new StringBuilder();
        for (String part : target.replace('\\', '/').split("/")) {
            if (part.trim().equals("..")) return true; // may climb back in; inside() refuses what climbs out
            part = part.replaceAll("[. ]+$", "").toLowerCase(java.util.Locale.ROOT);
            if (part.isEmpty()) continue;
            path.append('/').append(part);
        }
        String p = path.toString();
        return p.equals("/.evoker") || p.startsWith("/.evoker/") || side.equals("server") && p.equals("/eula.txt");
    }

    /**
     * Puts a side's overrides into root and returns what is installed: target path → hash. before is the previous
     * result. A missing file is installed; one evoker installed and nobody changed follows the pack (updated, or
     * deleted when the pack drops it); one that was there before evoker, or that was changed, stays.
     */
    static Map<String, String> apply(Path root, String side, Map<String, String> overrides, Map<String, String> before,
                                     Pack.Source source, Http http, Progress progress) {
        Installer installer = new Installer(root, http, progress);
        TreeMap<String, String> installed = new TreeMap<>();
        Map<String, String> targets = forSide(overrides, side);
        for (String folder : listOf("overrides", side + "-overrides")) {
            overrides.keySet().stream().filter(p -> p.startsWith(folder + "/") && refused(p.substring(folder.length() + 1), side))
                    .forEach(p -> Main.warn("not installing the pack's " + p + ": a pack can't change " + p.substring(folder.length() + 1)));
        }
        String url = targets.isEmpty() ? null : url(source, http);
        targets.forEach((target, packPath) -> {
            String hash = overrides.get(packPath), old = before.get(target);
            Path file = inside(root, target);
            String disk = url != null && Files.exists(file) ? installer.hash(file, "SHA-256") : null;
            if (url == null || disk != null && (disk.equals(hash) || !disk.equals(old))) progress.next(); // see below
            else installer.expect(packPath, url + encode(packPath), file.getParent(), hash);
        });
        installer.start();
        targets.forEach((target, packPath) -> {
            String hash = overrides.get(packPath), old = before.get(target);
            Path file = inside(root, target);
            if (!Files.exists(file)) {
                if (fetch(installer, source, http, packPath, file, hash)) installed.put(target, hash);
                return;
            }
            String disk = installer.hash(file, "SHA-256");
            if (disk.equals(hash)) {
                installed.put(target, hash);
            } else if (old == null) {
                Main.log("keeping " + target + ": it was there before the pack");
            } else if (disk.equals(old)) {
                installed.put(target, fetch(installer, source, http, packPath, file, hash) ? hash : old);
            } else {
                Main.warn("keeping your changed " + target + "; the pack's new version of it isn't installed");
                installed.put(target, old);
            }
        });
        installer.finish();
        before.forEach((target, old) -> {
            Path file = inside(root, target);
            if (installed.containsKey(target) || !Files.exists(file)) return;
            if (Http.hash(file, "SHA-256").equals(old)) installer.delete("no longer in the pack", file);
            else Main.warn("keeping your changed " + target + ", which the pack no longer has");
        });
        return installed;
    }

    /** Where to download overrides from, or null when they are copied from a local pack (or can't be had: see fetch). */
    private static String url(Pack.Source source, Http http) {
        try {
            return source.local(http).url();
        } catch (EvokerException e) {
            return null;
        }
    }

    /** Installs one override from the pack: downloaded from a pack URL, copied from a local pack. */
    private static boolean fetch(Installer installer, Pack.Source source, Http http, String packPath, Path file,
                                 String hash) {
        try {
            source = source.local(http);
            Files.createDirectories(file.getParent());
            if (source.url() != null) {
                installer.fetch(packPath, source.url() + encode(packPath), file, hash);
                return Files.exists(file) && hash.equals(Http.hash(file, "SHA-256"));
            }
            Path from = inside(Paths.get(source.path()), packPath);
            if (!hash.equals(Http.hash(from, "SHA-256"))) {
                Main.warn(packPath + " changed since the pack's " + Lock.FILE + " was written; not installing it");
                return false;
            }
            Files.copy(from, file, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException e) {
            Main.warn("cannot install " + packPath + ": " + e.getMessage());
            return false;
        } catch (EvokerException e) {
            Main.warn(e.getMessage() + "; keeping what is installed");
            return false;
        }
    }

    /** root/path, refusing paths that would leave root (they come from packs, zips and upstreams). */
    static Path inside(Path root, String path) {
        Path base = root.toAbsolutePath().normalize(), file = base.resolve(path).normalize();
        if (!file.startsWith(base) || file.equals(base)) throw new EvokerException("path escapes its folder: " + path);
        return file;
    }

    /** A pack path as a URL path: each segment percent-encoded (spaces as %20). */
    static String encode(String path) {
        try {
            return new URI(null, null, path, null).toASCIIString();
        } catch (URISyntaxException e) {
            throw new EvokerException("bad override path " + path, e);
        }
    }
}
