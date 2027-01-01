#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Uses the running local application as a person would, in a real browser. Start it first with ./local/start.sh
# Pictures of every page, and of anything that fails, are in .cache/browser
set -euo pipefail
source "$(dirname "$0")/_run.sh"
# shellcheck disable=SC2016
run_tool browser local bash -c 'pip install --quiet --disable-pip-version-check --require-hashes --only-binary :all: --upgrade --target "$HOME/browser" -r requirements.txt && PYTHONPATH="$HOME/browser" python3 browser.py "$@"' - "$@"
