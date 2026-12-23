package com.gavinhsmith.evoker;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** What later versions of Java's standard library have and Java 8's lacks. */
final class Compat {
    private Compat() {}

    /** An unmodifiable list (List.of). */
    @SafeVarargs
    static <T> List<T> listOf(T... values) {
        return Collections.unmodifiableList(Arrays.asList(values));
    }

    /** An unmodifiable set, in this order (Set.of). */
    @SafeVarargs
    static <T> Set<T> setOf(T... values) {
        return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(values)));
    }

    /** An unmodifiable map, in this order (Map.of). */
    static <K, V> Map<K, V> mapOf() {
        return Collections.emptyMap();
    }

    static <K, V> Map<K, V> mapOf(K k1, V v1) {
        return Collections.singletonMap(k1, v1);
    }

    static <K, V> Map<K, V> mapOf(K k1, V v1, K k2, V v2) {
        Map<K, V> map = new LinkedHashMap<>();
        map.put(k1, v1);
        map.put(k2, v2);
        return Collections.unmodifiableMap(map);
    }

    static <K, V> Map<K, V> mapOf(K k1, V v1, K k2, V v2, K k3, V v3) {
        Map<K, V> map = new LinkedHashMap<>(mapOf(k1, v1, k2, v2));
        map.put(k3, v3);
        return Collections.unmodifiableMap(map);
    }

    /** value, or other when it is null (Objects.requireNonNullElse). */
    static <T> T orElse(T value, T other) {
        return value != null ? value : other;
    }

    /** The rest of in, which stays open (InputStream.readAllBytes). */
    static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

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
