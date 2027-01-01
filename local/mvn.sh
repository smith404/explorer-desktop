#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Maven on JDK 25, e.g. ./local/mvn.sh test
set -euo pipefail
source "$(dirname "$0")/_run.sh"
run_tool maven . mvn "$@"
