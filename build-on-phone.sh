#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-arm64
export ANDROID_HOME=/root/p2.vid/.local/android-sdk
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export GRADLE_USER_HOME=/root/p2.vid/.local/gradle-home
export PATH="$JAVA_HOME/bin:$PATH"
if [ "$#" -eq 0 ]; then
    set -- :app:assembleRelease
fi
exec /root/p2.vid/.local/gradle/gradle-8.9/bin/gradle \
    --no-daemon --max-workers=2 --console=plain \
    '-Dorg.gradle.jvmargs=-Xmx1536m -Dfile.encoding=UTF-8' \
    -Pandroid.aapt2FromMavenOverride=/root/p2.vid/.local/android-native/build-tools/aapt2 \
    "$@"
