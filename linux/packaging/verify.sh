#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(mktemp -d "$PWD/build/test.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
(cd build/release && sha256sum -c SHA256SUMS)
tar -xf build/release/xiaoyu-notes-0.1.0-linux-x86_64.tar.xz -C "$tmp"
dpkg-deb -x build/release/xiaoyu-notes_0.1.0-1_amd64.deb "$tmp/deb"
for exe in "$tmp/xiaoyu-notes-0.1.0/xiaoyu-notes" "$tmp/deb/usr/bin/xiaoyu-notes"; do
    result=$(mktemp -d "$tmp/result.XXXXXX")
    XDG_DATA_HOME="$(mktemp -d "$tmp/data.XXXXXX")" "$exe" --verify ../shared/fixtures/android-v2.zip "$result/result.zip"
    python3 - ../shared/fixtures/android-v2.zip "$result/result.zip" <<'PY'
from hashlib import sha256
import sys
import zipfile
def load(path):
    with zipfile.ZipFile(path) as archive:
        files = {name: sha256(archive.read(name)).hexdigest() for name in archive.namelist()}
        assert len(files) == len(archive.namelist())
        for name, digest in files.items():
            if name.startswith('blobs/'):
                assert name == 'blobs/' + digest
        return files
assert load(sys.argv[1]) == load(sys.argv[2])
print('snapshot and all media matched')
PY
done
