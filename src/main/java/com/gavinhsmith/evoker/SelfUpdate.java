package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Base64;
import java.util.function.Function;
import java.util.jar.JarFile;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;

/**
 * evoker self-update: replaces the running evoker.jar with the newest GitHub release's, checked against the sha256
 * GitHub publishes for it. The launcher scripts and Prism's pre-launch command point at the jar's path, which
 * doesn't change.
 */
final class SelfUpdate {
    static final String RELEASE = "/repos/gavinhsmith/evoker/releases/latest";
    static final String DOWNLOAD = "https://github.com/gavinhsmith/evoker/releases/latest";
    static final String RELEASES = "https://github.com/gavinhsmith/evoker/releases";

    /** A release, by its version. */
    static final String TAG = "/repos/gavinhsmith/evoker/releases/tags/v";

    /**
     * The one prerelease that every push to the beta branch updates; its name ends in its version. Its evoker.jar is the
     * newest beta, and evoker-<version>.jar each one.
     */
    static final String BETA = "/repos/gavinhsmith/evoker/releases/tags/beta-build";

    private static final Pattern VERSION = Pattern.compile("(\\d+(?:\\.\\d+)*)(?:-beta\\.(\\d+))?");

    private SelfUpdate() {}

    /**
     * Whether an evoker at version follows betas: its channel says so ("beta" or "release"), or with none ("") it is a
     * beta. On the beta channel it updates to the newest of betas and releases, and stays on betas after a release.
     */
    static boolean betaChannel(String channel, String version) {
        return channel.equals("beta") || !channel.equals("release") && isBeta(version);
    }

    /** The user's channel for an evoker at version, as "beta" or "release": evoker config channel, or what it is. */
    static String userChannel(String version) {
        return betaChannel(Config.user().string("channel"), version) ? "beta" : "release";
    }

    /** Whether version is a release or a beta, and not a development build. */
    static boolean published(String version) {
        return VERSION.matcher(version).matches();
    }

    static boolean isBeta(String version) {
        return published(version) && version.contains("-beta.");
    }

    /**
     * evoker self-update: updates jar (this evoker, at version) to the newest beta or the newest release, or if beta is
     * null, the newest of what it is; or to wanted, if that isn't null: a release, or with beta a beta. dryRun only says
     * what it would do.
     */
    static void run(Http http, String github, Path jar, String version, Boolean beta, String wanted, boolean dryRun) {
        Boolean chosen = beta;
        if (wanted != null) {
            wanted = wanted.replaceFirst("^v", "");
            if (!published(wanted)) throw new EvokerException(wanted + " is not a version of evoker, like 0.11.1");
            boolean wantsBeta = Boolean.TRUE.equals(beta);
            if (isBeta(wanted) && !wantsBeta) throw new EvokerException(wanted + " is a beta; add --beta to install it");
            if (!isBeta(wanted) && wantsBeta) throw new EvokerException(wanted + " is not a beta; leave out --beta to install it");
            beta = wantsBeta;
        }
        // The channel lasts: what --beta or --release chose, and a beta's, so that it stays on betas past a release.
        Config user = Config.user();
        String stored = user.string("channel");
        boolean onBeta = wanted != null ? isBeta(wanted) : chosen != null ? chosen : betaChannel(stored, version);
        String remember = chosen != null ? (chosen ? "beta" : "release") : wanted == null && onBeta ? "beta" : stored;
        if (!dryRun && !remember.isEmpty() && !remember.equals(stored)) user.set("channel", remember);
        run(http, github, jar, version, onBeta, wanted, latest -> {
            if (compare(latest, version) < 0) {
                Main.warn("evoker " + latest + " is older than this one (" + version + "), and may refuse packs, servers"
                        + " and instances that this one wrote");
            }
            if (!dryRun) return Terminal.install();
            Main.log("evoker " + latest + " is available (this is " + version + "); nothing was changed (--dry-run)");
            return null;
        });
    }

