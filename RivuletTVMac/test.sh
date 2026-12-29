#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build
xcrun clang -std=c99 -Wall -Werror Tests/MotionTests.c -o build/motion-tests
build/motion-tests
flags=(-fobjc-arc -fblocks -Wall -Wextra -Werror=unguarded-availability -Wno-deprecated-declarations -O2)
xcrun clang -arch x86_64 -mmacosx-version-min=10.9 "${flags[@]}" Catalog.m Server.m Tests/CatalogTests.m -framework Security -framework Foundation -o build/catalog-intel
otool -l build/catalog-intel | grep -A3 LC_VERSION_MIN_MACOSX | grep -E 'version 10\.9(\.0)?$'
xcrun clang "${flags[@]}" Catalog.m Server.m Tests/CatalogTests.m -framework Security -framework Foundation -o build/catalog-tests
build/catalog-tests
