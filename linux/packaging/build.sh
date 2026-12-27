#!/bin/bash
set -euo pipefail
export SOURCE_DATE_EPOCH=1704067200
cd "$(dirname "$0")/.."
./packaging/test-launcher.sh
./gradlew --no-daemon test installDist
name=xiaoyu-notes
version=0.1.1
out="$PWD/build/release"
mkdir -p "$out"
tmp=$(mktemp -d "$PWD/build/pack.XXXXXXXX")
trap 'rm -rf -- "$tmp"' EXIT
app="$tmp/$name-$version"
mkdir -p "$app"
cp -r build/install/$name/lib "$app/"
python3 - "$app/lib" <<'PYTHON'
from pathlib import Path
from zipfile import ZipFile
import sys
jar, = Path(sys.argv[1]).glob("sqlite-jdbc-*.jar")
with ZipFile(jar) as source, ZipFile(jar.with_suffix(".tmp"), "w") as target:
    for entry in source.infolist():
        if entry.filename.startswith("org/sqlite/native/") and not entry.filename.startswith("org/sqlite/native/Linux/x86_64/"):
            continue
        target.writestr(entry,source.read(entry))
jar.with_suffix(".tmp").replace(jar)
PYTHON
cp packaging/ime.py packaging/$name.desktop packaging/$name.png ../LICENSE "$app/"
install -m755 packaging/$name "$app/"
bundle="$name-$version-linux-x86_64.tar.xz"
tar --mode=u+rwX,go+rX,go-w --sort=name --mtime=@0 --owner=0 --group=0 --numeric-owner -C "$tmp" -cJf "$out/$bundle" "$name-$version"
digest=$(sha256sum "$out/$bundle" | cut -d' ' -f1)
sed "s/@DIGEST@/$digest/" packaging/PKGBUILD >"$out/PKGBUILD"
deb="$tmp/deb"
mkdir -p "$deb/DEBIAN" "$deb/usr/lib/$name" "$deb/usr/bin"
cp -r "$app/ime.py" "$app/lib" "$app/$name" "$deb/usr/lib/$name/"
ln -s ../lib/$name/$name "$deb/usr/bin/$name"
install -Dm644 "$app/$name.desktop" "$deb/usr/share/applications/$name.desktop"
install -Dm644 "$app/$name.png" "$deb/usr/share/icons/hicolor/192x192/apps/$name.png"
install -Dm644 "$app/LICENSE" "$deb/usr/share/doc/$name/copyright"
cat >"$deb/DEBIAN/control" <<END
Package: $name
Version: $version-1
Architecture: amd64
Maintainer: Xiaoyu Notes <pygojrc@users.noreply.github.com>
Depends: java17-runtime | java21-runtime | default-jre (>= 2:1.17), libxext6, libxrender1, libgl1, libfontconfig1, x11-xserver-utils, python3-gi
Recommends: libnotify-bin, fonts-noto-cjk
Description: Offline notes with ink, voice and mind maps
END
dpkg-deb --root-owner-group --build "$deb" "$out/${name}_${version}-1_amd64.deb"
cd "$out"
sha256sum "$bundle" PKGBUILD "${name}_${version}-1_amd64.deb" >SHA256SUMS
