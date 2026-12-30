# Commands

`evoker <command>` (or `java -jar evoker.jar <command>` without the launcher). Options take their value either way, `--type mod` or `--type=mod`; an unknown option is an error.

There are three groups: **pack** commands edit a pack (run them in the pack folder), **server** commands install and run a server (run them in the server folder), and **client** commands manage Prism instances (run them anywhere).

## Pack

Pack commands only change `evoker.json` and `evoker.lock`. They resolve versions and dependencies online, but **never install anything**; that's what `install` is for. (`url` downloads the file once, to a temporary location, to hash it.)

| Command | What it does |
|---|---|
| `create <name> <loader> [game_version] [--side client\|server\|both] [--author <name>] [--description <text>] [--git]` | Writes a new `evoker.json` and `evoker.lock` (with the game's exact loader build) in the current folder. Refuses if one exists. `game_version` defaults to the newest release. `--side` defaults to `server` for `paper`, `purpur` and `spigot`, and `both` otherwise. `--author` and `--description` say [who made the pack](evoker-json#author) and what it is. `--git` also runs `git init`. |
| `add <source:name>[@version]... [--type <type>] [--side <side>] [--optional] [--group <name>] [--force] [--exclude <dependency>,...]` | Adds content: `latest` unless a version is given, which pins it. `--group "Shaders"` makes it optional, as part of a [group](Content-Sources#groups) players choose as one. `--exclude` [leaves out](Content-Sources#leaving-out-a-dependency) dependencies the entry says it needs. Several at once (`add sodium lithium@0.14.3`) are looked up together, which takes fewer requests than one by one; the options go for all of them, and if one can't be added, none is. `sodium` means `modrinth:sodium`. `--type` only when the project is published as more than one type; `--side` only to override the [inferred side](Content-Sources#sides). `--optional` lets players choose. `--force` adds it even when some of its dependencies can't be resolved: those are left out, with a warning while you add it, and quietly on every later command (it's saved as [`force`](evoker-json#content)). Adding an existing entry replaces its settings, `--force` included. |
| `add url:<name> <url> --type <type> [--side <side>] [--optional] [--group <name>]` | Adds a file from a URL as `url:<name>` (the name: letters, digits, `.`, `_`, `-`). `--type` is required. `--side` is required unless the type implies it (`plugin`, `datapack`: server; `shaderpack`: client). See [Content Sources](Content-Sources#url). |
| `add curseforge:<name> [--type <type>]` | Finds the CurseForge file that fits the pack and prints its page, for you to download. Adds nothing, so it exits with `1`. See [Content Sources](Content-Sources#curseforge). |
| `jvm [client\|server]` | Shows the memory and Java flags the pack suggests. See [`jvm`](evoker-json#jvm). |
| `jvm <client\|server> memory <size>` | Suggests how much memory to give the game, e.g. `evoker jvm server memory 6G`. `default` removes the suggestion. |
| `jvm <client\|server> args <flag>...` | Suggests these Java flags, replacing the ones before, e.g. `evoker jvm server args -XX:+UseZGC`. `default` removes them. |
| `remove <name>` | Removes the entry, and every dependency nothing else needs anymore. |
| `list [--type <type>] [--output=text\|json]` | Shows the pack's name, author and description, and lists the game, loader and content (or one type of content): locked version, `latest` / `pinned`, side, `optional`, and what each dependency is required by. See [list --output=json](#list---outputjson). |
| `lock [--dry-run]` | Makes `evoker.lock` fit what you changed by hand in `evoker.json` or the [override folders](Overrides), and updates nothing else: everything that is still as you ask for keeps its version. New entries and changed pins are looked up, and entries nothing needs anymore are dropped. After changing the game version or loader, everything is looked up again. `--dry-run` prints what would change, changing nothing. |
| `update [name] [--dry-run]` | Moves `latest` entries (and the build, if `latest`) to their newest versions for the current game version. Pinned entries stay. With a name, updates only that entry, moving its pin if it has one. Re-downloads `url` entries to accept changed files. `--dry-run` prints what would change (`name: old -> new`), changing nothing. |
| `upgrade [game_version] [--dry-run]` | Moves the pack to `game_version` (default: the newest release) and everything to its newest version for it. If there are pinned entries, asks whether to upgrade them too (`--pinned` / `--keep-pinned` answer without asking). `--dry-run` prints what would change, changing nothing: pinned entries are included as if upgraded, and marked; with `--keep-pinned` they show as `kept`. |
| `check [<pack-url>] [--online] [--output=text\|json]` | Looks for mistakes in the pack before you publish it, or in a published pack, and changes nothing. See [Checking a pack](#checking-a-pack). |
| `changelog --latest` | Shows what `update` would bring, with each mod's changelog, and changes nothing. See [Changelogs](#changelogs). |
| `changelog <pack-url> [--write [--force]]` | Shows what changed since the pack was published, with what each update brings. `--write` drafts `UPDATE.md` from it. See [Changelogs](#changelogs). |
| `zip [file.zip]` | Zips the pack (default: `<pack name>.zip` here) to install from disk or publish as a [zip URL](#pack-urls): `evoker.json`, `evoker.lock`, the icon, `README.md`, `UPDATE.md` and the [override](Overrides) files, nothing else. First records any changed override files in `evoker.lock`. The same pack always makes the same zip, so zipping an unchanged pack again doesn't make clients and servers update. |
| `migrate` | Rewrites `evoker.json` and `evoker.lock` from an older evoker's format in the current one. Servers and players then need this evoker or newer to read the published pack. See [Formats](Formats). |
| `serve [--port <port>] [--url <url>]` | Hosts the pack over plain HTTP until Ctrl+C (default port `8080`), so `http://<this computer>:<port>/` is a [pack URL](#pack-urls). It also serves `/prism.zip`, the pack as a Prism instance like `export prism` makes, fetching the pack from the address it was downloaded from, or from `--url`: the address players reach it at, such as `https://pack.example.com/` behind an HTTPS reverse proxy. See [Hosting a pack](Getting-Started#hosting-it-yourself). |
| `export mrpack [file.mrpack]` / `export packwiz [folder]` | Writes the pack as a Modrinth modpack (default: `<pack name>.mrpack`) or a packwiz pack (default: `packwiz/`), for other launchers and tools. See [Exporting](Content-Sources#exporting). |
| `export prism <pack-url> [file.zip] [--full]` | Writes a Prism Launcher instance (default: `<pack name>-prism.zip`) that players import into Prism, with a copy of evoker inside: no evoker install needed. Every launch installs the pack's newest version from `<pack-url>` (where you publish the pack; a [pack URL](#pack-urls)). Warns if nothing is there yet. `--full` puts the pack's files in it too (default: `<pack name>-prism-full.zip`), for [players with a slow connection](Clients#with-the-packs-files---full). Client packs only. See [Clients](Clients#sharing-an-instance-export-prism). |
| `import <pack.mrpack \| url \| modrinth-slug \| pack.toml \| prism-instance \| prism:<name>> [--options-txt]` | Writes a new pack from a Modrinth modpack, a packwiz pack or a Prism Launcher instance (its folder, a zip of it, or by name). `--options-txt` also imports a Prism instance's `options.txt`. See [Content Sources](Content-Sources#modpacks-mrpack). Evoker packs aren't imported but installed; modpacks aren't installed but imported. |

`--output=json` works only with `list` and `--dry-run`. Errors print `error: ...` and exit with code 1; a failed command leaves `evoker.json` and `evoker.lock` unchanged. Warnings print `evoker: warning: ...` and never stop the command.

At a terminal, evoker uses colors, shows what it is looking up or downloading in a last line that goes away again, and leaves out the `evoker:` in front of its lines. Everywhere else (a pipe, a log, Prism, systemd) it prints plain lines, one per download. Set `NO_COLOR=1` to have no colors at a terminal either. For scripts, use `--output=json`: the text may change between versions.

Commands that change a pack, and `server sync`, list what changed:

```
+ modrinth:modmenu     13.0.4
+ modrinth:fabric-api  0.119.4+1.21.4  dependency of modrinth:modmenu
~ modrinth:sodium      0.6.12 -> 0.6.13
- modrinth:iris        1.8.8
2 added, 1 updated, 1 removed
```

`+` is added, `~` updated, `-` removed, and `=` a pinned entry that `upgrade` left alone.

### Upgrades never fail on content

When Modrinth, Hangar or a loader's API answers that there were too many requests (Modrinth allows 300 a minute), evoker waits as long as it asks and tries again. If it still refuses after three waits, the command stops with an error, without writing `evoker.json` or `evoker.lock`.

`update` and `upgrade` never fail because one entry has no newer (or no compatible) version: that entry keeps its locked version, with a warning. Making sure the pack works is up to you: remove the entry, wait for a release, or pin something else.

`upgrade` does fail if the loader has no build for the new game version: nothing is changed.

## Server

| Command | What it does |
|---|---|
| `server install <pack> [--accept-eula]` | Installs the pack as a server in the **current folder**: the server jar, every server-side entry, and the [`.evoker` folder](Servers#evoker-folder). Asks you to accept the Minecraft EULA unless `--accept-eula` is given. |
| `server sync [--dry-run]` | Fetches the pack again from where it was installed from, and applies the changes. `--dry-run` prints what would change, changing nothing. |
| `server start` | Prints evoker's version, runs `server sync` (unless `syncOnStart` is off), then runs the server as a child process. The console is passed through; evoker exits with the server's exit code. |
| `server command` | Prints the command `server start` runs, on one line (quoted for a shell where needed). Offline. |

See [Servers](Servers).

## Client

| Command | What it does |
|---|---|
| `install <pack>` | Creates a Prism Launcher instance for the pack, which updates before every launch. Its [first launch](Clients#the-first-launch) asks about optional entries and downloads the content. `client install <pack>` is the same. |
| `client sync <pack>` | Checks for a newer version of the pack and installs it. This is what Prism runs before every launch; there, it asks first (see [Updates on launch](Clients#updates-on-launch)). |
| `client options <pack>` | Asks about the optional entries and groups again and installs or removes them to match. Pressing Enter keeps what you have. |

`<pack>` is the pack's name or its instance folder. See [Clients](Clients).

## Everywhere

| Command | What it does |
|---|---|
| `config [path] [value]` | Shows or changes how evoker behaves. See [Configuration](Configuration). |
| `self-update [--beta \| --release] [--version <version>] [--dry-run]` | Updates evoker to the newest [release](https://github.com/gavinhsmith/evoker/releases/latest), or on the [beta channel](Getting-Started#betas) to the newest beta or release, whichever is newer. `--beta` switches to the beta channel, and `--release` back; the choice is saved as the [`channel`](Configuration#user-settings) setting. `--version 0.10.0` installs that release, newer or older, and `--beta --version 0.12.0-beta.3` that beta; nothing holds it there, so the next plain `self-update` moves on to the newest. An older evoker may refuse packs, servers and instances a newer one wrote, and one that needs a newer Java than yours isn't installed. It installs only a jar [signed](Signing) by evoker's maintainer (a beta: or by its CI) for that version, and checks it against the sha256 GitHub publishes; one from before signing (older than 0.14.0-beta.5) only by `--version`, with a warning. `--dry-run` only says whether there is one. On Windows, where a running `evoker.jar` can't be replaced, the new one waits next to it as `evoker.jar.new`, and takes its place once nothing runs from the old one: right after the command, or when a running evoker server stops (after a restart of Windows, run `self-update` again). Development builds can't update themselves. |
| `version`, `-v`, `--version` | Prints the evoker version. |
| `help`, `-h`, `--help` | Prints the command list. |

## Pack URLs

A pack URL is the folder that holds `evoker.json`, e.g. `https://raw.githubusercontent.com/me/pack/main/`. A URL ending in `/evoker.json` works too. evoker fetches `evoker.json`, `evoker.lock` and, if present, `icon.png` or `icon.jpg` from it; Prism instances also `README.md` and `UPDATE.md`. A pack without `evoker.lock` can't be installed.

A URL (or path) ending in `.zip` is the pack folder zipped, e.g. `https://example.com/pack-live.zip` or a GitHub source zip (`https://github.com/me/pack/archive/refs/heads/main.zip`). `evoker.json` sits at the zip's root or in its one top folder. Every update checks whether the zip changed since the last install or update. For a URL, evoker sends the zip's saved ETag, and if the server answers that it hasn't changed, nothing is downloaded. Otherwise evoker hashes the zip and compares it with the saved hash. Unchanged: the installed pack is used and the zip isn't unpacked. A new hash: the zip is unpacked and installed as a pack folder would be.

Use `https://` for a pack anyone outside your own network installs. Over plain `http://`, someone on the network between a player and the pack (public Wi-Fi, say) could change `evoker.lock` and swap any mod for their own. `install`, `server install` and `export prism` warn about an `http://` URL unless it's this computer or on its network: `localhost`, private, link-local and Tailscale addresses, and names without a dot or ending in `.local`, `.lan`, `.internal` or `.home.arpa`.

Anything that isn't an `http(s)://` URL is a path on disk: the pack folder, its `evoker.json`, or a `.zip` of it. Installs remember where they came from, so a local pack updates when its files change.

## Checking a pack

`evoker check` reports what is wrong with the pack in this folder. It changes nothing and doesn't go online:

```
$ evoker check
My Pack (both): fabric 1.21.4, 46 entries, 12 override files

error    evoker.json: modrinth:iris: "optinal" isn't a key evoker knows, so it does nothing; did you mean "optional"?
error    evoker.lock: modrinth:lithium: isn't locked yet; run evoker lock
warning  evoker.lock: url:geyser: downloads over plain http, which isn't encrypted

2 errors, 1 warning (downloads weren't checked; --online does)
```

- **Errors** are what players would get broken, or not as you wrote it: keys evoker doesn't know, values it can't use, an `evoker.lock` that doesn't match `evoker.json` or the [override folders](Overrides).
- **Warnings** are worth a look: an [older format](Formats), downloads over plain http, override files a pack can't install.
- **`--online`** also asks for every download, without downloading it: a file that is gone is an error. It doesn't compare the files with their locked hashes.

It exits with `1` if there are errors and `0` if not, so a script or CI can use it. Newer versions of the content aren't a problem; `evoker update --dry-run` lists those.

`zip`, `export` and `serve` run the offline check too. They show the first few errors as warnings and carry on.

### A published pack

`evoker check <pack-url>` checks what is online, as servers and players get it. It takes any [pack URL](#pack-urls), or a folder or `.zip` on disk. It also downloads the override files, which are errors if they are missing or not as locked. (If they all are, Git may be changing their line endings: add a `.gitattributes` with `* -text` to the pack.)

Run in the folder of the same pack, it also warns about what isn't the same there, such as an `evoker.lock` you forgot to push:

```
$ evoker check https://raw.githubusercontent.com/me/pack/main/
My Pack (both): fabric 1.21.4, 46 entries, 12 override files
published at https://raw.githubusercontent.com/me/pack/main/

warning  evoker.lock: isn't the same as in this folder, which has modrinth:sodium: 0.6.5 -> 0.6.13
warning  1 override file isn't the same as in this folder: overrides/config/sodium-options.json

2 warnings (downloads weren't checked; --online does)
```

GitHub's raw files can be a few minutes behind a push.

### As JSON

With `--output=json`:

```json
{
  "format": 1,
  "pack": null,
  "online": false,
  "problems": [
    { "level": "error", "file": "evoker.lock", "key": "modrinth:lithium", "message": "isn't locked yet; run evoker lock" }
  ]
}
```

`pack` is the published pack it is about, `null` for the one in this folder. `level` is `error` or `warning`. `file` is `null` for a download, and `key` is `null` when the problem isn't about one entry. The messages are for people and may change.

## Changelogs

`evoker changelog <pack-url>`, in the pack folder, compares it with the published pack and shows everything since: several updates, what you added and removed, changes by hand. It takes any [pack URL](#pack-urls), or a folder or `.zip` on disk.

```
$ evoker changelog https://raw.githubusercontent.com/me/pack/main/
Since the published pack: 1 added, 1 updated, 1 removed, 6 dependencies changed

+ Zoomify 2.15.2
    A zoom mod with infinite customizability.

~ Entity Culling 1.12.1 -> 1.12.3
    1.12.3  Fix unbound keybinds toggling culling
    1.12.2  Clamp velocity size
            Improve logging on issues

- Iris
```

- The text is what each mod's author wrote on Modrinth or Hangar for every version in between, without headings, images and links, and at most 10 lines per mod. Betas in between are left out if you go from release to release. If the old version is no longer listed, only the new one's text is shown.
- What is in the pack only as a dependency is counted, not listed.
- `url` entries have no changelog: only that the file changed.

`--write` also drafts [`UPDATE.md`](Clients#messages-from-the-pack), the message players see with the update: what is new, removed and updated, with the first line about each updated mod and a link to the rest. That line isn't always the one that matters to players, so edit it before you publish. An `UPDATE.md` that is already there is kept, unless you add `--force`.

`evoker changelog --latest` shows the same about what `evoker update` would change now, so you can read it before you update. It changes nothing. Pinned entries stay, so they aren't in it.

## list --output=json

Only the JSON goes to stdout. Content is a flat list sorted by `key`; every field is always present (`null` when it doesn't apply).

```json
{
  "format": 2,
  "game": { "version": "1.21.4", "loader": "fabric", "build": "0.16.10", "pinned": false },
  "content": [
    { "key": "modrinth:fabric-api", "type": "mod", "projectId": "P7dR8mSH", "version": "0.110.0",
      "pinned": null, "sides": ["client", "server"], "optional": false, "group": null, "requiredBy": ["modrinth:sodium"] }
  ]
}
```

| Field | Meaning |
|---|---|
| `format` | Version of this output. Changes only when fields are removed or change meaning. |
| `game.pinned` | `build` in `evoker.json` is something other than `latest`. |
| `key`, `type`, `projectId`, `version`, `sides`, `optional`, `group` | As in [evoker.lock](evoker-lock). URL entries have no `version`. |
| `pinned` | `true` / `false` for entries in `evoker.json`; `null` for dependencies and URL entries. |
| `requiredBy` | Keys of the entries that need this one. Empty for entries only you asked for. |

## update / upgrade --dry-run --output=json

```json
{
  "format": 2,
  "game": { "from": { "version": "1.21.4", "build": "0.16.10" }, "to": { "version": "1.21.5", "build": "0.16.14" } },
  "content": [
    { "key": "modrinth:sodium", "change": "updated", "from": "0.6.5", "to": "0.6.13", "pinned": false },
    { "key": "modrinth:fabric-api", "change": "added", "from": null, "to": "0.128.0", "pinned": null },
    { "key": "modrinth:terralith", "change": "kept", "from": "2.5.8", "to": "2.5.8", "pinned": true }
  ]
}
```

| Field | Meaning |
|---|---|
| `game` | `null` when the game version and build don't change. |
| `content` | Only entries that change, sorted by `key`. `change` is `added`, `removed`, `updated`, or `kept` (a pinned entry `upgrade --dry-run --keep-pinned` leaves alone). `from` / `to` are versions, `null` where there is none. An entry with no compatible version keeps its version and isn't listed; it's a warning on stderr. |

`server sync --dry-run` prints the same shape, with `pinned` always `null`.