    /**
     * Updates jar (this evoker, at version) to github's newest beta or release, if that is newer or this is the other
     * kind (a beta stays one until it is told to go back), or to the wanted one: start hears its version,
     * and returns what shows the download, or null to leave it. True when a newer evoker.jar was installed (on
     * Windows: once nothing runs from the old one).
     */
    static boolean run(Http http, String github, Path jar, String version, boolean beta, String wanted,
                       Function<String, Progress> start) {
        if (!published(version)) {
            throw new EvokerException("this is a development build of evoker (" + version + "); download a release from "
                    + DOWNLOAD);
        }
        if (!Files.isRegularFile(jar) || !jar.getFileName().toString().endsWith(".jar")) {
            throw new EvokerException("evoker isn't running from a jar (" + jar + "); download a release from " + DOWNLOAD);
        }
        if (version.equals(wanted)) {
            Main.log("this is evoker " + version + " already");
            return false;
        }
        Found found = find(http, github, beta, wanted);
        String latest = found.version, name = found.asset;
        // A beta told to follow releases takes the newest release, older or not (with a warning).
        if (wanted == null && compare(latest, version) <= 0 && (beta || !isBeta(version))) {
            Main.log("evoker " + version + " is up to date (newest " + (beta ? "on the beta channel" : "release") + ": " + latest + ")");
            return false;
        }
        JsonNode asset = null;
        for (JsonNode a : found.release.path("assets")) if (a.path("name").asText("").equals(name)) asset = a;
        if (asset == null) {
            throw new EvokerException("there is no " + name + " to download for evoker " + latest + "; see " + RELEASES);
        }
        JsonNode signature = null;
        for (JsonNode a : found.release.path("assets")) if (a.path("name").asText("").equals(name + ".sig")) signature = a;
        boolean beforeSigning = compare(latest, FIRST_SIGNED) < 0;
        if (signature == null && !(beforeSigning && wanted != null)) {
            throw new EvokerException("evoker " + latest + " isn't signed, so it may not be what was published; not installing it"
                    + (beforeSigning ? " (it is from before evoker was signed: to install it anyway, evoker self-update --version "
                    + latest + ")" : ""));
        }
        Http.Fetched f;
        try (Progress progress = start.apply(latest)) {
            if (progress == null) return false;
            Main.step("downloading evoker " + latest);
            progress.total(1);
            try (Progress.Download download = progress.file("evoker " + latest)) {
                f = http.download(asset.path("browser_download_url").asText(""), jar.toAbsolutePath().getParent(), "SHA-256",
                        null, download);
            }
        }
        boolean done;
        try {
            String digest = asset.path("digest").asText(null);
            if (digest != null && !digest.equalsIgnoreCase(f.hash())) {
                throw new EvokerException("the downloaded evoker.jar doesn't match the sha256 GitHub published for it; not installing it");
            }
            if (signature == null) {
                Main.warn("evoker " + latest + " is from before evoker was signed; installing it without checking who made it");
            } else {
                byte[] signed = http.bytesOrNull(signature.path("browser_download_url").asText(""));
                if (signed == null || !verify(latest, f.sha256(), signed)) {
                    throw new EvokerException("the downloaded evoker.jar isn't signed by evoker's " + (isBeta(latest) ? "beta" : "release")
                            + " key; not installing it");
                }
            }
            int java = java(f.file());
            if (java > Double.parseDouble(System.getProperty("java.class.version"))) {
                throw new EvokerException("evoker " + latest + " needs Java " + (java - 44) + " or newer, and this is Java "
                        + System.getProperty("java.version") + "; not installing it");
            }
            done = replace(jar, f.file());
        } catch (IOException e) {
            throw new EvokerException("cannot replace " + jar + " (" + e.getMessage() + "); re-run the install script, or download "
                    + DOWNLOAD, e);
        } finally {
            Http.deleteQuietly(f.file());
        }
        Main.log(done ? "updated evoker " + version + " -> " + latest
                : "evoker " + latest + " is downloaded, and replaces " + version + " once nothing runs from " + jar
                + ": right after this command, or if an evoker server is running, when that stops");
        return true;
    }

    /** Every release, prereleases (betas) too, newest first by date: the newest beta is among them. */
    static final String LIST = "/repos/gavinhsmith/evoker/releases?per_page=30";

    /** The GitHub release to update from, the evoker version it holds, and the name of its jar. */
    private static final class Found {
        final JsonNode release;
        final String version, asset;

        Found(JsonNode release, String version, String asset) {
            this.release = release;
            this.version = version;
            this.asset = asset;
        }
    }

