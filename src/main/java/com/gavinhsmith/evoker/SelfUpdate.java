package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.function.Function;

/**
 * evoker self-update: replaces the running evoker.jar with the newest GitHub release's, checked against the sha256
 * GitHub publishes for it. The launcher scripts and Prism's pre-launch command point at the jar's path, which
 * doesn't change.
 */
final class SelfUpdate {
    static final String RELEASE = "/repos/gavinhsmith/evoker/releases/latest";
    static final String DOWNLOAD = "https://github.com/gavinhsmith/evoker/releases/latest";

    private SelfUpdate() {}

    /** evoker self-update: updates jar (this evoker, at version); dryRun only says what it would do. */
    static void run(Http http, String github, Path jar, String version, boolean dryRun) {
        run(http, github, jar, version, latest -> {
            if (!dryRun) return Terminal.download("evoker " + latest);
            Main.log("evoker " + latest + " is available (this is " + version + "); nothing was changed (--dry-run)");
            return null;
        });
    }

    /**
     * Updates jar (this evoker, at version) from github's newest release, if that is newer: start hears its version,
     * and returns what shows the download, or null to leave it. True when a newer evoker.jar was installed (on
     * Windows: once this process exits).
     */
    static boolean run(Http http, String github, Path jar, String version, Function<String, Progress> start) {
        if (!version.matches("\\d+(\\.\\d+)*")) {
            throw new EvokerException("this is a development build of evoker (" + version + "); download a release from "
                    + DOWNLOAD);
        }
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")) {
            throw new EvokerException("evoker isn't running from a jar (" + jar + "); download a release from " + DOWNLOAD);
        }
        JsonNode release = http.json(github + RELEASE);
        String latest = release.path("tag_name").asText("").replaceFirst("^v", "");
        if (!latest.matches("\\d+(\\.\\d+)*")) throw new EvokerException("unexpected newest release " + latest + "; see " + DOWNLOAD);
        if (compare(latest, version) <= 0) {
            Main.log("evoker " + version + " is up to date (newest release: " + latest + ")");
            return false;
        }
        JsonNode asset = null;
        for (JsonNode a : release.path("assets")) if (a.path("name").asText("").equals("evoker.jar")) asset = a;
        if (asset == null) throw new EvokerException("the evoker " + latest + " release has no evoker.jar; download it from " + DOWNLOAD);
        Http.Fetched f;
        try (Progress progress = start.apply(latest)) {
            if (progress == null) return false;
            Main.step("downloading evoker " + latest);
            progress.total(1);
            progress.next();
            progress.file("evoker " + latest);
            f = http.download(asset.path("browser_download_url").asText(""), jar.toAbsolutePath().getParent(), "SHA-256",
                    null, progress);
        }
        boolean done;
        try {
            String digest = asset.path("digest").asText(null);
            if (digest == null) {
                Main.warn("GitHub published no sha256 for evoker.jar " + latest + "; installing it unchecked");
            } else if (!digest.equalsIgnoreCase(f.hash())) {
                throw new EvokerException("the downloaded evoker.jar doesn't match the sha256 GitHub published for it; not installing it");
            }
            done = replace(jar, f.file());
        } catch (IOException e) {
            throw new EvokerException("cannot replace " + jar + " (" + e.getMessage() + "); re-run the install script, or download "
                    + DOWNLOAD, e);
        } finally {
            Http.deleteQuietly(f.file());
        }
        Main.log(done ? "updated evoker " + version + " -> " + latest
                : "evoker " + latest + " replaces " + version + " as soon as this command exits (Windows can't replace a running"
                + " evoker.jar; stop any evoker servers running from it)");
        return true;
    }

    /**
     * Puts update where jar is, and says whether that's done. Windows won't let the jar this JVM runs from be replaced
     * or renamed, so there update waits next to it as evoker.jar.new, and a hidden PowerShell moves it into place once
     * this process has exited (retrying for a minute, while another evoker, like a running server, still has it open).
     */
    static boolean replace(Path jar, Path update) throws IOException {
        try {
            Files.move(update, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            return true;
        } catch (IOException e) {
            if (!System.getProperty("os.name").startsWith("Windows")) throw e;
        }
        Path pending = jar.resolveSibling(jar.getFileName() + ".new");
        Files.move(update, pending, StandardCopyOption.REPLACE_EXISTING);
        String pid = ManagementFactory.getRuntimeMXBean().getName().split("@")[0]; // "<pid>@<host>"
        File nowhere = new File("NUL");
        String script = "Wait-Process -Id " + pid + " -ErrorAction SilentlyContinue; "
                + "for ($i = 0; $i -lt 60; $i++) { try { Move-Item -LiteralPath " + quote(pending) + " -Destination "
                + quote(jar) + " -Force -ErrorAction Stop; break } catch { Start-Sleep 1 } }";
        Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden",
                "-Command", script).redirectOutput(nowhere)
                .redirectError(nowhere).start();
        p.getOutputStream().close();
        return false;
    }

    /** A PowerShell single-quoted string. */
    private static String quote(Path path) {
        return "'" + path.toAbsolutePath().toString().replace("'", "''") + "'";
    }

    /** Compares dotted versions number by number: 0.10.0 > 0.9.1; a missing number is 0. */
    static int compare(String a, String b) {
        String[] x = a.split("\\."), y = b.split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (c != 0) return c;
        }
        return 0;
    }
}
