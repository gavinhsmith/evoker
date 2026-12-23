package com.gavinhsmith.evoker;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What later versions of Java's standard library have and Java 8's lacks. */
final class Compat {
    private Compat() {}

    /** An unmodifiable copy (List.copyOf). */
    static <T> List<T> copyOf(Collection<? extends T> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    /** An unmodifiable copy, in the same order (Map.copyOf). */
    static <K, V> Map<K, V> copyOf(Map<? extends K, ? extends V> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    /** The file as UTF-8, failing on anything that isn't (Files.readString). */
    static String readString(Path file) throws IOException {
        return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Files.readAllBytes(file))).toString();
    }

    /** Writes text as UTF-8, replacing the file (Files.writeString). */
    static Path writeString(Path file, String text) throws IOException {
        return Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    /** text without trailing whitespace (String.stripTrailing). */
    static String stripTrailing(String text) {
        return text.replaceFirst("\\s+$", "");
    }
}
