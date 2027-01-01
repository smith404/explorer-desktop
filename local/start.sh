#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Builds and starts the application at http://localhost:8080. With --built it uses what was built before.
set -euo pipefail
cd "$(dirname "$0")/.."
if [ ! -f .env ]; then
  # Random local passwords. The storage key is the emulator's published default, not a secret.
  key='Eby8vdM02xNOcqFlqUwJPLlmEtlCDXJ1OUzFT50uSRZ6IFsuFq2UVErCz4I6tq/K1SZFPTOtr/KBHBeksoGMGw=='
  base='http://azurite'
  umask 077
  cat > .env <<ENV
SQL_PASSWORD=Aa1$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
READER_PASSWORD=Bb2$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
STORAGE_KEY=$key
STORAGE_CONNECTION=DefaultEndpointsProtocol=http;AccountName=devstoreaccount1;AccountKey=$key;BlobEndpoint=$base:10000/devstoreaccount1;QueueEndpoint=$base:10001/devstoreaccount1;TableEndpoint=$base:10002/devstoreaccount1;
ENV
fi
if [ "${1:-}" != --built ]; then ./local/build.sh; fi
docker compose up --build --detach --wait --wait-timeout 180 api functions dax-function script-runner
if command -v python3 > /dev/null; then python3 local/examples.py; fi
echo "Ready at http://localhost:8080. Stop with: docker compose down"
