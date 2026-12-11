#!/bin/sh
# Installs sbt's launcher into DIR/sbt (default tmp/tools), checked against its SHA-256.
set -eu

SBT_VERSION=2.1.2
SBT_SHA256=e6e647d04c8308507080993b0f41bed7e6a2964a3fc3482feeb52514930a8c64

dir="${1:-tmp/tools}"
marker="$dir/sbt/.version"

if [ -f "$marker" ] && [ "$(cat "$marker")" = "$SBT_VERSION" ]; then
  exit 0
fi

mkdir -p "$dir"
rm -rf "$dir/sbt"
curl --proto '=https' --tlsv1.2 -sSfL \
  "https://github.com/sbt/sbt/releases/download/v${SBT_VERSION}/sbt-${SBT_VERSION}.tgz" \
  -o "$dir/sbt.tgz"
if command -v sha256sum >/dev/null; then
  echo "${SBT_SHA256}  $dir/sbt.tgz" | sha256sum -c -
else
  echo "${SBT_SHA256}  $dir/sbt.tgz" | shasum -a 256 -c -
fi
tar -xzf "$dir/sbt.tgz" -C "$dir"
rm "$dir/sbt.tgz"
echo "$SBT_VERSION" > "$marker"
