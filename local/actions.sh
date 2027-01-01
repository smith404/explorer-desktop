#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Checks the GitHub workflows, and the shell commands in them
set -euo pipefail
source "$(dirname "$0")/_run.sh"
docker run --rm -v "$ROOT:/src:ro" -w /src "$(image actionlint)" -color
