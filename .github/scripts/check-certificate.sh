#!/usr/bin/env bash
# Usage: check-certificate.sh {apk} {sha256}
# Fails unless the APK is signed with the certificate that has this SHA-256 fingerprint.
# Set APKSIGNER to the path of apksigner (on Windows it is apksigner.bat).
set -euo pipefail

apk=$1
# keytool prints the fingerprint as AA:BB:..., apksigner as aabb...
expected=$(printf %s "${2:-}" | tr -d ':' | tr 'A-F' 'a-f')
if [ -z "$expected" ]; then
    echo "No fingerprint given: set the repo variable MUSIKEYS_CERT_SHA256 to the release certificate's SHA-256" >&2
    exit 1
fi

actual=$("${APKSIGNER:?set APKSIGNER to the path of apksigner}" verify --print-certs "$apk" | tr -d '\r' | sed -n 's/^.*certificate SHA-256 digest: //p' | sort -u)

if [ "$actual" != "$expected" ]; then
    printf 'Wrong certificate on %s\n expected: %s\n found:    %s\n' "$apk" "$expected" "$actual" >&2
    exit 1
fi
echo "Certificate OK: $actual"
