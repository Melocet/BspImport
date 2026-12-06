#!/usr/bin/env bash
# Builds BspImport-<version>.jar against a Paper server's own libraries.
#
#   PAPER_DIR=/path/to/paper-server ./build.sh
#
# PAPER_DIR is a Paper server folder that has been started once (it holds libraries/ and versions/).
# The JDK comes from JAVA_HOME, or from PATH when JAVA_HOME isn't set. bStats is downloaded into lib/
# from Maven Central the first time and bundled into the jar under the plugin's own package.
set -euo pipefail
cd "$(dirname "$0")"

: "${PAPER_DIR:?Set PAPER_DIR to a Paper server folder that has been started once}"
JDK="${JAVA_HOME:+$JAVA_HOME/bin/}"
VERSION=$(grep -m1 '^version:' res/plugin.yml | sed "s/version: *'\(.*\)'/\1/")

# javac on Windows (Git Bash) wants Windows paths joined with ';'
if command -v cygpath > /dev/null; then
  SEP=';'
  native() { cygpath -w "$1"; }
else
  SEP=':'
  native() { printf '%s\n' "$1"; }
fi

BSTATS_VERSION=3.2.1
BSTATS=()
for part in bukkit base; do
  jar="lib/bstats-$part-$BSTATS_VERSION.jar"
  if [ ! -f "$jar" ]; then
    mkdir -p lib
    curl -fsSL -o "$jar" "https://repo1.maven.org/maven2/org/bstats/bstats-$part/$BSTATS_VERSION/bstats-$part-$BSTATS_VERSION.jar"
  fi
  BSTATS+=("$jar")
done

rm -rf out && mkdir -p out
# The classpath goes through an argfile: 100+ jars overflow the command line on Windows.
{
  printf -- '-cp\n"'
  { find "$PAPER_DIR/libraries" "$PAPER_DIR/versions" -name '*.jar'; printf '%s\n' "${BSTATS[@]}"; } | while read -r j; do native "$j"; done \
    | sed 's/\\/\\\\/g' | paste -sd "$SEP" | tr -d '\n'
  printf '"\n'
} > out/cp.txt
find src -name '*.java' > out/sources.txt

"${JDK}javac" --release 25 -Xlint:deprecation -Xlint:unchecked -d out/classes @out/cp.txt @out/sources.txt
# bStats goes in under the plugin's package, like Maven's shade relocation (bStats refuses to run
# from its own package, so two plugins can't clash over it)
for j in "${BSTATS[@]}"; do (cd out/classes && "${JDK}jar" --extract --file "../../$j" org/bstats); done
mkdir -p out/classes/com/melocet/bspimport/libs
mv out/classes/org/bstats out/classes/com/melocet/bspimport/libs/bstats && rmdir out/classes/org
"${PYTHON:-python3}" tools/relocate.py out/classes org/bstats/ com/melocet/bspimport/libs/bstats/
cp res/plugin.yml res/config.yml out/classes/
"${JDK}jar" --create --file "BspImport-$VERSION.jar" -C out/classes .
echo "built BspImport-$VERSION.jar"
