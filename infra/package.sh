#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Collects what has been built and tested in the folder "release", for infra/deploy.sh
set -euo pipefail
cd "$(dirname "$0")/.."
rm -rf release
mkdir release
docker save explorer-desktop-api explorer-desktop-script-runner | gzip -1 > release/images.tar.gz
(cd functions/target/azure-functions/explorer-desktop-functions && zip -qr - .) > release/functions.zip
(cd dax-function/bin/publish && zip -qr - .) > release/dax.zip
cp -r .cache/sbom release/sbom
