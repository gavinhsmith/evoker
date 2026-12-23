package com.gavinhsmith.evoker;

import static com.gavinhsmith.evoker.Compat.listOf;
import static com.gavinhsmith.evoker.Compat.setOf;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.stream.Collectors;

/** Resolves evoker.json content, and every required dependency recursively, into lock entries. */
final class Resolver {
    static final Manifest.Content LATEST = Manifest.Content.of("latest");

    private final Map<String, Source> sources;

    Resolver(Map<String, Source> sources) {
        this.sources = sources;
    }

    /**
     * Breadth-first from the evoker.json entries. A locked entry that still satisfies evoker.json keeps its
     * version unless refresh says otherwise; everything else resolves to the newest compatible version.
     * Explicit entries win over dependencies; two different exact dependency versions resolve to the newer one.
     * The result has requiredBy, sides and optional set (see {@link #finish}).
     */
    Map<String, Lock.Entry> resolve(Manifest manifest, Map<String, Lock.Entry> locked, Predicate<String> refresh) {
        return resolve(manifest, locked, refresh, setOf());
    }

    private final Set<String> incomplete = new TreeSet<>();

    /** The forced entries that the last resolve left a dependency out for. */
    Set<String> incomplete() {
        return incomplete;
    }

    /** An entry still to resolve; parent is the entry that needs it, or null for the pack's own. */
    private static final class Job extends Value {
        private final String key;
        private final String source;
        private final String ref;
        private final Manifest.Content wanted;
        private final String exactVersionId;
        private final String parent;

        Job(String key, String source, String ref, Manifest.Content wanted, String exactVersionId, String parent) {
            this.key = key;
            this.source = source;
            this.ref = ref;
            this.wanted = wanted;
            this.exactVersionId = exactVersionId;
            this.parent = parent;
        }

        String key() {
            return key;
        }

        String source() {
            return source;
        }

        String ref() {
            return ref;
        }

        Manifest.Content wanted() {
            return wanted;
        }

        String exactVersionId() {
            return exactVersionId;
        }

        String parent() {
            return parent;
        }

        @Override
        Object[] values() {
            return new Object[] {key, source, ref, wanted, exactVersionId, parent};
        }
    }

    /**
     * resolve, where adding names the entries being added: a forced entry's dependencies that can't be resolved are
     * warned about only while it is being added, and left out quietly afterwards.
     */
    Map<String, Lock.Entry> resolve(Manifest manifest, Map<String, Lock.Entry> locked, Predicate<String> refresh,
                                    Set<String> adding) {
        incomplete.clear();
        Map<String, String> lockedByProject = new HashMap<>();
        locked.forEach((key, e) -> lockedByProject.put(source(key) + ":" + e.projectId(), key));

        ArrayDeque<Job> queue = new ArrayDeque<>();
        manifest.content().forEach((key, content) -> {
            Lock.Entry have = locked.get(key);
            String exact = have != null && !refresh.test(key) && satisfies(have, content, manifest) ? have.versionId() : null;
            queue.add(new Job(key, source(key), ref(key), content, exact, null));
        });

        Map<String, Source.Resolution> resolved = new LinkedHashMap<>();
        Map<String, String> keyByProject = new HashMap<>();
        Map<String, Set<String>> requiredBy = new HashMap<>();
        List<String[]> incompatible = new ArrayList<>();
        // Forced entries (add --force) and what they need, each with the forced entry it comes from: a dependency of
        // one that can't be resolved is left out.
        Map<String, String> forced = new HashMap<>();
        manifest.content().forEach((key, content) -> {
            if (content.forced()) forced.put(key, key);
        });

        Set<String> excluded = new HashSet<>(), kept = new HashSet<>();
        int prepared = 0; // how many jobs at the head of the queue their sources know about
        while (!queue.isEmpty()) {
            if (prepared == 0) {
                prepare(queue, keyByProject, resolved, locked, lockedByProject, refresh, manifest);
                prepared = queue.size();
            }
            prepared--;
            Job job = queue.poll();
            String key = job.key() != null ? job.key() : keyByProject.get(job.source() + ":" + job.ref());
            String exclusion = exclusion(job, key, manifest);
            if (exclusion != null) {
                excluded.add(job.parent() + " " + exclusion);
                continue;
            }
            Source.Resolution r;
            if (key != null && resolved.containsKey(key)) {
                // Already resolved: just record who needs it, and settle exact-version conflicts.
                requiredBy.computeIfAbsent(key, k -> new TreeSet<>()).add(job.parent());
                Source.Resolution have = resolved.get(key);
                if (job.exactVersionId() == null || job.exactVersionId().equals(have.entry().versionId())
                        || manifest.content().containsKey(key)) continue;
                r = sourceNamed(job.source()).resolve(job.ref(), LATEST, job.exactVersionId(), manifest.game());
                String newer = r.published().compareTo(have.published()) > 0 ? r.entry().version() : have.entry().version();
                Main.warn(key + ": " + job.parent() + " wants " + r.entry().version() + ", another entry wants "
                        + have.entry().version() + "; using the newer " + newer);
                // ponytail: dependencies of the losing version stay in the lock; prune by re-running update if it matters
                if (r.published().compareTo(have.published()) <= 0) continue;
            } else {
                String lockedKey = lockedKey(job, locked, lockedByProject);
                String exact = exact(job, lockedKey, locked, refresh);
                try {
                    r = sourceNamed(job.source()).resolve(job.ref(), job.wanted(), exact, manifest.game());
                } catch (RateLimitedException e) {
                    throw e; // says nothing about this entry; keeping it would pass for "no newer version"
                } catch (EvokerException e) {
                    // Nothing compatible (or upstream trouble): keep what is installed and let the user decide.
                    if (lockedKey == null && job.parent() != null && forced.containsKey(job.parent())) {
                        incomplete.add(forced.get(job.parent()));
                        if (adding.contains(forced.get(job.parent()))) {
                            Main.warn(job.parent() + " needs " + job.source() + ":" + job.ref() + ", which can't be resolved ("
                                    + e.getMessage() + "); left out");
                        }
                        continue;
                    }
                    if (lockedKey == null) throw e;
                    Main.warn(e.getMessage() + "; keeping " + lockedKey + " " + locked.get(lockedKey).version());
                    r = keep(lockedKey, locked);
                    kept.add(lockedKey);
                }
                if (key == null) key = job.source() + ":" + r.slug();
                keyByProject.put(job.source() + ":" + r.entry().projectId(), key);
                if (job.parent() != null) requiredBy.computeIfAbsent(key, k -> new TreeSet<>()).add(job.parent());
            }
            if (job.parent() != null && forced.containsKey(job.parent())) forced.putIfAbsent(key, forced.get(job.parent()));
            resolved.put(key, r);
            for (Source.Dependency d : r.dependencies()) {
                if (d.incompatible()) {
                    incompatible.add(new String[] {key, job.source() + ":" + d.projectId()});
                } else {
                    queue.add(new Job(null, job.source(), d.projectId(), LATEST, d.versionId(), key));
                }
            }
        }

        manifest.content().forEach((key, content) -> content.exclude().forEach(dependency -> {
            if (!excluded.contains(key + " " + dependency) && !kept.contains(key)) {
                Main.warn(key + " excludes " + dependency + ", which it doesn't need");
            }
        }));
        for (String[] pair : incompatible) {
            String other = keyByProject.get(pair[1]);
            if (other != null) Main.warn(pair[0] + " is marked incompatible with " + other);
        }

        TreeMap<String, Lock.Entry> result = new TreeMap<>();
        resolved.forEach((key, r) -> {
            Set<String> by = requiredBy.get(key);
            result.put(key, r.entry().withRequiredBy(by == null ? null : Compat.copyOf(by)));
        });
        return finish(result, manifest);
    }

