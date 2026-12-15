# Formats

Every file evoker writes for itself starts with a `format` number:

- a pack's `evoker.json` and `evoker.lock`,
- the `.evoker/` folder of a server or a Prism instance (`config.json`, `source.json`, `installed.json`, `options.json`, `pack-zip.json`, and its copy of the pack),
- your user `config.json`.

The number is shared: it goes up by one whenever any of these files changes shape. A file without one is in evoker 0.6.0's format (`0`). The current format is `1`.

## Older files

evoker reads files from 0.6.0 onward and brings them to the current format, one step at a time:

- **Files evoker owns are rewritten.** A pack command (`add`, `remove`, `list`, `update`, `upgrade`, `zip`, `export`) upgrades the pack folder it runs in. A server folder's and a Prism instance's `.evoker/`, and your user config, are upgraded the first time a new evoker uses them.
- **A pack fetched from somewhere else is never rewritten.** When a server or client installs or syncs a pack (from a URL, a zip or another folder), it's upgraded in memory only. The author upgrades the published files by running any pack command with the new evoker, then publishing them.

Once a file has been rewritten, an older evoker can't read it. In particular, **evoker 0.6.0 can't read a pack published after its author ran a pack command with 0.7.0 or newer** (it calls the lock "from evoker 0.3 or older"). Servers and players need to update evoker too.

## Newer files

A file with a higher `format` than this evoker knows was written by a newer evoker. It's refused with an error: update evoker (re-run the [install script](Getting-Started#1-install)).

| Format | Since | Change |
|---|---|---|
| `0` | 0.6.0 | No `format` field; `evoker.lock` has `"lockVersion": 2`. |
| `1` | 0.7.0 | `format` in every file; `lockVersion` removed. |
