#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
VERSION=3.9.11
MAVEN_DIR="$ROOT/.tools/apache-maven-$VERSION"
if command -v mvn >/dev/null 2>&1; then exec mvn "$@"; fi
if [[ ! -x "$MAVEN_DIR/bin/mvn" ]]; then
 mkdir -p "$ROOT/.tools"
 ARCHIVE="$ROOT/.tools/maven.tar.gz"
 URL="https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/$VERSION/apache-maven-$VERSION-bin.tar.gz"
 curl --fail --location "$URL" -o "$ARCHIVE"
 curl --fail --location "$URL.sha512" -o "$ARCHIVE.sha512"
 EXPECTED="$(cat "$ARCHIVE.sha512")"
 ACTUAL="$(shasum -a 512 "$ARCHIVE" | cut -d ' ' -f 1)"
 [[ "$EXPECTED" == "$ACTUAL" ]] || { echo 'Maven checksum mismatch' >&2; exit 1; }
 tar -xzf "$ARCHIVE" -C "$ROOT/.tools"
 rm "$ARCHIVE" "$ARCHIVE.sha512"
fi
exec "$MAVEN_DIR/bin/mvn" "$@"
