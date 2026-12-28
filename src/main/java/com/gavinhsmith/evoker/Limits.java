package com.gavinhsmith.evoker;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.CopyOption;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * How much evoker takes from outside before giving up: how long it waits on a server, how big a response or a JSON
 * file in a zip may be, and how much a zip may unpack to. Packs, mrpacks and instances come from strangers; a zip's
 * own sizes can lie, so the bytes are counted as they are read.
 */
final class Limits {
    private Limits() {}

    /** Waiting for a connection, and for the next bytes of a response (not for all of it: mods can be big). */
    static final int CONNECT_MILLIS = 15_000, READ_MILLIS = 60_000;

    /** A JSON (or TOML) document: a response body, or a file in a zip. */
    static final long DOCUMENT = 64L << 20;

    /** Files in one zip. */
    static final int ENTRIES = 100_000;

    /** What a zipped pack may unpack to: configs, an icon, a README. */
    static final long PACK = 1L << 30;

    /** What an imported modpack or Prism instance may unpack to: it can hold the mods themselves. */
    static final long IMPORT = 8L << 30;

    /** Opens a zip, refusing one with more than ENTRIES files before reading them. */
    static ZipFile zip(Path file) throws IOException {
        ZipFile zip = new ZipFile(file.toFile());
        if (zip.size() > ENTRIES) {
            zip.close();
            throw new IOException("it has more than " + ENTRIES + " files");
        }
        return zip;
    }

    /** in, failing once more than max bytes are read from it. */
    static InputStream of(InputStream in, long max) {
        return new FilterInputStream(in) {
            private long left = max;

            @Override
            public int read() throws IOException {
                int b = super.read();
                if (b >= 0) take(1);
                return b;
            }

            @Override
            public int read(byte[] buf, int off, int len) throws IOException {
                int n = super.read(buf, off, len);
                if (n > 0) take(n);
                return n;
            }

            private void take(long n) throws IOException {
                left -= n;
                if (left < 0) throw new IOException("it is larger than " + size(max));
            }
        };
    }

    /** The JSON or TOML file name in zip as a stream, at most DOCUMENT bytes, or null if there is none. */
    static InputStream document(ZipFile zip, String name) throws IOException {
        ZipEntry entry = zip.getEntry(name);
        return entry == null ? null : of(zip.getInputStream(entry), DOCUMENT);
    }

    /** What a zip has unpacked so far, against a most. */
    static final class Unpacked {
        private long left;
        private final long max;

        Unpacked(long max) {
            this.left = max;
            this.max = max;
        }

        /** Copies entry to target, failing once everything unpacked with this goes over the most. */
        void copy(ZipFile zip, ZipEntry entry, Path target, CopyOption... options) throws IOException {
            try (InputStream in = of(zip.getInputStream(entry), left)) {
                left -= Files.copy(in, target, options);
            } catch (IOException e) {
                if (e.getMessage() != null && e.getMessage().startsWith("it is larger than")) {
                    Http.deleteQuietly(target);
                    throw new IOException("it unpacks to more than " + size(max));
                }
                throw e;
            }
        }
    }

    static String size(long bytes) {
        return bytes >= 1L << 30 ? (bytes >> 30) + " GiB" : (bytes >> 20) + " MiB";
    }
}
