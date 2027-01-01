#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Builds everything the containers need. The parts are independent, so they run together.
set -euo pipefail
cd "$(dirname "$0")/.."
[ -d web/node_modules ] || ./local/npm.sh ci
./local/mvn.sh -q -T1C -DskipTests package & java=$!
./local/npm.sh run build & web=$!
wait "$java"; wait "$web"
