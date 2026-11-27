#!/bin/sh
# 编译安卓 APK：./build.sh  → app/build/outputs/apk/release/app-release.apk
# 需要：JDK 17、Android SDK（含 NDK 27）、rustup target add aarch64-linux-android x86_64-linux-android、cargo install cargo-ndk
set -e
cd "$(dirname "$0")"
[ -z "$JAVA_HOME" ] && [ -d "$HOME/.local/jdk-17" ] && export JAVA_HOME="$HOME/.local/jdk-17"
./gradlew assembleRelease --console=plain -q
cp app/build/outputs/apk/release/app-release.apk ../Shuiyun-android.apk
ls -lh ../Shuiyun-android.apk
