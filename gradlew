#!/usr/bin/env sh
set -eu
ROOT="$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)"
GRADLE_VERSION=9.3.1
GRADLE_PARENT="${GRADLE_USER_HOME:-$HOME/.gradle}/wrapper/dists/gradle-${GRADLE_VERSION}-bin/lucidwatch"
GRADLE_HOME="${GRADLE_PARENT}/gradle-${GRADLE_VERSION}"

if [ ! -x "${GRADLE_HOME}/bin/gradle" ]; then
  echo "Download Gradle ${GRADLE_VERSION} with gradlew.bat on Windows or install Gradle on this system."
  exit 1
fi

exec "${GRADLE_HOME}/bin/gradle" -p "${ROOT}" "$@"
