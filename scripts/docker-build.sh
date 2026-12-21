#!/usr/bin/env bash
# Gradnja APK v vsebniku z Android SDK, brez lokalne Jave in Android Studia.
# Zažene se v sliki reactnativecommunity/react-native-android (glej README.md):
#   /src  projekt (samo za branje)   /out  kam gre APK
# Spremenljivke: VARIANT=release|debug (privzeto release), SMS_ALLOW_HTTP=1 (dovoli http://),
# ABI=arm64-v8a (arhitekture, ločene z vejico; za emulator x86_64).
set -euo pipefail

VARIANT="${VARIANT:-release}"
ABI="${ABI:-arm64-v8a}"

rm -rf /work/app
mkdir -p /work/app
tar -C /src --exclude=./node_modules --exclude=./.git --exclude=./android --exclude=./.expo -cf - . | tar -C /work/app -xf -
cd /work/app

npm ci --no-audit --no-fund
npx expo prebuild --platform android --no-install --clean

cd android
TASK="assemble${VARIANT^}"
./gradlew "$TASK" --no-daemon -PreactNativeArchitectures="$ABI"

mkdir -p /out
cp "app/build/outputs/apk/$VARIANT/app-$VARIANT.apk" "/out/moj-sms-$VARIANT.apk"
echo "APK: /out/moj-sms-$VARIANT.apk"
