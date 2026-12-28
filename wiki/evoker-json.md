# evoker.json

Describes a pack: the game, the loader, and the content. The pack author writes it (mostly through [commands](Commands)); servers and clients only read it.

A pack is a folder:

| File | |
|---|---|
| `evoker.json` | This file. |
| `evoker.lock` | Exactly which files the pack resolves to. Written by evoker. See [evoker.lock](evoker-lock). |
| `icon.png` or `icon.jpg` | Optional. Used as the Prism instance icon. |
| `README.md` | Optional. Shown to players before their first launch installs the pack. See [Messages](Clients#messages-from-the-pack). |
| `UPDATE.md` | Optional. Shown to players with the next update. See [Messages](Clients#messages-from-the-pack). |
| `overrides/`, `client-overrides/`, `server-overrides/` | Optional. Files installed as they are, mostly configs. See [Overrides](Overrides). |

Publish the folder anywhere that serves plain files (a GitHub repo works: `https://raw.githubusercontent.com/<you>/<pack>/main/`). That folder URL is the **pack URL**. A `.zip` of the folder works too (see [Pack URLs](Commands#pack-urls)).

```json
{
  "$schema": "https://raw.githubusercontent.com/gavinhsmith/evoker/release/schema/evoker-4.json",
  "format": 4,
  "name": "My Pack",
  "author": "Your name",
  "description": "A small vanilla-like pack for friends.",
  "side": "both",
  "game": { "version": "1.21.4", "loader": "fabric", "build": "latest" },
  "content": {
    "modrinth:lithium": "latest",
    "modrinth:sodium": "latest",
    "modrinth:terralith": "2.5.8",
    "modrinth:distanthorizons": { "version": "latest", "optional": true },
    "modrinth:some-mod": { "version": "latest", "side": "client" },
    "url:geyser": { "url": "https://…/Geyser-Spigot.jar", "type": "plugin", "side": "server" }
  }
}
```

## `$schema`

Written by evoker: the [JSON Schema](https://json-schema.org) of this file. Editors that support it (VS Code and the JetBrains IDEs, for example) use it to suggest and explain keys and to underline mistakes, such as a misspelled key, which evoker itself ignores. It changes nothing about the pack. A pack made before evoker 0.14.0 gets the line the next time a command changes `evoker.json`; you can also add it yourself.

## `format`

Written by evoker: the pack format version, which `evoker.lock` has too. See [Formats](Formats). A pack written by hand can leave it out.

## `name` (required)

The pack's display name. It names the Prism instance and is how `evoker client` commands refer to the pack.

## `author`

Optional: who made the pack, as you want players to see it. Shown before a pack's [first launch](Clients#the-first-launch) and by `evoker list`.

## `description`

Optional: what the pack is, in a sentence or two, with **bold**, *italics* and links in Markdown if you like. Shown in the same places (as you wrote it by `evoker list`). Longer text belongs in the pack's `README.md`.

Set both with `evoker create --author "…" --description "…"`, or write them into `evoker.json`; publishing them is enough, there is nothing to update.

## `side` (required)

What the pack is for: `server`, `client` or `both`. Set by `evoker create`.

- A `server` pack can't be installed as a client, and the other way round.
- Content that only runs on a side the pack doesn't have is refused by `add`.

## `game` (required)

| Key | Meaning |
|---|---|
| `version` | Minecraft version, e.g. `1.21.4`. Changed by `evoker upgrade`. |
| `loader` | `vanilla`, `fabric`, `quilt`, `neoforge`, `paper`, `purpur` or `spigot`. See [Server Software](Server-Software). |
| `build` | `latest` (default) or a pinned build: loader version for Fabric/Quilt/NeoForge, build number for Paper/Purpur/Spigot. Ignored for vanilla. |

The client side runs the same loader for `fabric`, `quilt` and `neoforge`. For `paper`, `purpur`, `spigot` and `vanilla` the client is vanilla Minecraft: plugins go to the server only, and players get resource packs and shaders.

## `jvm`

How you suggest running the pack, per side; both sides and both keys are optional. Set it with [`evoker jvm`](Commands#pack).

```json
"jvm": {
  "client": { "memory": "6G" },
  "server": { "memory": "8G", "args": ["-XX:+UseZGC"] }
}
```

| Key | Meaning |
|---|---|
| `memory` | The most memory the game may use (Java's `-Xmx`), like `6G` or `6144M`. |
| `args` | Other Java flags, one per item. `-Xmx` and `-Xms` aren't allowed here; use `memory`. |

These are defaults, and whoever runs the pack has the last word:

- **Servers** use them on every start, unless the server's own [settings](Configuration#server-settings) say otherwise.
- **Prism instances** get them once, when the instance is made. After that they are the player's to change in Prism; if you change yours, the update window says so.

Java doesn't start with a flag it doesn't know, so only add ones that work on every Java version your pack runs on. Exports to `.mrpack` and packwiz leave `jvm` out, as those formats have no place for it.

## `content`

Keyed `source:name`. With no prefix the source is `modrinth`; the others are `hangar` and `url`. See [Content Sources](Content-Sources).

The short form is just the version: `"latest"`, or a pinned version (the version number Modrinth or Hangar shows). The long form is an object:

| Key | Meaning |
|---|---|
| `version` | `latest` or a pinned version. Not used by `url` entries. |
| `side` | `client`, `server` or `both`. Optional: evoker works it out from the source (see [Sides](Content-Sources#sides)); set it only to override. Required for `url` entries that are mods. |
| `optional` | `true` lets players choose whether to install it. Servers always install it if it runs there. Default `false`. |
| `group` | A name, e.g. `"Shaders"`: optional entries with the same one are a single choice for players (see [Groups](Content-Sources#groups)). Makes the entry `optional`. |
| `type` | `mod`, `plugin`, `datapack`, `resourcepack` or `shaderpack`. Required for `url` entries; for other sources only when the project is published as more than one type. |
| `url` | `url` entries only: where the file is downloaded from. |
| `force` | `true` (set by `add --force`): dependencies of this entry that can't be resolved (not on the source, or no version for this game and loader) are left out of the lock instead of failing (with a warning when the entry is added, quietly afterwards). The rest of its dependencies resolve as usual. Default `false`. |
| `exclude` | A list of dependencies not to install for this entry, e.g. `["modrinth:tacz-1.21.1"]` (see [Leaving out a dependency](Content-Sources#leaving-out-a-dependency)). |

Only list what you want; dependencies are resolved into `evoker.lock` automatically.

## What isn't here

`evoker.json` describes content, never how a particular server or client runs it. The one exception is [`jvm`](#jvm), and those are only suggestions. Which Java, `server.properties`, `eula.txt` and similar belong to whoever runs the server; see [Servers](Servers) and [Configuration](Configuration).
