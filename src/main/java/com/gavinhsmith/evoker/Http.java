package com.gavinhsmith.evoker;

import com.fasterxml.jackson.databind.JsonNode;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UnsupportedEncodingException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

/** GET JSON and download files, with the User-Agent the upstream APIs ask for. */
final class Http {
    static final String USER_AGENT = "evoker/" + Main.VERSION + " (https://github.com/gavinhsmith/evoker)";

    /** Zipped packs read in this run (see Pack.Source): zip URL or path → its local file, and its unpacked folder. */
    final Map<String, Pack.Zip> zips = new ConcurrentHashMap<>();
    final Map<String, String> unpacked = new ConcurrentHashMap<>();

    private static final int MAX_WAITS = 3;
    private static final int MAX_WAIT_SECONDS = 60;

    /** Waits this many seconds when an upstream says there were too many requests; null to fail right away. */
    private final IntConsumer wait;

    /** For installs and launches, which shouldn't hang on a busy upstream. */
    Http() {
        this(null);
    }

    Http(IntConsumer wait) {
        this(wait, Limits.READ_MILLIS);
    }

    /** How long to wait for a response's next bytes; tests make it short. */
    private final int readMillis;

    Http(IntConsumer wait, int readMillis) {
        this.wait = wait;
        this.readMillis = readMillis;
    }

    /** For looking up content, which takes many requests: waits as long as the upstream asks, a few times. */
    static Http patient() {
        return new Http(seconds -> {
            try {
                Thread.sleep(seconds * 1000L);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new EvokerException("interrupted", e);
            }
        });
    }

    JsonNode json(String url) {
        JsonNode node = jsonOrNull(url);
        if (node == null) throw new EvokerException("not found: " + url);
        return node;
    }

    /** The parsed body, or null on 404. */
    JsonNode jsonOrNull(String url) {
        byte[] body = bytesOrNull(url);
        return body == null ? null : parse(url, body);
    }

    private static JsonNode parse(String url, byte[] body) {
        try {
            return Json.MAPPER.readTree(body);
        } catch (IOException e) {
            throw new EvokerException(url + " returned invalid JSON: " + Json.message(e), e);
        }
    }

    /** The body, or null on 404. */
    byte[] bytesOrNull(String url) {
        HttpURLConnection response = send(url, null, null);
        if (status(response) == 404) return null;
        check(url, response);
        return body(url, response);
    }

    /** POSTs body as JSON and parses the JSON reply. */
    JsonNode postJson(String url, Object body) {
        HttpURLConnection response = send(url, null, Json.string(body).getBytes(StandardCharsets.UTF_8));
        check(url, response);
        return parse(url, body(url, response));
    }

    /**
     * A downloaded temp file, its sha256 / sha1, its hash with the requested algorithm (lock format, or null), and the
     * server's ETag (or null).
     */
    static final class Fetched extends Value {
        private final Path file;
        private final String sha256;
        private final String sha1;
        private final String hash;
        private final String etag;

        Fetched(Path file, String sha256, String sha1, String hash, String etag) {
            this.file = file;
            this.sha256 = sha256;
            this.sha1 = sha1;
            this.hash = hash;
            this.etag = etag;
        }

        Path file() {
            return file;
        }

        String sha256() {
            return sha256;
        }

        String sha1() {
            return sha1;
        }

        String hash() {
            return hash;
        }

        String etag() {
            return etag;
        }

        @Override
        Object[] values() {
            return new Object[] {file, sha256, sha1, hash, etag};
        }
    }

    /** Downloads url into a temp file in dir, hashing it with SHA-256, SHA-1 and algo (if not null). */
    Fetched download(String url, Path dir, String algo) {
        try (Progress.Download progress = Terminal.install().file(url.replaceFirst("[?#].*", "").replaceFirst(".*/", ""))) {
            return download(url, dir, algo, null, progress);
        } finally {
            Terminal.clear();
        }
    }