    /** The item of its parent's "exclude" that a dependency (key, if resolved already) falls under, or null. */
    private String exclusion(Job job, String key, Manifest manifest) {
        Manifest.Content parent = job.parent() == null ? null : manifest.content().get(job.parent());
        if (parent == null || parent.exclude().isEmpty()) return null;
        List<String> names = new ArrayList<>(listOf(job.source() + ":" + job.ref()));
        if (key != null) names.add(key);
        try {
            names.add(job.source() + ":" + sourceNamed(job.source()).slug(job.ref()));
        } catch (RateLimitedException e) {
            throw e;
        } catch (EvokerException e) {
            // resolving it will say what is wrong
        }
        return parent.exclude().stream().filter(names::contains).findFirst().orElse(null);
    }

    /** Tells each source which of these jobs it is about to resolve: everything not resolved yet. */
    private void prepare(Collection<Job> jobs, Map<String, String> keyByProject, Map<String, Source.Resolution> resolved,
                         Map<String, Lock.Entry> locked, Map<String, String> lockedByProject, Predicate<String> refresh,
                         Manifest manifest) {
        Map<String, List<Source.Lookup>> lookups = new TreeMap<>();
        for (Job job : jobs) {
            String key = job.key() != null ? job.key() : keyByProject.get(job.source() + ":" + job.ref());
            if (key != null && resolved.containsKey(key)) continue;
            String lockedKey = lockedKey(job, locked, lockedByProject);
            lookups.computeIfAbsent(job.source(), k -> new ArrayList<>()).add(new Source.Lookup(job.ref(), job.wanted(),
                    exact(job, lockedKey, locked, refresh), lockedKey == null ? null : locked.get(lockedKey)));
        }
        lookups.forEach((source, list) -> sourceNamed(source).prepare(list, manifest.game()));
    }

    /** The job's entry in the lock, or null. */
    private static String lockedKey(Job job, Map<String, Lock.Entry> locked, Map<String, String> lockedByProject) {
        if (job.key() != null) return locked.containsKey(job.key()) ? job.key() : null;
        return lockedByProject.get(job.source() + ":" + job.ref());
    }

