#!/usr/bin/env bash
# Build bobo for Apple Silicon macOS (arm64) and package a self-contained bobo.app + DMG.
#
# Requirements: Apple Silicon Mac, JDK 17+ with jlink (Android Studio JBR or any full JDK),
# iconutil, hdiutil, codesign. Output: dist/mac/bobo.app and dist/mac/bobo-mac-arm64-<version>.dmg
# The app is ad-hoc signed for local use; public distribution requires a Developer ID
# certificate + notarization (Apple Developer Program).
set -euo pipefail

cd "$(dirname "$0")/.."
ROOT="$(pwd)"

if [[ "$(uname -m)" != "arm64" ]]; then
  echo "This packaging script builds Apple Silicon (arm64) only; current machine: $(uname -m)" >&2
  exit 1
fi

if [[ -z "${JAVA_HOME:-}" ]]; then
  if [[ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]]; then
    export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
  else
    echo "Set JAVA_HOME to a JDK 17+ installation." >&2
    exit 1
  fi
fi

# jlink needs a full JDK with jmods (Android Studio's JBR is trimmed and lacks jmods).
JLINK_HOME=""
for candidate in "${JAVA_HOME}" "$HOME"/.gradle/jdks/eclipse_adoptium-17-*/*/Contents/Home /Library/Java/JavaVirtualMachines/*/Contents/Home; do
  if [[ -x "$candidate/bin/jlink" && -d "$candidate/jmods" ]]; then
    JLINK_HOME="$candidate"
    break
  fi
done
if [[ -z "$JLINK_HOME" ]]; then
  echo "No full JDK with jlink+jmods found. Install Temurin JDK 17+ and set JAVA_HOME." >&2
  exit 1
fi
echo "Using JDK for jlink: $JLINK_HOME"

VERSION=$(sed -n 's/^[[:space:]]*versionName[[:space:]]*"\([^"]*\)".*/\1/p' app/build.gradle | head -n1)
if [[ -z "$VERSION" ]]; then
  echo "Unable to read versionName from app/build.gradle" >&2
  exit 1
fi

echo "Building desktop distribution (version $VERSION, $(uname -m))..."
./gradlew --console=plain -p desktop installDist

echo "Creating jlink runtime image..."
BUILD_DIR="$ROOT/desktop/build/mac"
rm -rf "$BUILD_DIR"
mkdir -p "$BUILD_DIR"
"$JLINK_HOME/bin/jlink" \
  --add-modules java.base,java.desktop,java.prefs,java.logging \
  --strip-debug --no-header-files --no-man-pages \
  --output "$BUILD_DIR/runtime"

APP="$ROOT/dist/mac/bobo.app"
rm -rf "$APP"
mkdir -p "$APP/Contents/MacOS" "$APP/Contents/Resources/en.lproj" "$APP/Contents/Resources/zh-Hans.lproj" "$APP/Contents/app"
cp -R "$BUILD_DIR/runtime" "$APP/Contents/Runtime"
cp desktop/build/install/bobo/lib/*.jar "$APP/Contents/app/"
cp desktop/icon.icns "$APP/Contents/Resources/icon.icns"

cat > "$APP/Contents/Info.plist" <<EOF
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>CFBundleDevelopmentRegion</key>
    <string>en</string>
    <key>CFBundleDisplayName</key>
    <string>bobo</string>
    <key>CFBundleExecutable</key>
    <string>bobo</string>
    <key>CFBundleIconFile</key>
    <string>icon.icns</string>
    <key>CFBundleIdentifier</key>
    <string>com.bobo.app</string>
    <key>CFBundleInfoDictionaryVersion</key>
    <string>6.0</string>
    <key>CFBundleName</key>
    <string>bobo</string>
    <key>CFBundlePackageType</key>
    <string>APPL</string>
    <key>CFBundleShortVersionString</key>
    <string>${VERSION}</string>
    <key>CFBundleVersion</key>
    <string>${VERSION}</string>
    <key>LSMinimumSystemVersion</key>
    <string>11.0</string>
    <key>LSArchitecturePriority</key>
    <array>
        <string>arm64</string>
    </array>
    <key>NSHighResolutionCapable</key>
    <true/>
    <key>NSMicrophoneUsageDescription</key>
    <string>bobo 使用麦克风接收并分析声学信号（接收/环回模式）；音频仅本机实时处理，不上传、不保存。</string>
    <key>NSPrincipalClass</key>
    <string>NSApplication</string>
</dict>
</plist>
EOF

cat > "$APP/Contents/Resources/zh-Hans.lproj/InfoPlist.strings" <<'EOF'
"CFBundleDisplayName" = "波波";
"CFBundleName" = "bobo";
"NSMicrophoneUsageDescription" = "bobo 使用麦克风接收并分析声学信号（接收/环回模式）；音频仅本机实时处理，不上传、不保存。";
EOF
cat > "$APP/Contents/Resources/en.lproj/InfoPlist.strings" <<'EOF'
"CFBundleDisplayName" = "bobo";
"CFBundleName" = "bobo";
"NSMicrophoneUsageDescription" = "bobo uses the microphone to receive and analyze acoustic signals in Receive/Loopback modes. Audio is processed locally and never uploaded or stored.";
EOF

cat > "$APP/Contents/MacOS/bobo" <<'EOF'
#!/bin/sh
DIR="$(cd "$(dirname "$0")/.." && pwd)"
exec "$DIR/Runtime/bin/java" \
  -Xmx512m \
  -Dfile.encoding=UTF-8 \
  -Dapple.awt.application.name=bobo \
  -Dapple.laf.useScreenMenuBar=true \
  -cp "$DIR/app/*" \
  com.bobo.desktop.BoboDesktop "$@"
EOF
chmod +x "$APP/Contents/MacOS/bobo"
printf 'APPL????' > "$APP/Contents/PkgInfo"

echo "Ad-hoc signing $APP..."
codesign --force --deep --sign - "$APP" >/dev/null

echo "Creating DMG..."
STAGE="$BUILD_DIR/dmg-stage"
rm -rf "$STAGE"
mkdir -p "$STAGE"
cp -R "$APP" "$STAGE/bobo.app"
ln -s /Applications "$STAGE/Applications"
DMG="$ROOT/dist/mac/bobo-mac-arm64-${VERSION}.dmg"
rm -f "$DMG"
hdiutil create -volname "bobo" -srcfolder "$STAGE" -ov -format UDZO "$DMG" >/dev/null

echo "Built:"
echo "  $APP"
echo "  $DMG"
file "$APP/Contents/MacOS/bobo" "$APP/Contents/Runtime/bin/java" | sed 's/^/  /'
ls -lh "$DMG"
