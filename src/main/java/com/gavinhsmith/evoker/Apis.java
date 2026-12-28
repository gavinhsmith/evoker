package com.gavinhsmith.evoker;

/** Base URLs of every upstream API, so tests can point them at a local server. */
final class Apis extends Value {
    static final Apis DEFAULT = new Apis(
            "https://piston-meta.mojang.com",
            "https://fill.papermc.io",
            "https://api.purpurmc.org",
            "https://meta.fabricmc.net",
            "https://meta.quiltmc.org",
            "https://maven.neoforged.net",
            "https://hub.spigotmc.org",
            "https://api.modrinth.com",
            "https://hangar.papermc.io",
            "https://api.cfwidget.com",
            "https://api.github.com");

    private final String mojang;
    private final String paper;
    private final String purpur;
    private final String fabric;
    private final String quilt;
    private final String neoforge;
    private final String spigot;
    private final String modrinth;
    private final String hangar;
    private final String cfwidget;
    private final String github;

    Apis(String mojang, String paper, String purpur, String fabric, String quilt, String neoforge, String spigot,
            String modrinth, String hangar, String cfwidget, String github) {
        this.mojang = mojang;
        this.paper = paper;
        this.purpur = purpur;
        this.fabric = fabric;
        this.quilt = quilt;
        this.neoforge = neoforge;
        this.spigot = spigot;
        this.modrinth = modrinth;
        this.hangar = hangar;
        this.cfwidget = cfwidget;
        this.github = github;
    }

    String mojang() {
        return mojang;
    }

    String paper() {
        return paper;
    }

    String purpur() {
        return purpur;
    }

    String fabric() {
        return fabric;
    }

    String quilt() {
        return quilt;
    }

    String neoforge() {
        return neoforge;
    }

    String spigot() {
        return spigot;
    }

    String modrinth() {
        return modrinth;
    }

    String hangar() {
        return hangar;
    }

    String cfwidget() {
        return cfwidget;
    }

    String github() {
        return github;
    }

    @Override
    Object[] values() {
        return new Object[] {mojang, paper, purpur, fabric, quilt, neoforge, spigot, modrinth, hangar, cfwidget,
                github};
    }
}
