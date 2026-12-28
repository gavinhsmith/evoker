package com.gavinhsmith.evoker;

import java.net.URLDecoder;
import java.nio.file.InvalidPathException;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the pack's files are called where they are installed: as their author named them, which some mods rely on (a
 * shader add-on looks for the shader's zip by name). That is the last part of the locked URL.
 */
final class FileNames {
    private FileNames() {}

    /** The file name of every entry in lock. Entries of a type whose names clash get their plain names instead. */
    static Map<String, String> of(Lock lock) {
        Map<String, Integer> uses = new HashMap<>();
        lock.content().forEach((key, e) -> uses.merge(use(e), 1, Integer::sum));
        Map<String, String> names = new TreeMap<>();
        lock.content().forEach((key, e) -> {
            String name = upstream(e);
            names.put(key, name == null || uses.get(use(e)) > 1 ? plain(key, e) : name);
        });
        return names;
    }

    /** Not every file system tells upper from lower case. */
    private static String use(Lock.Entry e) {
        return e.type() + "/" + String.valueOf(upstream(e)).toLowerCase(Locale.ROOT);
    }

    /**
     * {@code <source>-<projectId>.<ext>}: always unique, and what evoker 0.10.0 and older called every file. Both parts
     * come from the pack's lock, so characters no file name may have (path separators among them) become "-".
     */
    static String plain(String key, Lock.Entry e) {
        return (Resolver.source(key) + "-" + e.projectId()).replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", "-") + extension(e);
    }

    private static String extension(Lock.Entry e) {
        return e.type().equals("mod") || e.type().equals("plugin") ? ".jar" : ".zip";
    }

    /** The name in the entry's URL, or null if there is none that is safe as a file name on every OS. */
    static String upstream(Lock.Entry e) {
        String path = e.url().replaceFirst("[?#].*", "");
        String name;
        try {
            name = URLDecoder.decode(path.substring(path.lastIndexOf('/') + 1).replace("+", "%2B"), "UTF-8");
        } catch (java.io.UnsupportedEncodingException | IllegalArgumentException ex) {
            return null;
        }
        boolean safe = name.length() <= 200 && name.toLowerCase(Locale.ROOT).endsWith(extension(e))
                && name.matches("[^\\p{Cntrl}\\uFFFD<>:\"/\\\\|?*. -][^\\p{Cntrl}\\uFFFD<>:\"/\\\\|?*]*")
                && !name.matches("(?i)(con|prn|aux|nul|com\\d|lpt\\d)\\..*");
        try {
            Paths.get(name); // Java without a UTF-8 locale can't write every character
        } catch (InvalidPathException ex) {
            return null;
        }
        return safe ? name : null;
    }
}
