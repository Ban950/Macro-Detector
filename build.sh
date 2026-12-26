#!/usr/bin/env bash
set -euo pipefail

BASE="$(cd "$(dirname "$0")" && pwd)"
BUILD="$BASE/build"
MOD_VERSION="1.1.0+mc26.2"

# Locate JDK 25
JH="${JAVA_HOME:-}"
if [ -z "$JH" ] || [ ! -x "$JH/bin/javac" ]; then
  JH="$(ls -d "$HOME"/.gradle/jdks/*25* 2>/dev/null | head -1 || true)"
fi
if [ -z "$JH" ] || [ ! -x "$JH/bin/javac" ]; then
  if command -v javac >/dev/null 2>&1; then
    JH="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  fi
fi
if [ -z "$JH" ] || [ ! -x "$JH/bin/javac" ]; then
  for cand in "$BASE/../04-tools/jdk25" /usr/lib/jvm/java-25*; do
    if [ -x "$cand/bin/javac" ]; then
      JH="$cand"
      break
    fi
  done
fi
if [ -z "$JH" ] || [ ! -x "$JH/bin/javac" ]; then
  echo "ERROR: JDK 25 not found. Set JAVA_HOME to a JDK 25 installation." >&2
  exit 1
fi

find_gradle_jar() {
  local dir="$1"
  local pattern="$2"
  find "$HOME/.gradle/caches/$dir" -name "$pattern" ! -name '*-sources.jar' ! -name '*-javadoc.jar' 2>/dev/null | sort -V | tail -1 || true
}

# Locate MC 26.2 merged deobf jar, Fabric Loader, Fabric API 0.161.0+26.2, Mod Menu, and MC deps
MC_JAR="${MC_JAR:-$HOME/.gradle/caches/fabric-loom/minecraftMaven/net/minecraft/minecraft-merged-deobf/26.2/minecraft-merged-deobf-26.2.jar}"
FABRIC_API_JAR="${FABRIC_API_JAR:-$(find_gradle_jar 'modules-2/files-2.1/net.fabricmc.fabric-api/fabric-api' 'fabric-api-*+26.2.jar')}"
LOADER_JAR="${LOADER_JAR:-$(find_gradle_jar 'modules-2/files-2.1/net.fabricmc/fabric-loader' 'fabric-loader-*.jar')}"
BRIGADIER_JAR="${BRIGADIER_JAR:-$(find_gradle_jar 'modules-2/files-2.1/com.mojang/brigadier' 'brigadier-*.jar')}"
JSPECIFY_JAR="${JSPECIFY_JAR:-$(find_gradle_jar 'modules-2/files-2.1/org.jspecify/jspecify' 'jspecify-*.jar')}"
AUTHLIB_JAR="${AUTHLIB_JAR:-$(find_gradle_jar 'modules-2/files-2.1/com.mojang/authlib' 'authlib-*.jar')}"
SLF4J_JAR="${SLF4J_JAR:-$(find_gradle_jar 'modules-2/files-2.1/org.slf4j/slf4j-api' 'slf4j-api-*.jar')}"
GUAVA_JAR="${GUAVA_JAR:-$(find_gradle_jar 'modules-2/files-2.1/com.google.guava/guava' 'guava-*.jar')}"
JOML_JAR="${JOML_JAR:-$(find_gradle_jar 'modules-2/files-2.1/org.joml/joml' 'joml-*.jar')}"
FASTUTIL_JAR="${FASTUTIL_JAR:-$(find_gradle_jar 'modules-2/files-2.1/it.unimi.dsi/fastutil' 'fastutil-*.jar')}"
MODMENU_JAR="${MODMENU_JAR:-$(find_gradle_jar 'modules-2/files-2.1/com.terraformersmc/modmenu' 'modmenu-*.jar')}"
MIXIN_JAR="${MIXIN_JAR:-$(find_gradle_jar 'modules-2/files-2.1/net.fabricmc/sponge-mixin' 'sponge-mixin-*.jar')}"

for req in "$MC_JAR" "$FABRIC_API_JAR" "$LOADER_JAR" "$BRIGADIER_JAR" "$MIXIN_JAR"; do
  if [ ! -s "$req" ]; then
    echo "ERROR: missing dependency jar: $req" >&2
    exit 1
  fi
done

rm -rf "$BUILD"
mkdir -p "$BUILD/fa-modules" "$BUILD/classes" "$BUILD/test-classes" "$BUILD/libs"

echo "==> extracting Fabric API 26.2 modules"
(cd "$BUILD/fa-modules" && unzip -oq "$FABRIC_API_JAR" 'META-INF/jars/*')
mv "$BUILD/fa-modules/META-INF/jars/"*.jar "$BUILD/fa-modules/"
rm -rf "$BUILD/fa-modules/META-INF"

CP="$MC_JAR:$LOADER_JAR:$BRIGADIER_JAR:$MIXIN_JAR"
[ -n "$JSPECIFY_JAR" ] && CP="$CP:$JSPECIFY_JAR"
[ -n "$AUTHLIB_JAR" ] && CP="$CP:$AUTHLIB_JAR"
[ -n "$SLF4J_JAR" ] && CP="$CP:$SLF4J_JAR"
[ -n "$GUAVA_JAR" ] && CP="$CP:$GUAVA_JAR"
[ -n "$JOML_JAR" ] && CP="$CP:$JOML_JAR"
[ -n "$FASTUTIL_JAR" ] && CP="$CP:$FASTUTIL_JAR"
[ -n "$MODMENU_JAR" ] && CP="$CP:$MODMENU_JAR"
for j in "$BUILD"/fa-modules/*.jar; do
  CP="$CP:$j"
done

echo "==> compiling Fabric 26.2 mod (JDK 25)"
mapfile -d '' SOURCES < <(find "$BASE/src" -name '*.java' -print0)
"$JH/bin/javac" --release 25 -encoding UTF-8 -Xlint:unchecked -cp "$CP" -d "$BUILD/classes" "${SOURCES[@]}"

echo "==> packaging macro-detector-${MOD_VERSION}.jar"
"$JH/bin/jar" --create --file "$BUILD/libs/macro-detector-${MOD_VERSION}.jar" \
  -C "$BUILD/classes" . -C "$BASE/resources" .

bash "$BASE/scripts/verify_mixins.sh" "$JH/bin/javap" "$MC_JAR"

echo "==> compiling & running behavioral self-tests"
mapfile -d '' TEST_SOURCES < <(find "$BASE/test" -name '*.java' -print0)
"$JH/bin/javac" --release 25 -encoding UTF-8 -cp "$BUILD/classes" -d "$BUILD/test-classes" "${TEST_SOURCES[@]}"
"$JH/bin/java" -cp "$BUILD/classes:$BUILD/test-classes" net.macrodetector.DetectorSelfTest
"$JH/bin/java" -cp "$BUILD/classes:$BUILD/test-classes" net.macrodetector.MonteCarloVerificationTest

echo "==> built artifact:"
ls -lh "$BUILD/libs/macro-detector-${MOD_VERSION}.jar"
