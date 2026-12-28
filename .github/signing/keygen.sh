#!/bin/sh
# Makes a signing key for evoker.jar (ECDSA P-256) and appends its public half to the keys evoker trusts:
#   .github/signing/keygen.sh release <private.pem>   the maintainer's: passphrase-protected, kept off GitHub
#   .github/signing/keygen.sh beta <private.pem>      CI's: no passphrase; goes into the EVOKER_BETA_KEY secret
# See wiki/Signing.md.
set -eu
role=${1:-} private=${2:-}
case "$role" in release|beta) ;; *) echo "usage: $0 release|beta <private key file to write>" >&2; exit 2 ;; esac
[ -n "$private" ] || { echo "usage: $0 $role <private key file to write>" >&2; exit 2; }
[ -e "$private" ] && { echo "$private exists; not overwriting it" >&2; exit 1; }
keys="$(cd "$(dirname "$0")/../.." && pwd)/src/main/resources/com/gavinhsmith/evoker/$role-keys.pem"

umask 077
if [ "$role" = release ]; then
    echo "A passphrase for the release key (asked twice):"
    openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -aes-256-cbc -out "$private"
else
    openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:P-256 -out "$private"
fi
umask 022
mkdir -p "$(dirname "$keys")"
openssl pkey -in "$private" -pubout >> "$keys"
echo "wrote $private (private: keep it safe) and added its public key to $keys"