    /**
     * Where the evoker to install is: wanted's own release (v0.14.0, v0.14.0-beta.3), or else the newest beta or
     * release. Each beta is a prerelease of its own from 0.14.0-beta.3 on; earlier ones are only in beta-build, the
     * prerelease that every beta replaces, as evoker-<version>.jar, so that is where they are looked for.
     */
    private static Found find(Http http, String github, boolean beta, String wanted) {
        if (wanted != null) {
            JsonNode release = http.jsonOrNull(github + TAG + wanted);
            if (release != null) {
                String tag = release.path("tag_name").asText("").replaceFirst("^v", "");
                if (!tag.equals(wanted)) throw new EvokerException("GitHub answered with evoker " + tag + " instead of " + wanted);
                return new Found(release, wanted, "evoker.jar");
            }
            JsonNode build = beta ? http.jsonOrNull(github + BETA) : null;
            if (build == null) throw new EvokerException("there is no evoker " + wanted + "; see " + RELEASES);
            boolean newest = build.path("name").asText("").equals("evoker " + wanted);
            return new Found(build, wanted, newest ? "evoker.jar" : "evoker-" + wanted + ".jar");
        }
        if (beta) {
            // The beta channel: the newest of the betas and the releases in the list.
            Found newest = null;
            boolean betas = false;
            JsonNode list = http.jsonOrNull(github + LIST);
            for (JsonNode release : list == null ? Json.MAPPER.createArrayNode() : list) {
                String tag = release.path("tag_name").asText("");
                String version = tag.replaceFirst("^v", "");
                if (release.path("draft").asBoolean(false) || !tag.startsWith("v") || !published(version)) continue;
                betas |= isBeta(version);
                if (newest == null || compare(version, newest.version) > 0) newest = new Found(release, version, "evoker.jar");
            }
            if (!betas) { // no beta of its own yet (before 0.14.0-beta.3): the newest is in beta-build
                JsonNode build = http.jsonOrNull(github + BETA);
                String version = build == null ? "" : build.path("name").asText("").replaceFirst("^evoker ", "");
                if (isBeta(version) && (newest == null || compare(version, newest.version) > 0)) {
                    newest = new Found(build, version, "evoker.jar");
                }
            }
            if (newest == null) throw new EvokerException("there is no evoker beta; see " + RELEASES);
            return newest;
        }
        JsonNode release = http.jsonOrNull(github + RELEASE);
        if (release == null) throw new EvokerException("there is no evoker release; see " + RELEASES);
        String latest = release.path("tag_name").asText("").replaceFirst("^v", "");
        if (!published(latest) || isBeta(latest)) throw new EvokerException("unexpected newest release " + latest + "; see " + DOWNLOAD);
        return new Found(release, latest, "evoker.jar");
    }

    /**
     * The public keys evoker.jar may be signed with (ECDSA P-256), in PEM files bundled with evoker. A release is signed
     * by hand by the maintainer, with a key that never leaves them (release-keys.pem; .github/signing/release.sh); a
     * beta by .github/workflows/beta.yml, with a key GitHub keeps (beta-keys.pem). A beta key never signs a release:
     * the version is part of what is signed. A new key is appended to its file, in a version signed with an old one,
     * before it signs anything.
     */
    static final String RELEASE_KEYS = "release-keys.pem", BETA_KEYS = "beta-keys.pem";

    /** The first evoker whose jar is signed. Older ones are installed only when asked for by --version. */
    static final String FIRST_SIGNED = "0.14.0-beta.5";

    private static final Pattern PEM = Pattern.compile("-----BEGIN PUBLIC KEY-----([A-Za-z0-9+/=\\s]+)-----END PUBLIC KEY-----");

    /** What signatures are checked against. Tests put their own keys here. */
    static java.util.List<java.security.PublicKey> releaseKeys = keys(RELEASE_KEYS), betaKeys = keys(BETA_KEYS);

