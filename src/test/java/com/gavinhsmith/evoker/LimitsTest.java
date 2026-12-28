package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What evoker takes from outside is bounded: time, response sizes, and what a zip unpacks to. */
class LimitsTest {
    @TempDir
    Path dir;

    /** A zip of entries, each the given number of zero bytes (which compress to almost nothing). */
    private Path zip(String name, int... sizes) throws IOException {
        Path file = dir.resolve(name);
        try (ZipOutputStream out = new ZipOutputStream(new java.io.BufferedOutputStream(Files.newOutputStream(file)))) {
            for (int i = 0; i < sizes.length; i++) {
                ZipEntry entry = new ZipEntry("f" + i);
                if (sizes[i] == 0) { // stored: many empty files are quick to write
                    entry.setMethod(ZipEntry.STORED);
                    entry.setSize(0);
                    entry.setCrc(0);
                }
                out.putNextEntry(entry);
                out.write(new byte[sizes[i]]);
                out.closeEntry();
            }
        }
        return file;
    }

    @Test
    void aStreamStopsAtItsMost() throws IOException {
        try (InputStream in = Limits.of(new ByteArrayInputStream(new byte[10]), 10)) {
            assertEquals(10, Compat.readAllBytes(in).length, "up to the most is fine");
        }
        IOException e = assertThrows(IOException.class,
                () -> Compat.readAllBytes(Limits.of(new ByteArrayInputStream(new byte[11]), 10)));
        assertTrue(e.getMessage().contains("larger than"), e.getMessage());
    }

    @Test
    void unpackingCountsWhatIsWrittenAcrossEntries() throws IOException {
        Path zip = zip("bomb.zip", 600, 600);
        try (ZipFile z = Limits.zip(zip)) {
            Limits.Unpacked unpacked = new Limits.Unpacked(1000);
            unpacked.copy(z, z.getEntry("f0"), dir.resolve("a"));
            IOException e = assertThrows(IOException.class, () -> unpacked.copy(z, z.getEntry("f1"), dir.resolve("b")));
            assertTrue(e.getMessage().contains("unpacks to more than"), e.getMessage());
            assertFalse(Files.exists(dir.resolve("b")), "the part written is deleted");
        }
    }

    @Test
    void aZipWithTooManyFilesIsRefusedBeforeReadingThem() throws IOException {
        Path zip = zip("many.zip", new int[Limits.ENTRIES + 1]);
        IOException e = assertThrows(IOException.class, () -> Limits.zip(zip));
        assertTrue(e.getMessage().contains("more than " + Limits.ENTRIES + " files"), e.getMessage());
    }

    @Test
    void aJsonFileInAZipIsAtMostADocument() throws IOException {
        // As ModIds reads a jar's fabric.mod.json, and import an mrpack's modrinth.index.json.
        Path zip = zip("doc.zip", (int) Limits.DOCUMENT + 1);
        try (ZipFile z = Limits.zip(zip); InputStream in = Limits.document(z, "f0")) {
            assertThrows(IOException.class, () -> Compat.readAllBytes(in));
        }
    }

    @Test
    void aServerThatStopsAnsweringTimesOut() throws IOException {
        try (ServerSocket silent = new ServerSocket(0)) {
            Thread accept = new Thread(() -> {
                try (Socket s = silent.accept()) {
                    Thread.sleep(10_000); // reads nothing, answers nothing
                } catch (IOException | InterruptedException ignored) {
                    // the test is over
                }
            });
            accept.setDaemon(true);
            accept.start();
            long start = System.nanoTime();
            EvokerException e = assertThrows(EvokerException.class,
                    () -> new Http(null, 300).bytesOrNull("http://127.0.0.1:" + silent.getLocalPort() + "/evoker.json"));
            assertTrue(e.getMessage().contains("timed out"), e.getMessage());
            assertTrue(System.nanoTime() - start < 5_000_000_000L, "doesn't wait forever");
        }
    }

    @Test
    void aResponseBodyIsAtMostADocument() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.sendResponseHeaders(200, 0); // chunked: no length to go by
            try (OutputStream out = exchange.getResponseBody()) {
                byte[] chunk = new byte[1 << 20];
                for (long sent = 0; sent <= Limits.DOCUMENT; sent += chunk.length) out.write(chunk);
            } catch (IOException ignored) {
                // evoker hung up, as it should
            }
        });
        server.start();
        try {
            EvokerException e = assertThrows(EvokerException.class,
                    () -> new Http().bytesOrNull("http://127.0.0.1:" + server.getAddress().getPort() + "/evoker.json"));
            assertTrue(e.getMessage().contains("larger than"), e.getMessage());
        } finally {
            server.stop(0);
        }
    }
}
