#!/usr/bin/env bash
# Idempotent Android SDK + emulator setup for Cloud Agent builds.
set -euo pipefail

SDK="${ANDROID_HOME:-$HOME/AndroidSdk}"
TOOLS_ZIP="https://dl.google.com/android/repository/commandlinetools-linux-13114758_latest.zip"
IMAGE="system-images;android-34;google_apis;x86_64"

mkdir -p "$SDK/cmdline-tools"
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  curl -fsSL -o /tmp/cmdtools.zip "$TOOLS_ZIP"
  rm -rf /tmp/android-cmdtools
  unzip -qo /tmp/cmdtools.zip -d /tmp/android-cmdtools
  rm -rf "$SDK/cmdline-tools/latest"
  mv /tmp/android-cmdtools/cmdline-tools "$SDK/cmdline-tools/latest"
fi

set +o pipefail
yes | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses >/dev/null
set -o pipefail
"$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" \
  "platform-tools" \
  "platforms;android-35" \
  "build-tools;35.0.1" \
  "emulator" \
  "$IMAGE"

if [ ! -d "$HOME/.android/avd/pf34.avd" ]; then
  printf 'no\n' | "$SDK/cmdline-tools/latest/bin/avdmanager" create avd \
    -n pf34 -k "$IMAGE" -d pixel_6 --force
fi
