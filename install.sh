#!/usr/bin/env bash
# Tests and builds the app, then installs it on the phone connected through adb (USB cable or wireless debugging).
# Device: ANDROID_SERIAL if set; otherwise the only one connected, emulators aside (one still waiting for "Allow" counts too).
# Requirements: JDK 17+ (JAVA_HOME or java on the PATH) and the Android SDK (ANDROID_HOME or ~/Android/Sdk).
set -euo pipefail
cd "$(dirname "$0")"

export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
if [ -z "${JAVA_HOME:-}" ] && ! command -v java > /dev/null && [ -d "$HOME/Android/jdk-21" ]; then
    export JAVA_HOME="$HOME/Android/jdk-21"
fi
ADB="$ANDROID_HOME/platform-tools/adb"

if [ -z "${ANDROID_SERIAL:-}" ]; then
    ANDROID_SERIAL=$("$ADB" devices | awk -F'\t' 'NF > 1 && $1 !~ /^emulator-/ { print $1 }')
    if [ "$(wc -l <<< "$ANDROID_SERIAL")" -gt 1 ]; then
        echo "More than one phone connected. Choose one: ANDROID_SERIAL=<serial> ./install.sh"
        "$ADB" devices -l
        exit 1
    fi
fi
export ANDROID_SERIAL
if [ -z "$ANDROID_SERIAL" ] || [ "$("$ADB" get-state 2> /dev/null)" != "device" ]; then
    echo "No phone ready. Turn on USB debugging, plug in the cable and tap \"Allow\" on the phone."
    "$ADB" devices -l
    exit 1
fi

./gradlew --console=plain :app:testDebugUnitTest :app:assembleRelease
if ! SAIDA=$("$ADB" install -r app/build/outputs/apk/release/app-release.apk 2>&1); then
    echo "$SAIDA"
    if [[ "$SAIDA" == *INSTALL_FAILED_UPDATE_INCOMPATIBLE* ]]; then
        echo "The Tourbillon on the phone was signed with another key, so nothing was installed."
        echo "Do not uninstall it to get around this: that erases your alarms and sounds. Build with the key that signed it."
    fi
    exit 1
fi
"$ADB" shell am start -n com.implacavel.alarme/.MainActivity > /dev/null
echo "Done! Tourbillon Alarm is open on the phone."
