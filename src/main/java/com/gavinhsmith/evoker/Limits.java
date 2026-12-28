package com.gavinhsmith.evoker;

/** How much evoker takes from outside before giving up: how long it waits on a server. */
final class Limits {
    private Limits() {}

    /** Waiting for a connection, and for the next bytes of a response (not for all of it: mods can be big). */
    static final int CONNECT_MILLIS = 15_000, READ_MILLIS = 60_000;
}