    /** The version id the job has to resolve to, or null: a dependency locked before keeps its version unless refreshed. */
    private static String exact(Job job, String lockedKey, Map<String, Lock.Entry> locked, Predicate<String> refresh) {
        if (job.exactVersionId() != null || job.key() != null || lockedKey == null || refresh.test(lockedKey)) {
            return job.exactVersionId();
        }
        return locked.get(lockedKey).versionId();
    }

    /**
     * Sets where each entry is installed, and which are optional. An evoker.json entry goes where its "side" says,
     * or where it runs, limited to the pack's sides; nothing left is an error. A dependency goes where the entries
     * that need it go, limited to where it runs (if that leaves nothing, where they go). entries' current sides are
     * taken as where each one runs.
     */
    static Map<String, Lock.Entry> finish(Map<String, Lock.Entry> entries, Manifest manifest) {
        Map<String, List<String>> sides = new HashMap<>();
        manifest.content().forEach((key, c) -> {
            Lock.Entry e = entries.get(key);
            if (e == null) return;
            List<String> runs = c.side() != null ? Manifest.sides(c.side()) : e.sides();
            List<String> s = Manifest.sides(runs, manifest.sides());
            if (s.isEmpty()) {
                throw new EvokerException(key + " runs only on the " + String.join(" and ", runs)
                        + ", and this is a " + manifest.side() + " pack");
            }
            sides.put(key, s);
        });
        boolean changed = true;
        while (changed) {
            changed = false;
            for (Map.Entry<String, Lock.Entry> e : entries.entrySet()) {
                if (manifest.content().containsKey(e.getKey()) || e.getValue().requiredBy() == null) continue;
                Set<String> needed = new TreeSet<>();
                e.getValue().requiredBy().forEach(by -> needed.addAll(sides.getOrDefault(by, listOf())));
                List<String> s = Manifest.sides(needed, e.getValue().sides());
                if (s.isEmpty()) s = Manifest.sides(needed, needed);
                if (!s.equals(sides.get(e.getKey()))) {
                    sides.put(e.getKey(), s);
                    changed = true;
                }
            }
        }
        TreeMap<String, Lock.Entry> result = new TreeMap<>();
        entries.forEach((key, e) -> {
            Manifest.Content c = manifest.content().get(key);
            result.put(key, e.withSides(sides.getOrDefault(key, e.sides()))
                    .withOptional(c != null && c.isOptional(), c == null ? null : c.group()));
        });
        return result;
    }

    /** A locked entry as a resolution, depending on whatever the lock says it required. */
    private static Source.Resolution keep(String key, Map<String, Lock.Entry> locked) {
        List<Source.Dependency> deps = new ArrayList<>();
        locked.values().forEach(d -> {
            if (d.requiredBy() != null && d.requiredBy().contains(key)) {
                deps.add(new Source.Dependency(d.projectId(), d.versionId(), false));
            }
        });
        return new Source.Resolution(ref(key), locked.get(key).withRequiredBy(null), "", deps);
    }

    /** Keeps the evoker.json entries and whatever they (transitively) require; drops the rest, cycles included. */
    static Map<String, Lock.Entry> prune(Map<String, Lock.Entry> entries, Set<String> roots) {
        TreeMap<String, Lock.Entry> kept = new TreeMap<>();
        entries.forEach((key, e) -> {
            if (roots.contains(key)) kept.put(key, e);
        });
        boolean grew = true;
        while (grew) {
            grew = false;
            for (Map.Entry<String, Lock.Entry> e : entries.entrySet()) {
                List<String> by = e.getValue().requiredBy();
                if (!kept.containsKey(e.getKey()) && by != null && by.stream().anyMatch(kept::containsKey)) {
                    kept.put(e.getKey(), e.getValue());
                    grew = true;
                }
            }
        }
        // drop requiredBy links to removed entries
        kept.replaceAll((key, e) -> e.requiredBy() == null ? e
                : e.withRequiredBy(e.requiredBy().stream().filter(kept::containsKey).collect(Collectors.toList())));
        return kept;
    }

    /** Does the locked entry still match what evoker.json asks for (version, type, side, optional)? finish sets the group. */
    static boolean satisfies(Lock.Entry locked, Manifest.Content wanted, Manifest manifest) {
        if (wanted.type() != null && !wanted.type().equals(locked.type())) return false;
        if (wanted.side() != null
                && !Manifest.sides(Manifest.sides(wanted.side()), manifest.sides()).equals(locked.sides())) return false;
        if (wanted.isOptional() != Boolean.TRUE.equals(locked.optional())) return false;
        if (wanted.url() != null) return wanted.url().equals(locked.url());
        return wanted.version() == null || wanted.version().equals("latest")
                || wanted.version().equals(locked.version()) || wanted.version().equals(locked.versionId());
    }

    static String source(String key) {
        return key.substring(0, key.indexOf(':'));
    }

    static String ref(String key) {
        return key.substring(key.indexOf(':') + 1);
    }

    private Source sourceNamed(String name) {
        Source s = sources.get(name);
        if (s == null) throw new EvokerException("unknown source \"" + name + "\" (known: " + sources.keySet() + ")");
        return s;
    }
}
