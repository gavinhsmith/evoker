#!/bin/sh
# Signs an evoker.jar the way evoker self-update checks it: ECDSA P-256 with SHA-256 over
#   evoker <version>
#   sha256:<the jar's sha256>
# (two lines, each ending in a line break), DER encoded, into <jar>.sig. The key's public half must be in
# <role>-keys.pem, so a jar is never signed with a key evoker doesn't trust.
#   .github/signing/sign.sh <private.pem> release|beta <version> <evoker.jar>
set -eu
key=$1 role=$2 version=$3 jar=$4
keys="$(cd "$(dirname "$0")/../.." && pwd)/src/main/resources/com/gavinhsmith/evoker/$role-keys.pem"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# A passphrase is asked once, for both uses of the key.
pass=
if grep -q ENCRYPTED "$key"; then
    printf 'passphrase for %s: ' "$key" >&2
    stty -echo 2>/dev/null || true
    read -r pass
    stty echo 2>/dev/null || true
    echo >&2
fi
export EVOKER_SIGNING_PASS="$pass"
passin() { if [ -n "$EVOKER_SIGNING_PASS" ]; then echo "-passin env:EVOKER_SIGNING_PASS"; fi; }

# shellcheck disable=SC2046
openssl pkey -in "$key" $(passin) -pubout -out "$work/public.pem"
body=$(grep -v -- ----- "$work/public.pem" | tr -d '\n')
if ! grep -v -- ----- "$keys" | tr -d '\n' | grep -qF "$body"; then
    echo "$key isn't one of the keys in $keys; evoker wouldn't trust what it signs" >&2
    exit 1
fi

sha=$(openssl dgst -sha256 -r "$jar" | cut -d' ' -f1)
printf 'evoker %s\nsha256:%s\n' "$version" "$sha" > "$work/statement"
# shellcheck disable=SC2046
openssl dgst -sha256 -sign "$key" $(passin) -out "$jar.sig" "$work/statement"
openssl dgst -sha256 -verify "$work/public.pem" -signature "$jar.sig" "$work/statement" >/dev/null
echo "signed $jar as evoker $version (sha256:$sha)"