    /** download, but with an etag, null when the server answers that url hasn't changed since (HTTP 304). */
    Fetched download(String url, Path dir, String algo, String etag, Progress.Download progress) {
        HttpURLConnection response = send(url, etag, null);
        if (status(response) == 304) {
            response.disconnect();
            return null;
        }
        check(url, response);
        Path temp = null;
        try (InputStream in = response.getInputStream()) {
            Files.createDirectories(dir);
            temp = Files.createTempFile(dir, ".evoker-", ".tmp");
            MessageDigest sha256 = digest("SHA-256"), sha1 = digest("SHA-1");
            MessageDigest other = algo == null ? null : digest(algo);
            try (OutputStream out = Files.newOutputStream(temp)) {
                byte[] buf = new byte[64 * 1024];
                long total = 0;
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    total += n;
                    progress.bytes(total, response.getContentLengthLong());
                    sha256.update(buf, 0, n);
                    sha1.update(buf, 0, n);
                    if (other != null) other.update(buf, 0, n);
                }
                checkComplete(response, total);
            }
            Fetched fetched = new Fetched(temp, hex(sha256), hex(sha1), other == null ? null : hash(algo, hex(other)),
                    response.getHeaderField("ETag"));
            temp = null;
            return fetched;
        } catch (IOException e) {
            throw new EvokerException("download of " + url + " failed: " + e.getMessage(), e);
        } finally {
            if (temp != null) deleteQuietly(temp);
        }
    }

    /** How many bytes a file at url has, without downloading it; -1 when the server doesn't say. */
    long length(String url) {
        HttpURLConnection response = request("HEAD", url, null, null, Limits.CONNECT_MILLIS);
        check(url, response);
        return response.getContentLengthLong();
    }

    /**
     * What the server answers to a request for url, without downloading it. Some don't take a HEAD: asks again with a
     * GET before believing that something is wrong.
     */
    int status(String url) {
        try {
            int status = status(request("HEAD", url, null, null, Limits.CONNECT_MILLIS));
            if (status >= 200 && status < 300) return status;
        } catch (EvokerException e) {
            // the GET says so too
        }
        HttpURLConnection response = send(url, null, null);
        int status = status(response);
        response.disconnect();
        if (status == 429) throw new RateLimitedException(url + " returned HTTP 429", waitSeconds(response, 0));
        return status;
    }

    /** A hash as evoker.lock stores it, e.g. "sha256:ab12..."; null when algo is null. */
    static String hash(String algo, String hex) {
        return algo == null ? null : algo.toLowerCase(java.util.Locale.ROOT).replace("-", "") + ":"
                + hex.toLowerCase(java.util.Locale.ROOT);
    }

    /** The MessageDigest algorithm of a lock hash: "sha512:..." → "SHA-512". */
    static String algo(String hash) {
        switch (hash.substring(0, hash.indexOf(':'))) {
            case "sha1":
                return "SHA-1";
            case "sha256":
                return "SHA-256";
            case "sha512":
                return "SHA-512";
            case "md5":
                return "MD5";
            default:
                throw new EvokerException("unknown hash " + hash);
        }
    }

    static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A file's hash in lock format, e.g. "sha512:ab12...". */
    static String hash(Path file, String algo) {
        MessageDigest digest = digest(algo);
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) digest.update(buf, 0, n);
        } catch (IOException e) {
            throw new EvokerException("cannot read " + file + ": " + e.getMessage(), e);
        }
        return hash(algo, hex(digest));
    }

    static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // best effort; leftover temp files are hidden and harmless
        }
    }

    private static final int MAX_REDIRECTS = 5;

    /** request, waiting and trying again while the upstream answers that there were too many (HTTP 429). */
    private HttpURLConnection send(String url, String etag, byte[] json) {
        for (int waits = 0; ; waits++) {
            HttpURLConnection response = request(json == null ? "GET" : "POST", url, etag, json, readMillis);
            if (wait == null || status(response) != 429) return response;
            String host = response.getURL().getHost();
            if (waits == MAX_WAITS) {
                throw new RateLimitedException(host + " is still limiting requests; try again in a few minutes",
                        waitSeconds(response, waits));
            }
            int seconds = waitSeconds(response, waits);
            response.disconnect();
            Main.warn(host + " is limiting requests; trying again in " + seconds + " seconds");
            wait.accept(seconds);
        }
    }

    /** What Retry-After or (Modrinth) X-Ratelimit-Reset says; without either, longer each time. At most a minute. */
    private static int waitSeconds(HttpURLConnection response, int waits) {
        int seconds = response.getHeaderFieldInt("Retry-After", -1);
        if (seconds < 0) seconds = response.getHeaderFieldInt("X-Ratelimit-Reset", 0);
        if (seconds <= 0 && response.getHeaderField("Retry-After") == null) seconds = 10 << waits;
        return Math.max(0, Math.min(seconds, MAX_WAIT_SECONDS));
    }

    /**
     * Sends a GET (with If-None-Match when etag isn't null), a HEAD, or a POST of json. Follows redirects
     * between http and https, which HttpURLConnection doesn't, but never from https down to http.
     */
    private static HttpURLConnection request(String method, String url, String etag, byte[] json, int readMillis) {
        try {
            URL at = new URL(URI.create(url).toASCIIString());
            for (int redirects = 0; ; redirects++) {
                HttpURLConnection connection = (HttpURLConnection) at.openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setRequestMethod(method);
                connection.setConnectTimeout(Limits.CONNECT_MILLIS);
                connection.setReadTimeout(readMillis);
                connection.setRequestProperty("User-Agent", USER_AGENT);
                connection.setRequestProperty("Accept", "*/*");
                if (etag != null) connection.setRequestProperty("If-None-Match", etag);
                if (json != null) {
                    connection.setRequestProperty("Content-Type", "application/json");
                    connection.setDoOutput(true);
                    connection.setFixedLengthStreamingMode(json.length);
                    try (OutputStream out = connection.getOutputStream()) {
                        out.write(json);
                    }
                }
                int status = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                boolean redirect = status >= 301 && status <= 303 || status == 307 || status == 308;
                if (!redirect || location == null) return connection;
                URL next = new URL(at, location);
                if (at.getProtocol().equals("https") && !next.getProtocol().equals("https")) return connection;
                if (redirects == MAX_REDIRECTS) throw new IOException("too many redirects");
                connection.disconnect();
                if (status < 307 && json != null) { // these turn a POST into a GET
                    json = null;
                    method = "GET";
                }
                at = next;
            }
        } catch (IOException e) {
            throw new EvokerException("request to " + url + " failed: " + e, e);
        }
    }

    /** The whole body of a response. */
    private static byte[] body(String url, HttpURLConnection response) {
        try (InputStream in = Limits.of(response.getInputStream(), Limits.DOCUMENT)) {
            byte[] body = Compat.readAllBytes(in);
            checkComplete(response, body.length);
            return body;
        } catch (IOException e) {
            throw new EvokerException("request to " + url + " failed: " + e, e);
        }
    }

    /** HttpURLConnection ends the body quietly when the connection drops halfway. */
    private static void checkComplete(HttpURLConnection response, long read) throws IOException {
        long length = response.getContentLengthLong();
        if (length >= 0 && read != length) throw new IOException("got " + read + " of " + length + " bytes");
    }

    private static int status(HttpURLConnection response) {
        try {
            return response.getResponseCode(); // already received by send
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void check(String url, HttpURLConnection response) {
        int status = status(response);
        if (status == 429) throw new RateLimitedException(url + " returned HTTP 429", waitSeconds(response, 0));
        if (status >= 300) throw new EvokerException(url + " returned HTTP " + status);
    }

    /**
     * Whether url is plain http:// to a host on the internet, where anyone on the way can change what it serves. Hosts
     * that are this computer or on its network (private, link-local and Tailscale addresses, names without a dot or
     * ending in .local, .lan, .internal or .home.arpa) don't count: no lookup is made, as DNS could say anything.
     */
    static boolean unencrypted(String url) {
        if (!url.startsWith("http://")) return false;
        String host;
        try {
            host = URI.create(url).getHost();
        } catch (IllegalArgumentException e) {
            return true;
        }
        if (host == null) return true;
        host = host.toLowerCase(java.util.Locale.ROOT).replaceFirst("\\.$", "");
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length() - 1);
        if (host.equals("localhost") || host.endsWith(".localhost") || !host.contains(".") && !host.contains(":")
                || host.matches(".*\\.(local|lan|internal|home\\.arpa)")) {
            return false;
        }
        if (!host.matches("[0-9.]+|[0-9a-f:.]+")) return true; // a name on the internet
        try {
            java.net.InetAddress a = java.net.InetAddress.getByName(host); // an address literal: parsed, not looked up
            byte[] b = a.getAddress();
            boolean tailscale = b.length == 4 && (b[0] & 0xff) == 100 && (b[1] & 0xc0) == 64; // 100.64.0.0/10
            boolean uniqueLocal = b.length == 16 && (b[0] & 0xfe) == 0xfc; // fc00::/7
            return !(a.isLoopbackAddress() || a.isSiteLocalAddress() || a.isLinkLocalAddress() || a.isAnyLocalAddress()
                    || tailscale || uniqueLocal);
        } catch (java.net.UnknownHostException e) {
            return true;
        }
    }

    /** Threads that don't keep evoker running. */
    static ExecutorService threads(int most) {
        return Executors.newFixedThreadPool(most, task -> {
            Thread thread = new Thread(task);
            thread.setDaemon(true);
            return thread;
        });
    }

    private static MessageDigest digest(String algo) {
        try {
            return MessageDigest.getInstance(algo);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(Character.forDigit(b >> 4 & 0xf, 16)).append(Character.forDigit(b & 0xf, 16));
        return out.toString();
    }

    private static String hex(MessageDigest digest) {
        return hex(digest.digest());
    }
}
