package com.gavinhsmith.evoker;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.beans.ConstructorProperties;
import java.util.ArrayList;
import java.util.List;

/** A pack's "jvm": how its author suggests running the game, per side. Whoever runs it can choose otherwise. */
final class Jvm extends Value {
    private final Options client;
    private final Options server;

    @ConstructorProperties({"client", "server"})
    Jvm(Options client, Options server) {
        this.client = client == null || client.isEmpty() ? null : client;
        this.server = server == null || server.isEmpty() ? null : server;
    }

    Options client() {
        return client;
    }

    Options server() {
        return server;
    }

    /** The options of a side, never null. */
    static Options of(Manifest manifest, String side) {
        Jvm jvm = manifest.jvm();
        Options options = jvm == null ? null : side.equals("client") ? jvm.client : jvm.server;
        return options == null ? new Options(null, null) : options;
    }

    @Override
    Object[] values() {
        return new Object[] {client, server};
    }

    /** memory is the most the game may use (-Xmx), like 6G or 6144M, or null; args are the other flags. */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    static final class Options extends Value {
        private final String memory;
        private final List<String> args;

        @ConstructorProperties({"memory", "args"})
        Options(String memory, List<String> args) {
            this.memory = memory == null ? null : checkMemory(memory);
            this.args = args == null ? Compat.listOf() : Compat.copyOf(args);
            for (String arg : this.args) {
                if (!arg.matches("-[^\\p{Cntrl}\"]+")) {
                    throw new EvokerException("\"" + arg + "\" isn't a JVM flag: each starts with - and is one item, without quotes");
                }
                // A -Xms above the memory someone chose for themselves would keep Java from starting.
                if (arg.startsWith("-Xmx") || arg.startsWith("-Xms")) {
                    throw new EvokerException("set memory instead of the flag " + arg);
                }
            }
        }

        String memory() {
            return memory;
        }

        List<String> args() {
            return args;
        }

        boolean isEmpty() {
            return memory == null && args.isEmpty();
        }

        int megabytes() {
            int number = Integer.parseInt(memory.substring(0, memory.length() - 1));
            return memory.endsWith("G") ? number * 1024 : number;
        }

        @Override
        Object[] values() {
            return new Object[] {memory, args};
        }

        /** "6G of memory, -XX:+UseZGC" */
        String describe() {
            List<String> parts = new ArrayList<>();
            if (memory != null) parts.add(memory + " of memory");
            if (!args.isEmpty()) parts.add(String.join(" ", args));
            return parts.isEmpty() ? "nothing set" : String.join(", ", parts);
        }
    }

    /** An amount of memory as Java takes it, upper case. */
    static String checkMemory(String memory) {
        if (!memory.matches("[1-9]\\d{0,5}[mMgG]")) throw new EvokerException("memory is an amount like 6G or 6144M, not " + memory);
        return memory.toUpperCase(java.util.Locale.ROOT);
    }

    /**
     * The flags a server runs with: its own settings (memory "" and args null when not set), else the pack's. Its own
     * args may set the memory too, as they had to before there was a setting for it.
     */
    static List<String> serverArgs(Options pack, String memory, List<String> args) {
        boolean own = args != null && args.stream().anyMatch(a -> a.startsWith("-Xm"));
        if (memory.isEmpty() && !own && pack.memory() != null) memory = pack.memory();
        List<String> flags = new ArrayList<>();
        if (!memory.isEmpty()) flags.add("-Xmx" + memory);
        flags.addAll(args != null ? args : pack.args());
        return flags;
    }
}
