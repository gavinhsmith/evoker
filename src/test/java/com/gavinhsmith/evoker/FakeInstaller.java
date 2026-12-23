package com.gavinhsmith.evoker;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

/**
 * Stands in for the Quilt and NeoForge installers: records its arguments and writes what the real ones
 * produce, with FakeServer as the server.
 */
public class FakeInstaller {
    static final String ARGS = "installer-args.txt";
    static final String OUTPUT = "fake installer: installing";

    public static void main(String[] args) throws IOException {
        Compat.writeString(Paths.get(ARGS), String.join(" ", args));
        System.out.println(OUTPUT);
        if (args[0].equals("install")) {
            Files.write(Paths.get("quilt-server-launch.jar"), FakeServer.jar());
        } else if (args[0].equals("--rev")) {
            // BuildTools: --rev <build> --compile spigot --output-dir <dir> --final-name <name> --nogui
            Files.write(Paths.get(args[5], args[7]), FakeServer.jar());
        } else {
            String build;
            try (InputStream in = FakeInstaller.class.getResourceAsStream("/neoforge-build.txt")) {
                build = new String(Compat.readAllBytes(in));
            }
            Path libs = Files.createDirectories(Paths.get("libraries/net/neoforged/neoforge/" + build));
            Files.write(Paths.get("neoforge-fake-server.jar"), FakeServer.jar());
            Compat.writeString(libs.resolve("win_args.txt"), "-jar neoforge-fake-server.jar");
            Compat.writeString(libs.resolve("unix_args.txt"), "-jar neoforge-fake-server.jar");
            Compat.writeString(Paths.get("user_jvm_args.txt"), "# Xmx and Xms go here\n-Xms16M\n");
        }
    }
}
