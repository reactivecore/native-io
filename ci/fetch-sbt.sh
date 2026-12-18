#!/bin/sh
# Installs sbt's launcher into DIR/sbt (default tmp/tools), checked against its SHA-256.
set -eu

SBT_VERSION=2.1.3
SBT_SHA256=92ecf411faa20f338d2a51008abf02af699f1f3d179ff834493f256c9b079e55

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
