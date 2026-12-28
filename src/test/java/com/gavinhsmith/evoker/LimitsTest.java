package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import org.junit.jupiter.api.Test;

/** What evoker takes from outside is bounded: time. */
class LimitsTest {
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
}
