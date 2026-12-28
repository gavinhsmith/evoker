# Formats

Every file evoker writes for itself starts with a format number. There are two, and each goes up only when its own files change shape:

- **The pack format**, `format`, is in a pack's `evoker.json` and `evoker.lock`, and in the copy of them a server or an instance keeps. A file without one is in evoker 0.6.0's format (`0`). The current pack format is `4`.
- **The [config format](#evokers-own-files)**, `configFormat`, is in evoker's own files: the `.evoker/` folder of a server or a Prism instance (`config.json`, `source.json`, `installed.json`, `options.json`, `pack-zip.json`, `self-update.json`) and your user `config.json`. The current config format is `1`.

So a new setting in evoker's own files never makes a pack unreadable to an older evoker.

## An older pack

A pack in an older format still works: evoker reads it and brings it up to date in memory. It warns once per pack, naming the evoker version whose format the pack is in:

```
evoker: warning: the pack in /home/me/my-pack/ is in evoker 0.7.0's format; update it to evoker 0.8.0's by running evoker migrate in that folder
```

On a server or a player's computer, a pack fetched from a URL says that its author can run `evoker migrate`. Nothing is rewritten until someone runs it.

**`evoker migrate`**, in the pack folder, rewrites `evoker.json` and `evoker.lock` in the current format. Then publish them as usual. Once it's published, **servers and players need an evoker at least as new to read the pack**. evoker 0.6.0, in particular, reports a migrated lock as "from evoker 0.3 or older". Any pack command that changes `evoker.json` or `evoker.lock` writes it in the current format too.

## A newer pack

A file with a higher `format` than this evoker knows was written by a newer evoker, and is refused:

```
error: https://example.com/pack/evoker.lock was written by a newer evoker (format 5; evoker 0.12.0 reads up to 4). Download the newest evoker: https://github.com/gavinhsmith/evoker/releases/latest
```

Update evoker from that page, or re-run the [install script](Getting-Started#1-install). `server start` and Prism launches still go ahead with what's installed, with this as a warning.

### Pack formats

| Format | Since | Change |
|---|---|---|
| `0` | 0.6.0 | No `format` field; `evoker.lock` has `"lockVersion": 2`. |
| `1` | 0.7.0 | `format` in every file evoker writes (until 0.14.0, evoker's own files carried this number too); `lockVersion` removed. |
| `2` | 0.8.0 | `evoker.json` entries may have `"force": true` ([`add --force`](Commands#pack)). Nothing else changed, but evoker 0.7.0 would drop the key when rewriting the pack, so it refuses format 2. |
| `3` | 0.10.0 | Optional entries may have a `"group"` ([`add --group`](Commands#pack)), in `evoker.json` and `evoker.lock`, and `evoker.json` entries an `"exclude"` (`add --exclude`). `evoker.json` may have a [`"jvm"`](evoker-json#jvm), and a server's `config.json` a `"memory"`. Nothing else changed, but evoker 0.9.0 would drop the keys, so it refuses format 3. |
| `4` | 0.12.0 | `evoker.json` may have an [`"author"`](evoker-json#author) and a [`"description"`](evoker-json#description). Nothing else changed, but evoker 0.11.1 would drop the keys, so it refuses format 4. |
| `5` | none | Skipped. Betas 0.14.0-beta.3 to beta.8 wrote it into packs for what is format 4, while the number was still shared and they had added a setting to evoker's own files. evoker 0.14.0 reads it as 4, and warns about a pack in it (0.13.0 can't read it) until [`evoker migrate`](#an-older-pack) rewrites it as 4. The next pack format is `6`. |

## evoker's own files

The `configFormat` number is for evoker's own files, which only matter on the computer they're on. They are upgraded without asking, the first time a new evoker opens them: a server's or a Prism instance's `.evoker/` folder, and your user config. An older evoker may not read them correctly afterwards. A file with a higher `configFormat` than this evoker knows is refused, the same way as a newer pack.

| Config format | Since | Change |
|---|---|---|
| `0` | before 0.14.0 | No `configFormat`: these files had the pack's `format`. |
| `1` | 0.14.0 | `configFormat` of their own, and no `format`. The user's `config.json` and an instance's `self-update.json` may have a [`"channel"`](Configuration#user-settings). |
