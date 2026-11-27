#!/usr/bin/env bash
# Builds airherdr.jar with GoLand's own JDK and jars: no Gradle, no downloads.
# ponytail: tied to the local GoLand; move to Gradle + IntelliJ Platform plugin to target other IDEs (Marketplace takes this jar as is).
set -euo pipefail
cd "$(dirname "$0")"
IDE=${IDE:-$HOME/.local/share/JetBrains/Toolbox/apps/goland}
OUT=${OUT:-/var/tmp/airherdr-build}
T=$IDE/plugins/terminal/lib
CP="$IDE/lib/*:$IDE/lib/modules/*:$T/*:$T/modules/*"
mkdir -p "$OUT"
C=$(mktemp -d "$OUT/classes-XXXX") # fresh dir per build: no stale classes, nothing deleted
"$IDE/jbr/bin/javac" -nowarn -Xlint:deprecation -cp "$CP" -d "$C" src/airhc/*.java
cp -r resources/. "$C/"
"$IDE/jbr/bin/java" -cp "$C:$CP" airhc.AirhcToolWindow
(cd "$C" && zip -q -r "$OUT/airherdr.jar.new" . && mv "$OUT/airherdr.jar.new" "$OUT/airherdr.jar")
echo "$OUT/airherdr.jar"
