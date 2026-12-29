# AGENTS.md

Instructions for coding agents working on evoker.

## What this is

evoker is a Java 8 CLI package manager for Minecraft. A pack is `evoker.json` (author-written: name, side, game version, loader, content) plus `evoker.lock` (tool-written: exact versions, URLs, hashes, sides). Pack commands only edit those two files; servers and Prism clients install from a published pack. File formats, commands and behavior are documented in [`wiki/`](wiki/). Treat it as the spec, and update it when behavior changes.

## Build and test

```sh
./mvnw verify                  # build, unit + integration tests (offline, uses local fixtures)
./mvnw verify -Plive           # only the live tests: real APIs (Modrinth, Hangar, Mojang, PaperMC, ...)
```

- Output: `target/evoker.jar` (shaded, runnable with `java -jar`).
- `JAVA_HOME` must point at a JDK folder (8 or newer), not its `bin`. `sdk env` picks the one in `.sdkmanrc`, Temurin 8.
- The code has to compile and run on Java 8: no records, `var`, text blocks or newer library calls. A newer JDK checks that too (`maven.compiler.release`).

## Code layout

`src/main/java/com/gavinhsmith/evoker/`, kept flat on purpose:

- `Main`: CLI entry; a `switch` on the command, no CLI library. Also the pack commands and `lock()`: resolving a pack into its lock (online only for what the lock doesn't already satisfy)
- `Manifest`, `Lock`: `evoker.json` / `evoker.lock` records and JSON IO (`Json` holds the one mapper)
- `Source` + `Modrinth`, `Hangar`, `UrlSource`: content providers (`Source.prepare` hears what is coming, so `Modrinth` can look it up in batches: keep the request counts in `ModrinthRequestsTest` low); `Mrpack` / `Packwiz`: .mrpack files and packwiz packs, read for `import` and written for `export` (Prism instances are read for `import` in `PrismInstance`)
- `Check`: `evoker check`, what is wrong with a pack before it is published; or a published one, compared with the folder; only reports, and offline unless `--online` or given a URL; `zip`, `export` and `serve` warn about its errors
- `Changelog`: `evoker changelog`, what changed since a published pack, with upstream's changelogs (`Source.releases`, `Markdown.lines`), and a draft of `UPDATE.md` from it
- `CurseForge`: which file of a CurseForge project fits the pack (through CFWidget), for `add curseforge:` to print; not a `Source`, evoker never downloads from there
- `Server`: per-loader build resolution, installers (quilt, neoforge, spigot) and launch command
- `Resolver`: recursive dependency resolution, conflicts, pruning, keep-locked-on-failure, and each entry's sides
- `PackServer`: `evoker serve`, a plain-HTTP server (JDK `com.sun.net.httpserver`) for one pack folder, plus its `export prism` zip
- `Pack`: fetching a published pack (URL or local folder, or a .zip of either: hash / ETag checked so an unchanged zip isn't unpacked again) for servers and clients
- `ServerFolder`: `server install` / `sync` / `start` / `command`, and the `.evoker/` state of a server folder
- `PrismInstance`: `install <pack>` as a Prism Launcher instance, client content, optional choices (`client options`), `client sync` (Prism's pre-launch hook, asking before an update), and `export prism`: an instance zip with its own evoker.jar, which updates itself
- `Overrides`: a pack's override folders (configs): scanning them into the lock, installing them without overwriting files someone changed
- `Terminal`: colors, the status line and download progress at a terminal, plain lines elsewhere; print through `Main.log` / `step` / `warn` or `Terminal.out`, not `System.out` (they strip escape sequences and other control characters from packs' and upstreams' text, keeping only `Terminal`'s own colors; JSON for scripts goes through `Terminal.json`), and ask for the console with `Terminal.console()`
- `Dialogs`: the Swing windows shown when Prism runs evoker before a launch (no console there), with evoker's icon (`.github/icon.svg`, bundled as `icon-<size>.png`: re-export those when it changes): the first launch, update / play current / exit, optional choices, download progress (`Progress`), and messages; `Markdown`: the pack's `README.md` / `UPDATE.md` as HTML for them, with nothing that loads or runs; `Look`: the desktop's own style, at its scale: plain Swing components, no colors or drawing of our own
- `SelfUpdate`: `evoker self-update`, replacing the running jar with the newest GitHub release, or beta (each beta is a prerelease of its own, `v0.14.0-beta.3`, from `.github/workflows/beta.yml`; the newest is the highest in the release list, and betas before those are in the `beta-build` prerelease, which stopped at 0.14.0-beta.5), on Windows after exit. Which it follows is its channel: the user's `channel` setting, an exported instance's `self-update.json`, or what the running evoker is; on the beta channel, the newest of betas and releases. What an evoker is follows from its version, `0.12.0-beta.14`. It installs only a jar signed for its version (`evoker.jar.sig`; keys bundled as `release-keys.pem` / `beta-keys.pem`, a beta key never enough for a release; `.github/signing/`, `wiki/Signing.md`): CI signs betas, the maintainer signs each release, which `release.yml` leaves a draft until then
- `Installer`: file placement, lock-hash checks, `server.properties` / `eula.txt`
- `FileNames`: what installed files are called; `GameOptions`: keeping a player's selected resource packs and shader when their files are renamed
- `Eta`: how long an install's downloads still take, for the progress window and the terminal
- `ModIds`: warning, after installing, about two jars that are the same mod
- `Jvm`: a pack's suggested memory and Java flags (`evoker jvm`): defaults for `server start`, and for a new Prism instance
- `DataFixer`: the shared `format` number of evoker's own files, the fixers from 0.6.0's formats onward, warning about old packs (`evoker migrate`), and upgrading evoker's own state
- `Config`: `evoker config`, evoker's own settings (a server's `.evoker/config.json`, or the user's)
- `install.sh` / `install.ps1` (repo root): one-command installers; CI runs both against the built jar
- `Value`: base of the immutable data classes (records, for Java 8); ones read from JSON name their constructor's properties with `@ConstructorProperties`
- `Compat`: what newer standard libraries have and Java 8's lacks (`listOf`, `mapOf`, `readString`, ...)
- `Limits`: how much evoker takes from outside: connect and read timeouts, the most a response or a zip's JSON file may be, and a zip's files and unpacked bytes (counted, not taken from the zip). Unzip through `Limits.zip` and `Limits.Unpacked`
- `Http`: JSON GETs and hashed downloads, following redirects; `Http.patient()`, for looking up content, waits when rate limited; `Apis`: every upstream base URL; `EvokerException`: user-facing errors

Tests live in `src/test/java/com/gavinhsmith/evoker/`. `FakeApi` serves fixtures over a local HTTP server; `FakeServer` / `FakeInstaller` are built into jars at test time so the real process launching is exercised.

## Behavior rules worth knowing

- There are two format numbers, each only for its own files. Changing the shape of a pack's `evoker.json` / `evoker.lock` means adding a fixer to `DataFixer.FIXERS` (the pack format, `format`; with a test that the old shape reads), the version to `DataFixer.SINCE`, and a row in `wiki/Formats.md`. Changing the shape of evoker's own files (`.evoker/*.json`, `config.json`) means a fixer in `DataFixer.CONFIG_FIXERS` (the config format, `configFormat`) and a row in its table there; never a pack format bump. Never break an old file silently.
- `schema/evoker-<format>.json` is the JSON Schema of `evoker.json`, which evoker writes into the file as `$schema`. A new format needs a new one (copy the last, update its `$id`); keep the old ones, as published packs point at them. `SchemaTest` checks it against what evoker writes, and against the keys `Check` knows.

- Pack commands never install anything; they resolve into `evoker.lock` (hashes come from upstream, or a one-off temp download).
- If something can't be resolved but is locked, keep the locked version and warn (`update` / `upgrade` never fail on content; `upgrade` does fail without a loader build). Except a rate limit that outlasts the waiting (`RateLimitedException`): that stops the command, since nothing was really checked.
- Resolving goes online only when `evoker.json` asks for something the lock doesn't satisfy.
- A file whose download no longer matches its locked hash is never installed (warning); `update` is how a URL entry accepts a new file.
- Never block `server start`: an unreachable pack or a failed download keeps what is installed, with a warning.
- `evoker config` only touches evoker's own settings, never the server's (`server.properties`, configs) or a game's.

## Rules

- Standard library first (`HttpURLConnection`, `MessageDigest`, `Properties`, `ProcessBuilder`). Jackson (databind and its TOML module, for packwiz) is the only runtime dependency, on 2.x because 3.x needs Java 17; ask before adding another.
- No abstractions without a second implementation. Prefer deleting code to adding it.
- API clients take their base URL as a constructor argument so tests can point them at a local `com.sun.net.httpserver.HttpServer`.
- New logic needs a unit test. A new API client needs JSON fixtures in `src/test/resources/fixtures/` and an integration test. Tests that touch the real network are tagged `@Tag("live")`.
- Installed files keep their upstream name, as some mods look for others by file name. Names come from outside, so only through `FileNames`: it refuses unsafe ones, and falls back to `<source>-<projectId>.<ext>` for those and for clashes.
- Keep `README.md` (status table, Contributing) and `wiki/` in sync with behavior.

## Git

- Commit messages: `[tag] summary`.
- Branch from `beta`, one branch per piece of work, and merge it back with `--no-ff` once the maintainer agrees. `release` only takes PRs: from `beta`, or for an urgent fix from a branch off `release` (merge `release` back into `beta` afterwards).
- A push to `beta` publishes a beta build that people run. Ask before every push; never push without a yes to that push, and never to `release`.
- After a release, raise `<revision>` in `pom.xml` on `beta` to the next version.
