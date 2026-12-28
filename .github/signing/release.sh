#!/bin/sh
# Signs and publishes a release. Pushing a tag v<version> makes .github/workflows/release.yml build it into a draft
# release, which nobody sees and evoker doesn't install; the maintainer then runs, with the release key:
#   .github/signing/release.sh v<version> <release private key>
# which checks the draft's evoker.jar is that version, signs it, uploads evoker.jar.sig and publishes the release.
set -eu
tag=${1:-} key=${2:-}
[ -n "$tag" ] && [ -n "$key" ] || { echo "usage: $0 v<version> <release private key>" >&2; exit 2; }
version=${tag#v}
here=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

[ "$(gh release view "$tag" --json isDraft --jq .isDraft)" = true ] || { echo "$tag isn't a draft release" >&2; exit 1; }
gh release download "$tag" --pattern evoker.jar --dir "$work"
built=$(java -jar "$work/evoker.jar" --version)
[ "$built" = "evoker $version" ] || { echo "the draft's evoker.jar is $built, not evoker $version" >&2; exit 1; }

"$here/sign.sh" "$key" release "$version" "$work/evoker.jar"
gh release upload "$tag" "$work/evoker.jar.sig"
gh release edit "$tag" --draft=false --latest
echo "published $tag"
