#!/bin/sh
# The source code of the LGPL libraries in a release build, for its GitHub release (mocks L2, L3:
# "attached to its release on GitHub"). Run after ./gradlew :app:bundlePlayRelease; attach every
# file in build/lgpl-sources/ to the release v<versionName>. Each jar is checked against Maven
# Central's SHA-1. A library without a sources jar stops the script: its source must then be
# found and attached by hand, or the library replaced.
set -eu
cd "$(dirname "$0")/.."
list=app/build/generated/assets/playReleaseLicences/licenses/libraries.json
[ -f "$list" ] || { echo "No $list: run ./gradlew :app:bundlePlayRelease first" >&2; exit 1; }
out=build/lgpl-sources
rm -rf "$out"; mkdir -p "$out"
python3 -c '
import json, sys
for e in json.load(open(sys.argv[1]))["entries"]:
    if e.get("lgpl"):
        for m in e["members"]: print(m)
' "$list" | while IFS=: read -r group name version; do
  base="https://repo1.maven.org/maven2/$(echo "$group" | tr . /)/$name/$version/$name-$version-sources.jar"
  jar="$out/$name-$version-sources.jar"
  curl -sfL -o "$jar" "$base" || { echo "No sources jar for $group:$name:$version" >&2; exit 1; }
  want=$(curl -sfL "$base.sha1" | cut -c1-40)
  got=$(sha1sum "$jar" | cut -c1-40)
  [ "$want" = "$got" ] || { echo "SHA-1 mismatch for $jar" >&2; exit 1; }
  echo "$group:$name:$version  $jar"
done
