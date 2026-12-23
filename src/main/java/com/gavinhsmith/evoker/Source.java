package com.gavinhsmith.evoker;

import java.util.List;

/** A content provider (Modrinth, Hangar, URL). */
interface Source {
    /**
     * Resolves one project to one version.
     *
     * @param ref            slug or project id (for url entries, the entry name)
     * @param wanted         the evoker.json entry: "latest" or a pinned version (and maybe a type), or {url, type}
     * @param exactVersionId a specific version id (from the lock or a dependency), or null
     */
    Resolution resolve(String ref, Manifest.Content wanted, String exactVersionId, Manifest.Game game);

    /** Told what is about to be resolved, to look it up in few requests. Never fails on a single entry. */
    default void prepare(List<Lookup> lookups, Manifest.Game game) {}

    /** The name a project has in evoker.json, for a dependency's project id. */
    default String slug(String projectId) {
        return projectId;
    }

    /** What resolve will be called with, and the entry's locked version (or null). */
    static final class Lookup extends Value {
        private final String ref;
        private final Manifest.Content wanted;
        private final String exactVersionId;
        private final Lock.Entry locked;

        Lookup(String ref, Manifest.Content wanted, String exactVersionId, Lock.Entry locked) {
            this.ref = ref;
            this.wanted = wanted;
            this.exactVersionId = exactVersionId;
            this.locked = locked;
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

        Lock.Entry locked() {
            return locked;
        }

        @Override
        Object[] values() {
            return new Object[] {ref, wanted, exactVersionId, locked};
        }
    }

    /**
     * A resolved version. entry.sides is where the project itself says it runs; entry.hash is the upstream
     * checksum, or null if there is none. published is sortable (ISO-8601) and only used to pick the newer of
     * two conflicting versions.
     */
    static final class Resolution extends Value {
        private final String slug;
        private final Lock.Entry entry;
        private final String published;
        private final List<Dependency> dependencies;

        Resolution(String slug, Lock.Entry entry, String published, List<Dependency> dependencies) {
            this.slug = slug;
            this.entry = entry;
            this.published = published;
            this.dependencies = dependencies;
        }

        String slug() {
            return slug;
        }

        Lock.Entry entry() {
            return entry;
        }

        String published() {
            return published;
        }

        List<Dependency> dependencies() {
            return dependencies;
        }

        @Override
        Object[] values() {
            return new Object[] {slug, entry, published, dependencies};
        }

        Resolution withEntry(Lock.Entry entry) {
            return new Resolution(slug, entry, published, dependencies);
        }
    }

    /** A dependency on another project of the same source. versionId is null when any version will do. */
    static final class Dependency extends Value {
        private final String projectId;
        private final String versionId;
        private final boolean incompatible;

        Dependency(String projectId, String versionId, boolean incompatible) {
            this.projectId = projectId;
            this.versionId = versionId;
            this.incompatible = incompatible;
        }

        String projectId() {
            return projectId;
        }

        String versionId() {
            return versionId;
        }

        boolean incompatible() {
            return incompatible;
        }

        @Override
        Object[] values() {
            return new Object[] {projectId, versionId, incompatible};
        }
    }
}