    /** The keys in the bundled PEM file resource: none if it is missing, so that nothing signed is installed. */
    static java.util.List<java.security.PublicKey> keys(String resource) {
        java.util.List<java.security.PublicKey> keys = new java.util.ArrayList<>();
        try (java.io.InputStream in = SelfUpdate.class.getResourceAsStream(resource)) {
            if (in == null) return keys;
            java.io.ByteArrayOutputStream pem = new java.io.ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) > 0; ) pem.write(buffer, 0, n);
            java.security.KeyFactory ec = java.security.KeyFactory.getInstance("EC");
            Matcher block = PEM.matcher(new String(pem.toByteArray(), StandardCharsets.US_ASCII));
            while (block.find()) {
                byte[] der = Base64.getMimeDecoder().decode(block.group(1).replaceAll("\\s", ""));
                keys.add(ec.generatePublic(new java.security.spec.X509EncodedKeySpec(der)));
            }
        } catch (IOException | java.security.GeneralSecurityException e) {
            throw new IllegalStateException("evoker's " + resource + " is broken", e);
        }
        return keys;
    }

    /**
     * What is signed: the version and the jar's sha256, so that a jar can't pass for another version (an older one
     * served as the newest). The workflows write the same with printf.
     */
    static String statement(String version, String sha256) {
        return "evoker " + version + "\nsha256:" + sha256.toLowerCase(java.util.Locale.ROOT) + "\n";
    }

    /**
     * Whether signature (DER, as openssl dgst -sign writes it) is over statement(version, sha256), by a release key,
     * or for a beta, by a beta key too.
     */
    static boolean verify(String version, String sha256, byte[] signature) {
        byte[] statement = statement(version, sha256).getBytes(StandardCharsets.UTF_8);
        java.util.List<java.security.PublicKey> keys = new java.util.ArrayList<>(releaseKeys);
        if (isBeta(version)) keys.addAll(betaKeys);
        for (java.security.PublicKey key : keys) {
            try {
                java.security.Signature check = java.security.Signature.getInstance("SHA256withECDSA");
                check.initVerify(key);
                check.update(statement);
                if (check.verify(signature)) return true;
            } catch (java.security.GeneralSecurityException e) {
                // a broken signature: not this key's
            }
        }
        return false;
    }

    /** The class file version of the evoker in jar (Java 8's is 52), or 0 if that can't be told. */
    private static int java(Path jar) {
        try (JarFile file = new JarFile(jar.toFile())) {
            ZipEntry main = file.getEntry(Main.class.getName().replace('.', '/') + ".class");
            if (main == null) return 0;
            try (DataInputStream in = new DataInputStream(file.getInputStream(main))) {
                in.readInt(); // 0xCAFEBABE
                in.readUnsignedShort(); // the minor version
                return in.readUnsignedShort();
            }
        } catch (IOException e) {
            return 0;
        }
    }

    /**
     * Puts update where jar is, and says whether that's done. Windows won't let a jar that a JVM runs from be replaced
     * or renamed, so there update waits next to it as evoker.jar.new, and a hidden PowerShell moves it into place once
     * nothing has the jar open: this process, but also a server, which can run for days. It has a console of its own, as
     * closing this one would end it.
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
        String script = "while (Test-Path -LiteralPath " + quote(pending) + ") { try { Move-Item -LiteralPath " + quote(pending)
                + " -Destination " + quote(jar) + " -Force -ErrorAction Stop } catch { Start-Sleep 1 } }";
        String encoded = Base64.getEncoder().encodeToString(script.getBytes(StandardCharsets.UTF_16LE));
        File nowhere = new File("NUL");
        Process p = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
                "Start-Process powershell.exe -WindowStyle Hidden -ArgumentList '-NoProfile -NonInteractive -EncodedCommand "
                + encoded + "'").redirectOutput(nowhere).redirectError(nowhere).start();
        p.getOutputStream().close();
        return false;
    }

    /** A PowerShell single-quoted string. */
    private static String quote(Path path) {
        return "'" + path.toAbsolutePath().toString().replace("'", "''") + "'";
    }

    /** Compares dotted versions number by number: 0.10.0 > 0.9.1; a missing number is 0. 0.10.0-beta.2 is before 0.10.0. */
    static int compare(String a, String b) {
        Matcher m = VERSION.matcher(a), n = VERSION.matcher(b);
        if (!m.matches() || !n.matches()) throw new IllegalArgumentException(a + ", " + b);
        String[] x = m.group(1).split("\\."), y = n.group(1).split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int c = Integer.compare(i < x.length ? Integer.parseInt(x[i]) : 0, i < y.length ? Integer.parseInt(y[i]) : 0);
            if (c != 0) return c;
        }
        return Integer.compare(m.group(2) == null ? Integer.MAX_VALUE : Integer.parseInt(m.group(2)),
                n.group(2) == null ? Integer.MAX_VALUE : Integer.parseInt(n.group(2)));
    }
}
