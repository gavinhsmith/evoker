package com.gavinhsmith.evoker;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class EtaTest {
    private static final long MB = 1_000_000;
    private long now = 5;
    private final Eta eta = new Eta(() -> now);

    /** a arrives at speed MB a second, from from MB to to MB of length MB. */
    private void arrive(String name, long from, long to, long length, long speed) {
        for (long at = from; at < to; at += speed) {
            now += TimeUnit.SECONDS.toNanos(1);
            eta.bytes(name, at * MB, (at + speed) * MB, length * MB);
        }
    }

    @Test
    void timeLeftFollowsTheBytesStillToCome() {
        eta.expect("a", -1);
        eta.expect("b", -1);
        eta.expect("b", 290 * MB);
        assertEquals("", eta.text());
        eta.bytes("a", 0, 0, 10 * MB);
        arrive("a", 0, 2, 10, 1);
        assertEquals("", eta.text(), "too early to say");
        arrive("a", 2, 10, 10, 1);
        assertEquals(", about 5 minutes left", eta.text(), "290 MB at 1 MB/s");
        eta.done("a");
        assertEquals(1, eta.done());
        arrive("b", 0, 200, 290, 10);
        assertEquals(", less than a minute left", eta.text(), "faster now");
        arrive("b", 200, 290, 290, 10);
        eta.done("b");
        assertEquals("", eta.text(), "done");
        assertEquals(1, eta.part());
    }

    @Test
    void aroundAFullMinuteItDoesNotGoBackAndForth() {
        eta.expect("a", 76 * MB);
        eta.bytes("a", 0, 0, 76 * MB);
        arrive("a", 0, 14, 76, 1);
        assertEquals(", about 2 minutes left", eta.text(), "62 seconds");
        arrive("a", 14, 18, 76, 1);
        assertEquals(", about 2 minutes left", eta.text(), "58");
        arrive("a", 18, 24, 76, 1);
        assertEquals(", less than a minute left", eta.text(), "52");
        eta.expect("b", 10 * MB);
        assertEquals(", less than a minute left", eta.text(), "62");
        eta.expect("b", 20 * MB);
        assertEquals(", about 2 minutes left", eta.text(), "72");
    }

    @Test
    void nothingIsSaidWhileNothingArrives() {
        eta.expect("a", 1000 * MB);
        eta.bytes("a", 0, 0, 1000 * MB);
        arrive("a", 0, 10, 1000, 1);
        assertEquals(", about 17 minutes left", eta.text());
        for (int i = 0; i < 11; i++) {
            now += TimeUnit.SECONDS.toNanos(1);
            eta.text();
        }
        assertEquals("", eta.text());
        arrive("a", 10, 14, 1000, 1);
        assertEquals(", about 42 minutes left", eta.text(), "4 MB in the last 10 seconds");
    }

    @Test
    void aFileOfUnknownSizeCountsAsAnAverageOne() {
        eta.expect("a", 100 * MB);
        eta.expect("b", 300 * MB);
        eta.expect("c", -1);
        eta.bytes("a", 0, 0, 100 * MB);
        arrive("a", 0, 100, 100, 10);
        assertEquals(100.0 / 600, eta.part(), 1e-9);
        assertEquals(", less than a minute left", eta.text(), "500 MB at 10 MB/s");
        eta.done("c"); // given up on
        assertEquals(100.0 / 400, eta.part(), 1e-9);
    }

    @Test
    void longTimesAreInHours() {
        eta.expect("a", 7100 * MB);
        eta.bytes("a", 0, 0, 7100 * MB);
        arrive("a", 0, 10, 7100, 1);
        assertEquals(", about 2 hours left", eta.text());
        eta.expect("b", Long.MAX_VALUE);
        eta.expect("c", Long.MAX_VALUE);
        assertEquals(", more than a day left", eta.text(), "whatever a server says");
    }

    @Test
    void aDownloadThatStartsOverCountsTwiceForTheSpeedOnly() {
        eta.expect("a", 20 * MB);
        eta.bytes("a", 0, 0, 20 * MB);
        arrive("a", 0, 10, 20, 2);
        eta.bytes("a", 10 * MB, 0, 20 * MB);
        assertEquals(0, eta.part());
        assertEquals(", less than a minute left", eta.text());
    }
}
