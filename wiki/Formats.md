# Formats

Every file evoker writes for itself starts with a `format` number:

- a pack's `evoker.json` and `evoker.lock`,
- the `.evoker/` folder of a server or a Prism instance (`config.json`, `source.json`, `installed.json`, `options.json`, `pack-zip.json`, `self-update.json`, and its copy of the pack),
- your user `config.json`.

The number is shared: it goes up by one whenever a pack's files change shape, or one of the others does in a way an older evoker would misread. A new optional setting that an older evoker can just ignore, like [`channel`](Configuration#user-settings), doesn't change it. A file without one is in evoker 0.6.0's format (`0`). The current format is `4`.

## An older pack

A pack in an older format still works: evoker reads it and brings it up to date in memory. It warns once per pack, naming the evoker version whose format the pack is in:

```
evoker: warning: the pack in /home/me/my-pack/ is in evoker 0.7.0's format; update it to evoker 0.8.0's by running evoker migrate in that folder
```

On a server or a player's computer, a pack fetched from a URL says that its author can run `evoker migrate`. Nothing is rewritten until someone runs it.

**`evoker migrate`**, in the pack folder, rewrites `evoker.json` and `evoker.lock` in the current format. Then publish them as usual. Once it's published, **servers and players need an evoker at least as new to read the pack**. evoker 0.6.0, in particular, reports a migrated lock as "from evoker 0.3 or older". Any pack command that changes `evoker.json` or `evoker.lock` writes it in the current format too.

evoker's own files are upgraded without asking, the first time a new evoker opens them: a server's or a Prism instance's `.evoker/` folder, and your user config. Older evokers can't read them afterwards.

## A newer pack

A file with a higher `format` than this evoker knows was written by a newer evoker, and is refused:

```
error: https://example.com/pack/evoker.lock was written by a newer evoker (format 5; evoker 0.12.0 reads up to 4). Download the newest evoker: https://github.com/gavinhsmith/evoker/releases/latest
```

Update evoker from that page, or re-run the [install script](Getting-Started#1-install). `server start` and Prism launches still go ahead with what's installed, with this as a warning.

| Format | Since | Change |
|---|---|---|
| `0` | 0.6.0 | No `format` field; `evoker.lock` has `"lockVersion": 2`. |
| `1` | 0.7.0 | `format` in every file; `lockVersion` removed. |
| `2` | 0.8.0 | `evoker.json` entries may have `"force": true` ([`add --force`](Commands#pack)). Nothing else changed, but evoker 0.7.0 would drop the key when rewriting the pack, so it refuses format 2. |
| `3` | 0.10.0 | Optional entries may have a `"group"` ([`add --group`](Commands#pack)), in `evoker.json` and `evoker.lock`, and `evoker.json` entries an `"exclude"` (`add --exclude`). `evoker.json` may have a [`"jvm"`](evoker-json#jvm), and a server's `config.json` a `"memory"`. Nothing else changed, but evoker 0.9.0 would drop the keys, so it refuses format 3. |
| `4` | 0.12.0 | `evoker.json` may have an [`"author"`](evoker-json#author) and a [`"description"`](evoker-json#description). Nothing else changed, but evoker 0.11.1 would drop the keys, so it refuses format 4. |
| `5` | none | Skipped. Betas 0.14.0-beta.3 to beta.8 wrote it for what is format 4 (with a `"channel"` in the user's `config.json` and an instance's `self-update.json`); evoker 0.14.0 reads it as 4, and warns about a pack in it, which 0.13.0 can't read, until [`evoker migrate`](#an-older-pack) rewrites it as 4. The next format is `6`. |
