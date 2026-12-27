#!/bin/bash
set -eu
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
for kind in headless old desktop; do
  mkdir -p "$tmp/$kind/bin" "$tmp/$kind/lib"
  echo 'JAVA_VERSION="17.0.12"' > "$tmp/$kind/release"
  printf '#!/bin/sh\necho %s\n' "$kind" > "$tmp/$kind/bin/java"
  chmod +x "$tmp/$kind/bin/java"
done
touch "$tmp/old/lib/libawt_xawt.so" "$tmp/desktop/lib/libawt_xawt.so"
echo 'JAVA_VERSION="11.0.20"' > "$tmp/old/release"
for kind in headless old missing desktop; do
  test "$(PATH="$tmp/desktop/bin:$PATH" JAVA_HOME="$tmp/$kind" ./xiaoyu-notes)" = desktop
done
