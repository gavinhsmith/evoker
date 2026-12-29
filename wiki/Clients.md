# Clients

On the client, evoker installs a pack as a [Prism Launcher](https://prismlauncher.org) instance and keeps it up to date: every time you launch the instance, evoker checks the pack for updates first. Prism does everything else (accounts, downloading Minecraft, launching).

Prism is the only launcher supported for now.

## Setup

Install evoker (see [Getting Started](Getting-Started#1-install)) and Prism Launcher, or skip evoker and import an [exported instance](#sharing-an-instance-export-prism). evoker finds Prism's data folder in its usual place, and reads Prism's own settings (`prismlauncher.cfg`: `InstanceDir`, `IconsDir`) for where instances and icons go:

| OS | Prism data folder |
|---|---|
| Windows | `%APPDATA%\PrismLauncher` |
| macOS | `~/Library/Application Support/PrismLauncher` |
| Linux | `~/.local/share/PrismLauncher`, or the Flatpak's `~/.var/app/org.prismlauncher.PrismLauncher/data/PrismLauncher` |

If Prism isn't there (a portable install), tell evoker where its instances are once:

```sh
evoker config instanceDir "D:\Games\Prism\instances"
```

## Install a pack

```sh
evoker install https://raw.githubusercontent.com/me/pack/main/
evoker install ./my-pack                 # a pack folder or .zip on disk
```

1. Fetches `evoker.json`, `evoker.lock` and the icon (see [Pack URLs](Commands#pack-urls)). The pack's `side` must include `client`.
2. Creates a Prism instance named after the pack. An instance with that name already managed by evoker is an error (use `client sync`); an unrelated one with the same name gets a number appended.
3. Sets the instance's Minecraft and loader versions to the pack's.
4. Sets the instance's pre-launch command to `evoker client sync`.

Nothing in the pack is downloaded yet. Launch the instance from Prism for that; a running Prism picks the new instance up by itself.

## The first launch

A window shows the pack's [author](evoker-json#author), its [description](evoker-json#description), its [`README.md`](#messages-from-the-pack) in a box (or a line, without one), and what evoker does, with **Install** and **Quit**.

- **Install** asks about each optional entry, showing its title and description; entries in a [group](Content-Sources#groups) are one question. Then it downloads every entry whose `sides` include `client`, checking each file against its locked hash, and the pack's client [overrides](Overrides), and the game starts.
- **Quit** (or closing the window) stops the launch with nothing installed; the next launch asks again.

With no display, evoker installs without asking, and leaves optional entries out. If the pack can't be fetched, the launch stops with a message (there's nothing to play yet); press Launch again once you're online.

To download everything without launching, run `evoker client sync "My Pack"` in a terminal.

## Sharing an instance (export prism)

So that players don't need evoker at all, the pack's author exports the pack as a Prism instance with evoker inside:

```sh
evoker export prism https://raw.githubusercontent.com/me/pack/main/
```

The URL is where the instance fetches the pack from (any [pack URL](Commands#pack-urls), a zip URL too), so publish the pack there. evoker warns if there's no pack at it yet. Share `My Pack-prism.zip`. Players open Prism, choose **Add Instance → Import**, and pick the zip or paste its URL. Then they launch it.

[`evoker serve`](Getting-Started#hosting-it-yourself) serves the same zip at `http://<this computer>:8080/prism.zip`, which points at the server it came from (or at `serve --url`): players paste that URL into Prism's import. Prefer an `https://` URL for players outside your own network: evoker warns when exporting with a public `http://` one, as anyone on a player's network could change the pack.

The zip holds the instance without its content:

| File | |
|---|---|
| `instance.cfg` | The pack's name and icon, and the pre-launch command `"$INST_JAVA" -jar "$INST_DIR/.evoker/evoker.jar" client sync "$INST_DIR"`: the instance's own evoker, wherever Prism keeps (or copies) the instance. |
| `mmc-pack.json` | The pack's Minecraft and loader versions. |
| `evoker-<pack>.png` | The pack icon, if it has one; Prism imports it. |
| `.evoker/evoker.jar` | A copy of the evoker that exported it. |
| `.evoker/source.json` | The pack URL. |

[The first launch](#the-first-launch) downloads the pack, as for an instance made with `evoker install`.

**The instance's evoker updates itself first.** At most once a day, before it looks at the pack, it checks for a newer evoker release. If there is one, a window says *evoker needs an update*, with both versions:

- **Update** installs it (only if it is [signed](Signing), and checked against the sha256 GitHub publishes), as [`self-update`](Commands#everywhere) does, then stops the launch and asks the player to press Launch again, which runs the new evoker.
- **Quit**, or closing the window, stops the launch. The next one asks again.

Outside Prism, or with no display, it updates without asking. A failed check or download is only a warning, and the launch goes on. When the pack moves to a [newer evoker's format](Formats#a-newer-pack), evoker looks for its update right away. An instance exported from a development build can't update its evoker.

**Betas:** an instance exported with a [beta](Getting-Started#betas) of evoker contains it, and updates itself to newer betas. Every window shows its version, and Prism's log says at each launch that it is a beta. To move your players to a release, send them a new export; one player can do it with `java -jar evoker.jar self-update --release` in the instance's `.evoker/` folder.

An installed evoker can manage an exported instance too (`evoker client sync "My Pack"`, `evoker client options "My Pack"`). The pre-launch command keeps pointing at the instance's own evoker.

### With the pack's files (--full)

For players with a slow or unreliable connection, `--full` puts everything the pack installs in the zip too: mods, resource packs, shaders and configs, optional ones included.

```sh
evoker export prism https://raw.githubusercontent.com/me/pack/main/ --full
```

The zip (`My Pack-prism-full.zip`) can be large, but it is one file, which players can download elsewhere, resume, or get on a USB stick. They import it like the other one. The first launch still asks about optional entries and deletes the ones they don't want, and only downloads what changed in the pack since you exported it. After that, it updates like any other instance.

- Prism still downloads Minecraft, the loader and Java itself, and the first launch needs a connection for the pack's `evoker.json` and `evoker.lock` (or its zip).
- An optional entry chosen later is downloaded then.
- The export fails if a file can't be downloaded or no longer matches its locked hash.
- You are sharing the mods themselves, not links to them. Check that their licenses allow that before you publish the zip.

## Updates on launch

Before every launch, Prism runs `evoker client sync`:

1. Fetches the pack again from where it was installed from.
2. **Nothing changed:** a window says that everything is up to date. It launches the game by itself after 3 seconds, or:
   - **Launch:** right away.
   - **Optional resources:** choose the pack's [optional content](#optional-content) again. **Done** installs or removes files to match, then the game launches; Cancel goes back. Only there if the pack has optional content.
   - **Quit**, or closing the window: the launch stops.
3. **Something you'd play with changed:** a window lists the changes (the game version, mods, resource and shader packs you have or would get, new optional entries, client configs), with the author's [message](#messages-from-the-pack) if there is a new one, and asks:
   - **Update:** downloads and deletes files to match, then the launch continues with the new content.
   - **Optional resources:** updates too, after choosing the pack's optional content again. Cancel goes back. Only there if the pack has optional content.
   - **Play current:** the launch continues with what's installed. The window comes back on the next launch.
   - **Exit:** the launch stops (Prism reports the pre-launch command failed). Closing the window does the same.

   The window notes that servers may require the newest version to join. Changes to server-only entries, and to optional entries you didn't choose, don't count. Run outside Prism (`evoker client sync` in a terminal), or with no display, evoker updates without asking.
4. **New optional entries:** after you choose Update, a window asks whether to install them. The answers are remembered. An entry that was installed and is now optional starts out chosen. An entry added to a [group](Content-Sources#groups) follows your answer for the group.
5. **The game version or loader changed:** after you choose Update, evoker updates the instance, then **stops the launch** (by exiting with an error, which Prism treats as "don't launch") and shows a message, e.g. *"My Pack was updated to Minecraft 1.21.5. Press Launch again."* Prism reads the instance's versions before it runs the pre-launch command, so the new ones only take effect on the next launch.

Prism saves its own copy of `mmc-pack.json` about five seconds after loading it, which would undo the change. So when the versions change, evoker keeps the launch waiting about seven seconds and redoes the change if Prism saved over it. Every update also compares the instance's versions with the pack, not only what changed upstream, so anything that slips through is corrected on the next launch.

**While files download**, a window shows a bar for the whole pack (41 of 128 files done) and, in a box, one for each file being downloaded, by name and size. Up to 6 files download at once. After a few seconds it also says about how long the rest takes, unless nothing is arriving. For that, evoker asks the servers how big the mods, resource packs and shaders are that are still waiting. The time is for evoker's downloads only, not for what Prism downloads itself (Minecraft, the loader, Java). It opens only when something has to be downloaded.

**The windows** show the pack's icon (if it has one) and name at the top, and at the bottom which evoker manages it, with a link to its GitHub page. They look like your desktop's own, or like plain Java where Java can't tell (Java 8 on most Linux desktops). Their size follows your desktop's display scale. To set it yourself, start Prism with the environment variable `JAVA_TOOL_OPTIONS=-Devoker.scale=1.5` (from 0.5 to 4; 1 is the size on an ordinary screen).

**Launching is never blocked by updates:** if the pack can't be fetched (offline, the URL is gone, or the server doesn't connect within 15 seconds or stops sending for 60) or a file can't be downloaded, evoker warns and the game launches with what's installed, without a window. A file that doesn't match its locked hash is never installed.

Run it yourself any time:

```sh
evoker client sync "My Pack"
```

## Messages from the pack

A pack's author can tell players something with two Markdown files next to `evoker.json`:

- **`README.md`** is shown in the [first-launch](#the-first-launch) window, under the pack's description.
- **`UPDATE.md`** is shown in the update window, above the list of changes. Rewrite it when you publish something worth telling. Players see it with the next update that changes something for them, once: a message they already had isn't shown again, so it can stay there. Someone who skipped versions sees only the current one. [`evoker changelog --write`](Commands#changelogs) drafts one.

Headings, paragraphs, lists, bold, italics, code and `http(s)` links are shown; links open in the browser. Images and HTML are left out. A long text scrolls. `evoker client sync` in a terminal prints the update message.

## Optional content

```sh
evoker client options "My Pack"
```

Asks about every optional entry and [group](Content-Sources#groups) again, and installs or removes files to match. The windows before a launch have a button for the same (see [Updates on launch](#updates-on-launch)).

## Memory and Java flags

A pack can [suggest](evoker-json#jvm) how much memory and which Java flags to use. A new instance starts with them, in Prism's own settings for it (Edit, Settings, Java). From then on they are yours: evoker doesn't change them again. When the pack's suggestion changes, the update window tells you what it is now.

## Your own files

evoker only touches files it installed. Mods, resource packs and shaders you add to the instance yourself stay, and so do your options, keybinds, worlds and screenshots.

## What evoker writes

In the instance folder:

| File | |
|---|---|
| `instance.cfg` | Name, icon, and `PreLaunchCommand` (with `OverrideCommands=true`): `"$INST_JAVA" -jar "<path to evoker.jar>" client sync "$INST_DIR"`. Older instances run `client update`, which still works and switches them to `client sync`. Prism fills in `$INST_JAVA` (the instance's own Java, so nothing else is needed on `PATH`) and `$INST_DIR` itself, on every OS, and runs it in the instance's `minecraft/` folder. On Windows that Java is `javaw.exe`, which has no console: questions and messages during an update need a window. |
| `mmc-pack.json` | The Minecraft and loader components: `net.minecraft`, plus `net.fabricmc.fabric-loader`, `org.quiltmc.quilt-loader` or `net.neoforged`. Prism adds the rest (LWJGL, intermediary mappings) itself on the first launch. Later version changes edit the `version` fields in place. |
| `minecraft/` | The game folder: `mods/`, `resourcepacks/`, `shaderpacks/`. |
| `.evoker/` | evoker's state: `source.json` (where the pack came from), `evoker.json` / `evoker.lock` (the pack as last installed), `options.json` (your optional choices), `UPDATE.md` (the last update message you had), `installed.json` (files evoker installed), `pack-zip.json` (for a zipped pack: the hash and ETag of the zip last installed). An [exported instance](#sharing-an-instance-export-prism) also has `evoker.jar` and `self-update.json` (when its evoker last looked for a newer one, and its channel: `release`, or `beta` when it was exported on the beta channel). |

The pack icon is copied to Prism's icons folder as `evoker-<instance>.png` (icon key `evoker-<instance>`).

If evoker.jar moves (reinstalling evoker to a different folder), run `evoker client sync <pack>` once to fix the pre-launch command. An exported instance runs its own evoker, so this doesn't apply to it.

## Where files go

| Type | Path in the instance |
|---|---|
| mod | `minecraft/mods/` |
| resource pack | `minecraft/resourcepacks/` |
| shader pack | `minecraft/shaderpacks/` |

Files keep the [names their authors gave them](Content-Sources#file-names). When an update renames a resource pack or shader that you have selected, evoker selects the new file: in `options.txt`, and for shaders in Iris' (or Oculus') settings, along with the options you set for that shader.

Data packs and plugins are server-only.
