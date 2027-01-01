#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# npm for the web project, e.g. ./local/npm.sh test
set -euo pipefail
source "$(dirname "$0")/_run.sh"
run_tool node web npm "$@"
