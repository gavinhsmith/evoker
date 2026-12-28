# Content Sources

Content entries in `evoker.json` are keyed `source:name`. With no prefix, the source is `modrinth`:

```sh
evoker add sodium                       # modrinth:sodium, latest
evoker add modrinth:terralith@2.5.8     # pinned
evoker add hangar:ViaVersion
evoker add sodium lithium iris          # several at once
evoker add url:geyser https://…/spigot --type plugin
```

A version is `latest` or pinned: the version number Modrinth or Hangar shows, or its version id. Each entry resolves to one version, used on every side it is installed on.

## Types

| Type | Server | Client |
|---|---|---|
| `mod` | `mods/` | `minecraft/mods/` |
| `plugin` | `plugins/` | – |
| `datapack` | `<level-name>/datapacks/` | – |
| `resourcepack` | `server.properties` (see [Resource packs](#resource-packs)) | `minecraft/resourcepacks/` |
| `shaderpack` | – | `minecraft/shaderpacks/` |

Usually the source says what a project is. When a Modrinth project is published as more than one type, evoker picks in this order: a mod or plugin for the pack's loader, then a data pack, then a resource pack. `--type` overrides that.

### File names

Installed files keep the name their author gave them, e.g. `sodium-fabric-0.6.13+mc1.21.4.jar`, as some mods look for others by file name. It is the last part of the entry's URL in `evoker.lock`.

- An entry is called `<source>-<projectId>.jar` (or `.zip`) instead when its URL has no usable name, such as a `url:` entry ending in `/download`, or when two entries of the pack have the same one. Characters a file name can't have (`/ \ : < > " | ? *`) become `-` in it, so a `url:My/Mod` entry is `url-My-Mod.jar`.
- A different file with that name that evoker didn't install is left alone, with a warning; the entry gets the other name.
- evoker 0.10.0 and older called every file `<source>-<projectId>`. Newer ones rename those the next time the pack is installed or synced, without downloading them again. If a config in your pack mentions such a name (a resource pack in `options.txt`, say), change it to the new one.

## Sides

Every entry is installed on the client, the server, or both. evoker works it out; `--side` overrides it.

| Type | Side |
|---|---|
| `plugin`, `datapack` | server |
| `resourcepack`, `shaderpack` | client |
| `mod` | from Modrinth's `client_side` / `server_side`, below |

| `client_side` | `server_side` | Side |
|---|---|---|
| required or optional | required or optional | both |
| required or optional | unsupported | client |
| unsupported | required or optional | server |

A mod goes on every side it doesn't mark `unsupported`. Modrinth's `optional` means the mod works on that side without being needed there, and some mods that say so are needed after all (Create is `optional` on the client, but players need it to join a Create server), so evoker installs it. `unknown` counts as `optional`. Use `--side` to keep a mod off a side it doesn't need. Then the pack's own `side` applies: on a `server` pack a `both` mod is installed on the server only, and adding something that runs only on a side the pack doesn't have is an error.

Data packs have no client side: Minecraft loads them per world, and client worlds are the player's own.

## Optional entries

`--optional` (or `"optional": true`) lets players choose. Clients ask when the pack is installed, and when a new optional entry appears in an update (see [Clients](Clients#optional-content)). Servers always install optional entries that run on the server: a client that chose a mod that needs the server side can then still join.

An optional entry that isn't chosen brings none of its dependencies.

### Groups

Optional entries with the same `"group"` are one choice for players: all of them or none.

```sh
evoker add iris complementary-reimagined bsl-shaders --group "Shaders"
```

- `--group` makes the entries optional. The group's name is what players see, with the titles of what is in it. Names must match exactly: `Shaders` and `shaders` are two groups.
- To group entries the pack already has, give them the same `"group"` in [`evoker.json`](evoker-json#content), then run `evoker update`.
- An entry added to a group later follows the answer the player gave for the group, without asking again. Players are asked again when a group is made of entries they had answered differently.
- Only what runs on the client is part of the choice; servers install all of it.

## Modrinth

Mods, plugins, data packs, resource packs and shaders from [modrinth.com](https://modrinth.com). No account or API key needed.

### Which version is picked

Versions are filtered to the pack's game version, then to what runs on its loader:

| `loader` | Modrinth loaders accepted (server) | (client) |
|---|---|---|
| fabric | fabric | fabric |
| quilt | quilt, fabric | quilt, fabric |
| neoforge | neoforge | neoforge |
| spigot | spigot, bukkit | – (vanilla client) |
| paper | paper, spigot, bukkit | – (vanilla client) |
| purpur | purpur, paper, spigot, bukkit | – (vanilla client) |
| vanilla | – | – |

Resource packs, data packs and shaders don't depend on the loader (shaders do need a shader mod such as Iris on the client: add it).

`latest` takes the newest release, or the newest version of any kind if there is no release. A pinned version that isn't marked compatible with the game version is still used, with a warning.

## Dependencies

Required dependencies are resolved automatically and recursively. They go into `evoker.lock` only (with `requiredBy`), not into `evoker.json`. A dependency is installed on the sides of the entries that need it, where it supports that side.

| Modrinth dependency type | evoker |
|---|---|
| required | added (recursively) |
| optional | skipped |
| embedded | skipped (already inside the jar) |
| incompatible | warning if both are in the pack |

- An entry you list in `evoker.json` always wins over a version a dependency asks for.
- If two entries need different exact versions of the same dependency, the newer one is used, with a warning.
- A dependency hosted outside Modrinth can't be added automatically; evoker warns so you can add it yourself.
- A required dependency that can't be resolved (gone from Modrinth, or no version for the pack's game and loader) fails the `add`. `add --force` adds the entry anyway and leaves that dependency out: with a warning when you add it, quietly on later updates and other changes. Use it when you know the mod works without it, or add the dependency yourself (e.g. as a `url:` entry).
- `remove` deletes an entry and every dependency nothing else needs anymore.

### Leaving out a dependency

An entry's `"exclude"` lists dependencies that aren't installed for it: ones it works without, or that something else in the pack provides. For example, SpellTrigger requires an unofficial port of TaCZ, and the pack has the official one:

```sh
evoker add timeless-and-classics-zero
evoker add spelltrigger --exclude tacz-1.21.1     # several: --exclude a,b
```

- For an entry the pack already has, write it in [`evoker.json`](evoker-json#content) and run `evoker update`. Do the same after removing an exclusion.
- It covers what the entry itself requires. For a dependency of a dependency, add the one in between to the pack, with its own `exclude`.
- Another entry that requires it still brings it in: exclude it there too.
- To find such clashes, evoker warns when two jars in `mods/` declare the same mod id. It looks when a server or client installs or syncs the pack, as pack commands don't download mods.
- evoker doesn't check that the entry works without it. It warns about an exclusion the entry doesn't need (anymore).

## Resource packs

Clients install resource packs into the instance. A **server** doesn't host one: `server.properties` points players at a URL. For a resource pack whose side includes `server`, `server install` and `server sync` set `resource-pack` to its download URL and `resource-pack-sha1` to its SHA-1, and nothing else in `server.properties`. `server.properties` holds a single pack: with more than one, evoker uses the first and warns.

## Hangar

Paper plugins from [hangar.papermc.io](https://hangar.papermc.io), keyed `hangar:<slug>` (the slug is case-sensitive, as shown on Hangar). Always server-side.

- Only for `paper` and `purpur` packs (Hangar plugins may use Paper-only APIs).
- `latest` is the newest version in the **Release** channel for the game version, or the newest version of any channel if there is no release. A pinned value is the Hangar version name, e.g. `5.0.3`.
- Required plugin dependencies hosted on Hangar are added automatically. Ones that only link elsewhere produce a warning; add them yourself.
- Some Hangar versions are only an external link with no checksum. evoker downloads the file once when the entry is added or updated, and locks its SHA-256.

## URL

Any file from a URL, for things on neither Modrinth nor Hangar:

```sh
evoker add url:geyser https://download.geysermc.org/v2/projects/geyser/versions/latest/builds/latest/downloads/spigot --type plugin
evoker add url:my-shader https://example.com/MyShader.zip --type shaderpack --optional
```

```json
"url:geyser": { "url": "https://…/spigot", "type": "plugin", "side": "server" }
```

- The type is required. `--side` is required for `mod` and `resourcepack`; the other types imply it.
- The name becomes the key (`url:<name>`).
- No dependencies and no version checks. `url` downloads the file once, to a temporary location, and locks its SHA-256.
- Installs that download a file no longer matching the lock (the file at that URL changed) keep what is installed and warn. The pack author's `update` re-downloads URL entries and accepts new files, so "latest" style links work.
- Plain `http://` works, with a warning.

## CurseForge

evoker doesn't download from CurseForge, but it can find the file you need:

```sh
evoker add curseforge:sodium                    # the last part of the project's address
evoker add curseforge:394468                    # or its project id
evoker add curseforge:my-pack --type resourcepack
```

It prints the newest file for the pack's game version and loader (a release, if there is one) with the link to its page. If Modrinth has a project with the same name for your pack, it says so: when it's the same project, add that one. Otherwise download the file, put it online if its license allows that, and add it with the `evoker add url:` command it prints.

- Nothing is added to the pack, and the command exits with `1`.
- The same name can be a mod and, say, a resource pack: `--type` picks which one. Without it, mods come first (plugins, in a plugin server's pack).
- The dependencies aren't known. Look for them on the project's page.
- The lookup goes through [CFWidget](https://cfwidget.com), which isn't part of CurseForge or evoker. It can lag a little behind CurseForge.

## Modpacks (.mrpack)

`evoker import` writes a new pack from a [Modrinth modpack](https://modrinth.com/modpacks):

```sh
evoker import cobblemon-fabric        # a modpack's Modrinth slug: its newest release
evoker import ./MyPack-1.2.mrpack     # a local file
evoker import https://…/MyPack.mrpack # a URL
```

1. **Pack:** `name`, `description` (its `summary`), game version, `loader` and `build` come from the modpack (`fabric-loader`, `quilt-loader`, `neoforge`, or vanilla); `side` is `both`. Forge packs aren't supported.
2. **Files:** every file becomes an entry. Its side and `optional` come from the file's `env` (`client` / `server`: `required`, `optional` or `unsupported`); `optional` on the client makes the entry optional.
   - Files Modrinth recognizes (by hash) become `modrinth:<slug>` entries **pinned to the modpack's version**, so they upgrade like any other entry.
   - Other files become `url:<file name>` entries.
3. **Overrides** (`overrides/`, `client-overrides/`, `server-overrides/`: configs, mostly) are copied into the pack folder as they are. See [Overrides](Overrides).

A modpack or Prism instance zip with more than 100,000 files, or that unpacks to more than 8 GiB, is refused (a zipped evoker pack: more than 1 GiB), as is a JSON file in it over 64 MiB.

A required dependency that isn't in the modpack and can't be resolved doesn't stop the import: it is left out with a warning, and the entry that needs it gets `"force": true` (see [`force`](evoker-json)). Some mods for several loaders list one that only another loader needs, like Zoomify with Kotlin for Forge.

Runs in an empty folder (it refuses if `evoker.json` exists). The import is one-time: afterwards the modpack isn't tracked.

## Packwiz packs

`evoker import` also reads a [packwiz](https://packwiz.infra.link) pack: its `pack.toml`, at a URL or on disk, or the folder holding it.

```sh
evoker import https://raw.githubusercontent.com/me/pack/main/pack.toml
evoker import ./my-packwiz-pack
```

1. **Pack:** `name`, `author`, `description`, the Minecraft version and the loader (`fabric`, `quilt`, `neoforge`) come from `pack.toml`; `side` is `both`. Forge packs aren't supported.
2. **Mods, resource packs, shaders** (the `.pw.toml` metafiles) become entries, the same way as `.mrpack` files: files Modrinth recognizes by their sha512 become pinned `modrinth:` entries, others with a download URL become `url:` entries.
   - A metafile's `side = "client"` or `"server"` is kept. `side = "both"` is packwiz's default, so it says nothing: evoker works the side out from Modrinth instead (url entries stay on both sides).
   - `[option] optional = true` makes the entry optional.
   - CurseForge-only files (no download URL) are skipped, with a warning.
3. **Other files** in `index.toml` (configs, mostly) are checked against their hash and copied into the pack's `overrides/`.

## Prism instances

`evoker import` also reads a [Prism Launcher](https://prismlauncher.org) instance: its folder, a zip of it (Prism's **Export Instance**, at a URL or on disk), or `prism:<name>` for an instance in your Prism instances folder (see [Clients](Clients#setup) for how evoker finds it).

```sh
evoker import "prism:My Instance"
evoker import "./My Instance.zip"
evoker import ~/.local/share/PrismLauncher/instances/my-instance --options-txt
```

1. **Pack:** `name` comes from `instance.cfg`; the Minecraft version and the loader (`fabric`, `quilt`, `neoforge`, or vanilla) from `mmc-pack.json`; `side` is `both`. Forge instances aren't supported.
2. **Mods, resource packs, shaders** in the instance's `minecraft/` folder (`mods/*.jar`, `resourcepacks/*.zip`, `shaderpacks/*.zip`) become entries. Disabled mods (`.jar.disabled`) are imported like the others.
   - Files Modrinth recognizes by their sha512 become pinned `modrinth:` entries. evoker works their side out from Modrinth.
   - For files installed through Prism's mod browser, Prism keeps a metafile (`mods/.index/*.pw.toml`, or for shaders `shaderpacks/*.pw.toml`; packwiz's format). Its side and `optional` are read the same way as a [packwiz](#packwiz-packs) pack's, and its download URL makes a file Modrinth doesn't know a `url:` entry.
   - Files Modrinth doesn't know and that have no download URL (CurseForge-only or hand-added jars) are skipped, with a warning listing them: add them with `evoker add url:`. Resource pack folders (not zipped) are skipped too.
3. **Configs:** `config/`, `defaultconfigs/` and `kubejs/` are copied into the pack's `overrides/`. With `--options-txt`, `options.txt` (video settings, keybinds) goes into `client-overrides/`; without it, it stays out, since it's the player's own. Worlds, screenshots, logs and the rest of the instance are never imported.

**An instance made from a Modrinth modpack** (installed through Prism's Modrinth browser) asks whether to import that modpack from Modrinth instead, at the version the instance has, or the instance as it is now, with any mods and configs changed in Prism. Without a console to ask in, it imports the instance and prints the command for the original (`evoker import modrinth:<id>`).

An instance of an evoker pack (installed with `evoker install`, or [exported](Clients#sharing-an-instance-export-prism)) is refused, naming the pack it comes from.

## Exporting

`evoker export` writes the pack in another format, for launchers and tools that don't run evoker. It changes nothing in the pack.

```sh
evoker export mrpack                  # My Pack.mrpack, for the Modrinth App, Prism and others
evoker export packwiz                 # a packwiz pack in packwiz/
evoker export packwiz ../my-pack-pw   # somewhere else
```

- Only `vanilla`, `fabric`, `quilt` and `neoforge` packs: the formats can't describe a plugin server.
- Mods, resource packs and shaders are exported with their locked versions, under the [names](#file-names) evoker installs them with. Plugins and data packs are left out, with a warning.
- **mrpack:** the pack's description becomes its `summary`; the format has no place for the author. Each entry's `env` comes from its sides: `required` where it runs, `unsupported` where it doesn't, and `optional` on the client for optional entries (without their groups, which the format doesn't have). The format needs each file's sha1, sha512 and size, so every file is downloaded once and checked against its locked hash; a file that changed upstream fails the export. The override folders go in as they are.
- **packwiz:** the pack's author and description, and a `.pw.toml` per entry with its side, locked hash, `[option]` for optional entries (without their groups) and `[update.modrinth]` for Modrinth ones; nothing is downloaded. `overrides/` become plain files. packwiz's plain files have no side, so `client-overrides/` and `server-overrides/` are left out, with a warning.
- The version (`versionId`, packwiz `version`) is the start of `evoker.lock`'s sha256, so it changes exactly when the pack does.
- Exporting packwiz into a folder that holds an earlier export replaces it (other files there, like `.git` or a README, stay). Any other non-empty folder is refused.
