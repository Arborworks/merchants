#!/usr/bin/env bash
# Unit checks that need no game: compiles the mod, then runs test/**/*Test.java (plain main(), no JUnit)
# against arbor's api classes. JAVA_HOME=<jdk 25> [ARBOR_REPO=<arbor checkout>] scripts/unit-test.sh
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?set JAVA_HOME to a JDK 25}"
ARBOR_REPO="${ARBOR_REPO:-../arbor}"; [ -d "$ARBOR_REPO" ] || ARBOR_REPO=../mc-arbor
ARBOR_REPO="$(cd "$ARBOR_REPO" && pwd)"
# the economy checkout (its EconomyApi): ECONOMY_REPO, default /root/wt/porter/economy, else ../economy; built if its classes are missing
ECONOMY_REPO="${ECONOMY_REPO:-/root/wt/porter/economy}"; [ -d "$ECONOMY_REPO" ] || ECONOMY_REPO=../economy
ECONOMY_REPO="$(cd "$ECONOMY_REPO" && pwd)"
[ -d "$ECONOMY_REPO/build/classes/java/main/dev/danielstephenson/arbor/economy/api" ] \
  || (cd "$ECONOMY_REPO" && ARBOR_REPO="$ARBOR_REPO" ./gradlew --offline --console=plain -q -ParborRepo="$ARBOR_REPO" classes)
./gradlew --offline --console=plain -q -ParborRepo="$ARBOR_REPO" -PeconomyRepo="$ECONOMY_REPO" classes
out="$(mktemp -d)"; trap 'rm -rf "$out"' EXIT
cp_="build/classes/java/main:build/resources/main:$ARBOR_REPO/api/build/classes/java/main:$ECONOMY_REPO/build/classes/java/main"
"$JAVA_HOME/bin/javac" -d "$out" -cp "$cp_" $(find test -name '*.java')
for t in $(cd test && find . -name '*Test.java' | sed 's|^\./||; s|\.java$||; s|/|.|g'); do
  "$JAVA_HOME/bin/java" -cp "$out:$cp_" "$t"
done
