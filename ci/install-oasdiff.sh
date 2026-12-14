#!/bin/sh
set -eu
dest=${RUNNER_TEMP:?}
archive=oasdiff_1.44.0_linux_amd64.tar.gz
cd "$dest"
curl -fsSL --retry 3 -o "$archive" "https://github.com/oasdiff/oasdiff/releases/download/v1.44.0/$archive"
echo "d718efa02a133d67b3615a877f606be45ca413707ddc7bd86ea886c32700f680  $archive" | sha256sum -c -
tar xzf "$archive" oasdiff
echo "$dest" >> "$GITHUB_PATH"
