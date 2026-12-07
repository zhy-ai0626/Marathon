#!/usr/bin/env bash
# Builds a native installer for YCOM with jpackage (macOS: dmg, Linux: app-image).
# Usage: bash packaging/build-installer.sh [type]   (type: dmg | pkg | app-image | deb | rpm)
set -euo pipefail
cd "$(dirname "$0")/.."

NAME="YCOM"
VERSION="2.1.0"
MAIN_JAR="YCOM-${VERSION}.jar"

if ! command -v jpackage >/dev/null 2>&1; then
    echo "error: jpackage not found on PATH (requires JDK 17+)" >&2
    exit 1
fi

TYPE="${1:-}"
if [ -z "$TYPE" ]; then
    case "$(uname -s)" in
        Darwin) TYPE="dmg" ;;
        *)      TYPE="app-image" ;;
    esac
fi

echo "==> Staging application jars (mvn -Pinstaller package)"
./mvnw -q -Pinstaller -DskipTests package

if [ ! -f "target/installer-input/${MAIN_JAR}" ]; then
    echo "error: target/installer-input/${MAIN_JAR} was not produced" >&2
    exit 1
fi

echo "==> Running jpackage (type: ${TYPE})"
rm -rf dist
mkdir -p dist
jpackage \
    --type "$TYPE" \
    --name "$NAME" \
    --app-version "$VERSION" \
    --vendor "YCOM Team" \
    --input target/installer-input \
    --main-jar "$MAIN_JAR" \
    --main-class Launcher \
    --java-options "--enable-native-access=ALL-UNNAMED" \
    --dest dist

echo "==> Done:"
ls -lh dist
