#!/bin/bash
clear
clear
clear
set -euo pipefail
cd "$(dirname "$0")"
if ! xcrun --find clang >/dev/null 2>&1; then
    echo 'Χρειάζονται τα Command Line Tools ή το Xcode σε Mac.'
    exit 1
fi
bash test.sh
bash build.sh --smoke
open -R "$PWD/build/Rivulet TV.app"
