# Getting Started

## 1. Install

evoker needs **Java 8 or newer** ([Adoptium](https://adoptium.net) is a good source). Minecraft servers may need a newer one: see [`java`](Servers#configuration).

**Linux / macOS:**

```sh
curl -fsSL https://raw.githubusercontent.com/gavinhsmith/evoker/release/install.sh | bash
```

This puts `evoker.jar` and an `evoker` launcher in `~/.evoker` and tells you how to add it to your `PATH`. For another folder: `… | bash -s -- /opt/evoker` (or set `EVOKER_DIR`).

**Windows (PowerShell):**

```powershell
irm https://raw.githubusercontent.com/gavinhsmith/evoker/release/install.ps1 | iex
```

This installs to `%LOCALAPPDATA%\evoker` (or `$env:EVOKER_DIR`) and adds it to your user `PATH`; open a new terminal afterwards. Set `$env:EVOKER_NO_MODIFY_PATH = 1` to leave `PATH` alone.

Both scripts install the latest release; set `EVOKER_VERSION` (e.g. `v0.1.0`) for a specific one. To update evoker later, run `evoker self-update` (or re-run the script); `evoker self-update --version 0.12.0` installs a specific release. The launcher uses `JAVA_HOME` if it is set, otherwise `java` from your `PATH`. `self-update` installs only a [signed](Signing) evoker; the install scripts don't check signatures, but you can by hand.

**By hand:** download `evoker.jar` from the [latest release](https://github.com/gavinhsmith/evoker/releases/latest) and use `java -jar evoker.jar <command>` wherever these pages say `evoker <command>`.

### Betas

The newest work on evoker is published as a beta with every change. It may have bugs; try it on a copy of your pack or server. Each beta, from `0.14.0-beta.3` on, is also kept as a prerelease of its own on the [releases page](https://github.com/gavinhsmith/evoker/releases) (`v0.14.0-beta.3`), with its `evoker.jar`.

- Switch to it with `evoker self-update --beta`. That puts you on the **beta channel** (the [`channel`](Configuration#user-settings) setting): from then on `evoker self-update` installs the newest beta or release, whichever is newer, so a release reaches you too, and you stay on betas after it. `evoker self-update --release` goes back to releases.
- A beta you installed before evoker had channels is put on the beta channel the next time it updates, so it stays on betas past the release.
- `evoker self-update --beta --version 0.12.0-beta.3` installs a specific beta (from `0.12.0-beta.3` on; earlier ones weren't kept).
- To install a beta with the install script, or to switch to one from evoker 0.11.1 and older (which don't know `--beta`), set `EVOKER_VERSION` to a beta's tag from the releases page. Being a beta, it then updates to newer ones:

```sh
curl -fsSL https://raw.githubusercontent.com/gavinhsmith/evoker/release/install.sh | EVOKER_VERSION=v0.14.0-beta.5 bash
```

```powershell
$env:EVOKER_VERSION = 'v0.14.0-beta.5'; irm https://raw.githubusercontent.com/gavinhsmith/evoker/release/install.ps1 | iex
```

- A beta may use a newer [file format](Formats) than the newest release, which then refuses packs, servers and instances the beta wrote until a release catches up. A pack you publish with a beta may need your players and servers to have one too.
- An instance [exported](Clients#sharing-an-instance-export-prism) on the beta channel (or with a beta) follows the beta channel too, and contains the evoker you exported it with.

## 2. Make a pack

In an empty folder:

```sh
evoker create "My Pack" fabric 1.21.4 --git
```

This writes [`evoker.json`](evoker-json) and [`evoker.lock`](evoker-lock). The side (`client`, `server` or `both`) defaults to `both` for mod loaders and `server` for Paper, Purpur and Spigot; choose with `--side`. `--git` also runs `git init`. Add an `icon.png` if you like.

Add content:

```sh
evoker add lithium                       # server-side performance mod
evoker add sodium                        # client-only: evoker works the sides out
evoker add distanthorizons --optional   # players choose
evoker add modrinth:terralith@2.5.8      # pinned to a version
evoker list
```

Nothing is installed in the pack folder: `add` only resolves versions and dependencies into `evoker.lock`. See [Content Sources](Content-Sources).

Keep it current with `evoker update` (newest versions for this game version) and `evoker upgrade` (a new game version). Both take `--dry-run` to only show what would change, and `evoker changelog --latest` shows what an update brings, in the words of each mod's author. After changing `evoker.json` or a config by hand, run `evoker lock`, which updates nothing else, and `evoker check` before you publish.

## 3. Publish it

Commit `evoker.json`, `evoker.lock` and the icon, and push to GitHub (or put them anywhere that serves plain files). The folder's raw URL is the **pack URL**:

```
https://raw.githubusercontent.com/<you>/<pack>/main/
```

Or run `evoker zip` and put the zip anywhere: its URL works as the pack URL (e.g. `https://example.com/my-pack.zip`), and `evoker install my-pack.zip` installs it from disk.

`evoker check <pack-url>`, in the pack folder, tells whether what is published is complete and the same as what you have. Before publishing an update, `evoker changelog <pack-url> --write` drafts the message players see with it.

### Hosting it yourself

To skip GitHub (on a home network, or the machine that runs the server), host the pack folder directly:

```sh
evoker serve                 # http://localhost:8080/ ; Ctrl+C to stop
evoker serve --port 9000
```

It prints the pack URL to use from other computers (`http://<this computer>:8080/`). Open the port in the firewall for them. It listens on IPv4, so a pack served from WSL is reachable from Windows at `http://localhost:<port>/` too. evoker serves only the pack: `evoker.json`, `evoker.lock`, the icon, `README.md`, `UPDATE.md` and the override files listed in the lock, read from disk on every request, so commands you run while it's up are live straight away. It also serves `/prism.zip`, the pack as a Prism instance players can import from that URL (see [Sharing an instance](Clients#sharing-an-instance-export-prism)). It's plain HTTP with no TLS: use it on networks you trust. For anything public, put an HTTPS reverse proxy (Caddy, nginx) in front of it and give `serve` the public address, so `/prism.zip` points players there:

```sh
evoker serve --url https://pack.example.com/
```

Every `update` / `upgrade` you push reaches servers on their next `server start`, and players on their next launch.

## 4. Run a server

In an empty folder on the server:

```sh
evoker server install https://raw.githubusercontent.com/<you>/<pack>/main/
evoker config jvmArgs '["-Xmx4G"]'
evoker server start
```

`server install` asks you to accept the Minecraft EULA. `server start` checks the pack for updates, then runs the server; type `stop` to shut it down. `server.properties` and the server's configs are yours to edit; evoker leaves them alone. See [Servers](Servers).

While writing a pack, test it with `evoker server install <pack folder>`.

## 5. Play

Players install evoker and [Prism Launcher](https://prismlauncher.org), then:

```sh
evoker install https://raw.githubusercontent.com/<you>/<pack>/main/
```

This creates a Prism instance with the pack's content and asks about the optional entries. Launch it from Prism; every launch checks the pack for updates first. See [Clients](Clients).

Or skip installing evoker on players' computers: export the pack as a Prism instance with evoker inside, and share the zip (or its URL):

```sh
evoker export prism https://raw.githubusercontent.com/<you>/<pack>/main/
```

Players import `<pack>-prism.zip` in Prism (**Add Instance → Import**) and launch it. See [Sharing an instance](Clients#sharing-an-instance-export-prism).
