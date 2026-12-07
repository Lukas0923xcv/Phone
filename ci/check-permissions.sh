#!/bin/bash
# Fails when the APK asks for any permission other than the ones listed in
# ci/expected-permissions.txt. The launcher promises to have no access to
# files, photos, contacts or the network, and this keeps that promise checked
# on every build.
set -euo pipefail
APK="$1"
AAPT2=$(ls "$ANDROID_HOME"/build-tools/*/aapt2 | sort -V | tail -n 1)
"$AAPT2" dump permissions "$APK" \
    | sed -n "s/.*uses-permission[^:]*: name='\([^']*\)'.*/\1/p" \
    | sort -u > actual-permissions.txt
echo "Permissions requested by $APK:"
cat actual-permissions.txt
if ! diff -u ci/expected-permissions.txt actual-permissions.txt; then
    echo "::error::The APK requests permissions that differ from ci/expected-permissions.txt"
    exit 1
fi
