package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.mapOf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LockTest {
    @TempDir
    Path dir;

    @Test
    void missingFileIsAnEmptyLock() {
        Lock lock = Lock.read(dir);
        assertNull(lock.game());
        assertTrue(lock.content().isEmpty());
    }

    @Test
    void roundTrips() {
        Lock lock = new Lock(new Lock.Game("1.21.4", "paper", "232"),
                new Lock.Server("https://x/paper.jar", "sha256:abc"),
                mapOf("modrinth:sodium", new Lock.Entry("mod", listOf("client"), true, "Sodium", "Fast", "AANobbMI",
                        "Yp8wLY1P", "0.6.0", "https://x/s.jar", "sha512:def", null, listOf("modrinth:other"))));
        lock.write(dir);

        assertEquals(lock, Lock.read(dir));
    }

    @Test
    void entryHelpers() {
        Lock.Entry e = new Lock.Entry("mod", listOf("client"), null, "T", "D", "p", "v", "1", "u", null, null, null);
        assertNull(e.withOptional(false, "G").title(), "only optional entries keep their title");
        assertEquals("T", e.withOptional(true, "G").title());
        assertNull(e.withRequiredBy(listOf()).requiredBy());
    }

    @Test
    void refusesALockFromANewerEvoker() throws IOException {
        Compat.writeString(dir.resolve(Lock.FILE), "{ \"format\": 99 }");
        EvokerException e = assertThrows(EvokerException.class, () -> Lock.read(dir));
        assertTrue(e.getMessage().contains("newer evoker"), e.getMessage());
    }

    @Test
    void refusesAnOldLock() throws IOException {
        Compat.writeString(dir.resolve(Lock.FILE), "{ \"lockVersion\": 1, \"server\": { \"software\": \"paper\" } }");
        EvokerException e = assertThrows(EvokerException.class, () -> Lock.read(dir));
        assertTrue(e.getMessage().contains("evoker create"), e.getMessage());
    }
}
