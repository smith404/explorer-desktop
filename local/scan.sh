#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Looks for known vulnerabilities, leaked secrets and unsafe settings. Needs a finished build and the images of docker-compose.yml.
# ./local/scan.sh code | images
set -euo pipefail
source "$(dirname "$0")/_run.sh"
cd "$ROOT"
mkdir -p .cache/trivy .cache/sbom
trivy() {
  docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$ROOT:/src" -v "$ROOT/.cache/trivy:/root/.cache/trivy" -v "$ROOT/.cache/home/.m2:/root/.m2:ro" \
    -w /src "$(image trivy)" --quiet --cache-backend memory "$@"
}
strict=(--exit-code 1 --severity "MEDIUM,HIGH,CRITICAL")

code() {
  # .env holds the passwords of this computer, and is never committed.
  trivy fs "${strict[@]}" --scanners "vuln,secret,misconfig" --offline-scan --ignorefile .trivyignore.yaml --skip-files .env --skip-dirs .cache --skip-dirs release --skip-dirs web/node_modules --skip-dirs '**/target' --skip-dirs '**/bin' --skip-dirs '**/obj' .
  docker run --rm -u "$(id -u):$(id -g)" -v "$ROOT:/src:ro" "$(image gitleaks)" git --no-banner --redact --config /src/.gitleaks.toml /src
}
shipped() { # image of the application that goes to Azure
  trivy image "${strict[@]}" --skip-db-update --skip-java-db-update --scanners vuln "explorer-desktop-$1" && trivy image --format cyclonedx --output ".cache/sbom/$1.json" "explorer-desktop-$1"
}
functions() { # name, folder that goes to Azure
  trivy rootfs "${strict[@]}" --skip-db-update --skip-java-db-update --scanners vuln "$2" && trivy rootfs --format cyclonedx --output ".cache/sbom/$1.json" "$2"
}
underneath() { # Microsoft's image, which is only used on a developer's computer. Azure runs the files in an environment of its own.
  trivy image --exit-code 1 --severity "HIGH,CRITICAL" --ignore-unfixed --ignorefile .trivyignore.yaml --skip-db-update --skip-java-db-update --scanners vuln "explorer-desktop-$1"
}
images() {
  trivy image --download-db-only
  trivy image --download-java-db-only
  local work failed=0 running=()
  work="$(mktemp -d)"
  shipped api > "$work/api" 2>&1 & running+=($!)
  shipped script-runner > "$work/script-runner" 2>&1 & running+=($!)
  functions functions functions/target/azure-functions > "$work/functions" 2>&1 & running+=($!)
  functions dax-function dax-function/bin/publish > "$work/dax" 2>&1 & running+=($!)
  underneath functions > "$work/functions-image" 2>&1 & running+=($!)
  underneath dax-function > "$work/dax-image" 2>&1 & running+=($!)
  for one in "${running[@]}"; do wait "$one" || failed=1; done
  cat "$work"/*
  rm -rf "$work"
  return "$failed"
}
"${1:?code or images}"
