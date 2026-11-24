#!/usr/bin/env bash
# Builds airhc.jar with GoLand's own JDK and jars: no Gradle, no downloads.
# ponytail: tied to the local GoLand; move to Gradle + IntelliJ Platform plugin to publish or target other IDEs.
set -euo pipefail
cd "$(dirname "$0")"
IDE=${IDE:-$HOME/.local/share/JetBrains/Toolbox/apps/goland}
OUT=${OUT:-/var/tmp/airhc-build}
T=$IDE/plugins/terminal/lib
CP="$IDE/lib/*:$IDE/lib/modules/*:$T/*:$T/modules/*"
mkdir -p "$OUT"
C=$(mktemp -d "$OUT/classes-XXXX") # fresh dir per build: no stale classes, nothing deleted
"$IDE/jbr/bin/javac" -nowarn -Xlint:deprecation -cp "$CP" -d "$C" src/airhc/*.java
cp -r resources/META-INF "$C/"
"$IDE/jbr/bin/java" -cp "$C:$CP" airhc.AirhcToolWindow
(cd "$C" && zip -q -r "$OUT/airhc.jar.new" . && mv "$OUT/airhc.jar.new" "$OUT/airhc.jar")
echo "$OUT/airhc.jar"
