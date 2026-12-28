# Configuration

`evoker config` changes how **evoker itself** behaves. It never touches a pack, a server's own settings (`server.properties`, configs) or a Prism instance's game settings.

```sh
evoker config                      # every setting and its value
evoker config jvmArgs              # one setting
evoker config memory 6G            # change it
evoker config memory default       # back to the default
evoker config syncOnStart false
```

List and true/false settings take JSON (`["-XX:+UseZGC"]`, `false`); the others take the text as typed (`D:\Games\Prism\instances`). Unknown settings and values of the wrong kind are errors.

## Which settings

It depends on where you run it:

- **In a server folder** (one with a [`.evoker` folder](Servers#evoker-folder)): that server's settings, stored in `.evoker/config.json`.
- **Anywhere else:** your user settings, stored in `%APPDATA%\evoker\config.json` (Windows), `~/Library/Application Support/evoker/config.json` (macOS) or `~/.config/evoker/config.json` (Linux, or `$XDG_CONFIG_HOME/evoker`).

`--user` uses your user settings even inside a server folder. `evoker config` and every change print which settings they are and the file, e.g. `# server settings: /srv/mc/.evoker/config.json`.

## Server settings

| Key | Default | Meaning |
|---|---|---|
| `java` | `java` | Java executable used to run the server. |
| `memory` | the pack's | The most memory the server may use, e.g. `6G`. |
| `jvmArgs` | the pack's | Java flags, e.g. `["-XX:+UseZGC"]`. Replaces all of the pack's flags; `[]` uses none. An `-Xmx` or `-Xms` here also replaces the pack's memory. |
| `syncOnStart` | `true` | `server start` runs `server sync` first. |

A pack can [suggest memory and Java flags](evoker-json#jvm); `evoker server command` shows what the server really runs with.

## User settings

| Key | Default | Meaning |
|---|---|---|
| `instanceDir` | empty: Prism's usual folder (see [Clients](Clients#setup)) | Where Prism Launcher keeps its instances. |
| `channel` | empty: `beta` for a beta, `release` otherwise | What [`self-update`](Commands#everywhere) installs: `release`, the newest release; `beta`, the newest [beta](Getting-Started#betas) or release, whichever is newer. `self-update --beta` and `--release` set it. An instance you [export](Clients#sharing-an-instance-export-prism) follows the channel you're on. |
