# Signing

Every evoker.jar from 0.14.0-beta.5 on is signed. [`self-update`](Commands#everywhere), and an [exported instance](Clients#sharing-an-instance-export-prism) updating its own evoker, install one only if its signature checks out. This means someone who gets hold of the GitHub repository or its releases, or who sits between you and GitHub, can't make your evoker install a jar the maintainer didn't sign.

## What is checked

A release has `evoker.jar.sig` next to `evoker.jar`. It's an ECDSA P-256 signature (SHA-256, DER encoded) over two lines, each ending in a line break:

```
evoker 0.14.0
sha256:<evoker.jar's sha256, in lowercase hex>
```

Because the version is part of what's signed, nobody can pass a jar off as another version, for example an old one with a known bug served as the newest. evoker trusts the public keys bundled into it:

| Signs | Key | Bundled as |
|---|---|---|
| Releases | The maintainer's release key, which never leaves them: each release is signed by hand | [`release-keys.pem`](https://github.com/gavinhsmith/evoker/blob/beta/src/main/resources/com/gavinhsmith/evoker/release-keys.pem) |
| Betas | The beta key, which GitHub Actions keeps and uses for every push to `beta` | [`beta-keys.pem`](https://github.com/gavinhsmith/evoker/blob/beta/src/main/resources/com/gavinhsmith/evoker/beta-keys.pem) |

A release (a version without `-beta.`) must be signed by a release key. A beta may be signed by either key. So the beta key, kept on GitHub, can never sign something that release-channel users would install.

`self-update` refuses an unsigned jar. The exception is one from before signing (older than 0.14.0-beta.5), which installs with a warning only when you ask for it by name: `evoker self-update --version 0.13.0`. The install scripts don't check signatures. To check a download by hand (`release-keys.pem` for a release, `beta-keys.pem` for a beta):

```sh
printf 'evoker %s\nsha256:%s\n' 0.14.0 "$(openssl dgst -sha256 -r evoker.jar | cut -d' ' -f1)" > statement
openssl dgst -sha256 -verify release-keys.pem -signature evoker.jar.sig statement   # "Verified OK"
```

(`openssl` reads only the first key in a file with several.)

## For the maintainer

### Setting up

1. Make the release key on your own machine, with a passphrase. Keep the private key off GitHub and backed up, for example in a password manager:

   ```sh
   .github/signing/keygen.sh release ~/evoker-release.pem
   ```

2. Make the beta key:

   ```sh
   .github/signing/keygen.sh beta /tmp/evoker-beta.pem
   ```

3. In the repository's settings, under Environments, create `beta-signing`. Limit its deployment branches to `beta`. Add the contents of `/tmp/evoker-beta.pem` as its secret `EVOKER_BETA_KEY`, then delete the file.

4. Commit the two public keys the script added (`src/main/resources/com/gavinhsmith/evoker/*-keys.pem`).

### Betas

`.github/workflows/beta.yml` signs each beta with `EVOKER_BETA_KEY` and uploads `evoker.jar.sig` next to it. It fails without the secret, so an unsigned beta is never published.

### Releases

Pushing a tag `v<version>` makes `.github/workflows/release.yml` build the release as a **draft**. Nobody sees a draft, and evoker doesn't install it. Once the workflow is done, sign and publish it:

```sh
.github/signing/release.sh v0.14.0 ~/evoker-release.pem
```

The script needs `gh`, `openssl` and `java`. It downloads the draft's evoker.jar, checks that it says it is that version, and asks for the key's passphrase. It refuses a key evoker doesn't trust. Then it signs the jar, uploads `evoker.jar.sig` and publishes the release.

What you sign is the jar CI built, so a signature says "the maintainer released this", not "this was built from the tag". The release key protects against someone who can only change GitHub releases; it can't protect against someone who can change what CI builds.

### A new key

Run `keygen.sh` again for the new key. It appends the public key to its file, next to the old one. Release an evoker with both keys, signed with the old key, before signing anything with the new one: evokers from before then don't know the new key. A key that has leaked can't be taken back from evokers that already have it. Remove it from the file, and get everyone onto a version without it as soon as possible.
