#!/bin/sh
set -eu
cd "$(dirname "$0")"
out=$(mktemp -d)
trap 'rm -r "$out"' EXIT
pkg=src/main/java/io/github/senyo1547/mg4lyrics
javac --release 8 -encoding UTF-8 -d "$out" "$pkg/LyricTimeline.java" "$pkg/DiPlayLyrics.java" tests/LyricsTest.java
java -cp "$out" io.github.senyo1547.mg4lyrics.LyricsTest
if [ -n "${ANDROID_JAR:-}" ]; then
    javac --release 8 -encoding UTF-8 -classpath "$ANDROID_JAR" -d "$out" "$pkg"/*.java
    echo "PASS Android source compilation"
fi
