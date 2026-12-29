#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
app="build/Rivulet TV.app"
bin="$app/Contents/MacOS/RivuletTV"
res="$app/Contents/Resources"
mkdir -p "$res" "$app/Contents/MacOS" build/AppIcon.iconset
cp Info.plist "$app/Contents/"
cp ../LICENSE "$res/LICENSE.txt"
cp ../Branding/logo_glow_transparent.png "$res/Logo.png"
for size in 16 32 128 256 512; do
    for factor in 1 2; do
        suffix=""
        if [ "$factor" = 2 ]; then suffix="@2x"; fi
        cp "../RivuletMac/Assets.xcassets/AppIcon.appiconset/icon_${size}x${size}@${factor}x.png" "build/AppIcon.iconset/icon_${size}x${size}${suffix}.png" >/dev/null
    done
done
iconutil -c icns build/AppIcon.iconset -o "$res/RivuletTV.icns"

compile() {
    xcrun clang -arch "$1" -mmacosx-version-min="$2" -O2 -fobjc-arc -fblocks \
        -Wall -Wextra -Werror=unguarded-availability -Wno-deprecated-declarations \
        main.m TVView.m Canvas.m Catalog.m Server.m -framework Cocoa -framework AVFoundation \
        -framework CoreMedia -framework QuartzCore -framework Security -o "build/TV-$1"
}
compile x86_64 10.9
compile arm64 11.0
xcrun lipo -create build/TV-x86_64 build/TV-arm64 -output "$bin"
xcrun lipo -archs "$bin"
otool -arch x86_64 -l "$bin" | grep -A3 LC_VERSION_MIN_MACOSX | grep -E 'version 10\.9(\.0)?$'
otool -arch x86_64 -L "$bin"
plutil -lint "$app/Contents/Info.plist"
codesign --force --sign - --timestamp=none "$app"
codesign --verify --strict --verbose=2 "$app"
if [ "${1:-}" = "--smoke" ]; then
    "$bin" --smoke "$PWD/build/Home.png"
fi
ditto -c -k --sequesterRsrc --keepParent "$app" build/Rivulet-TV-Mac.zip
shasum -a 256 build/Rivulet-TV-Mac.zip
