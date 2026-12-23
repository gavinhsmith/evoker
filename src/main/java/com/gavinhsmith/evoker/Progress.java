package com.gavinhsmith.evoker;

/** Hears how installing a pack's files goes: {@link Dialogs.ProgressWindow} shows it to players. */
interface Progress extends AutoCloseable {
    Progress NONE = new Progress() { };

    /** How many files there are, those already in place included; next is called before each. */
    default void total(int files) {}

    default void next() {}

    /** The current file has to be downloaded. */
    default void file(String name) {}

    /** How much of it is there; length is -1 when the server doesn't say. */
    default void bytes(long read, long length) {}

    @Override
    default void close() {}
}
