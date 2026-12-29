package com.gavinhsmith.evoker;

/** Hears how installing a pack's files goes, from several threads: {@link Dialogs.ProgressWindow} shows it to players. */
interface Progress extends AutoCloseable {
    Progress NONE = new Progress() { };

    /** How many files there are, those already in place included. */
    default void total(int files) {}

    /** One more of them is there, or given up on. */
    default void next() {}

    /** Up to this many files are about to be downloaded at once. */
    default void atOnce(int downloads) {}

    /** A file, named as in file, is going to be downloaded; or, later, how long the server says it is. */
    default void expect(String name, long length) {}

    /** A file's download starts; closing what this returns ends it. */
    default Download file(String name) {
        return Download.NONE;
    }

    @Override
    default void close() {}

    interface Download extends AutoCloseable {
        Download NONE = new Download() { };

        /** How much of it is there; length is -1 when the server doesn't say. */
        default void bytes(long read, long length) {}

        @Override
        default void close() {}
    }
}
