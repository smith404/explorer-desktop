#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# .NET SDK for the DAX function, e.g. ./local/dotnet.sh test
set -euo pipefail
source "$(dirname "$0")/_run.sh"
run_tool dotnet dax-function dotnet "$@"
