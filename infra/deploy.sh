#!/usr/bin/env bash
# Copyright (c) 2026 K2-Software GmbH. Licensed under the MIT License.
# Deploys the folder "release" to one resource group. Needs the Azure CLI, signed in, and Docker, on a computer inside the virtual network.
#   RESOURCE_GROUP  where to
#   REGISTRY        name of the container registry, which exists already
#   PARAMETERS      parameter file for infra/main.bicep, without the images and the registry
#   VERSION         names the images, such as the commit
#   FIRST           true for the very first deployment: everything but the server
set -euo pipefail
cd "$(dirname "$0")/.."
: "${RESOURCE_GROUP:?}" "${REGISTRY:?}" "${PARAMETERS:?}" "${VERSION:?}"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
printf '%s' "$PARAMETERS" > "$WORK/parameters.json"
NAME="$(jq -er .parameters.name.value "$WORK/parameters.json")"
API="$REGISTRY.azurecr.io/api:$VERSION"
SCRIPTS="$REGISTRY.azurecr.io/script-runner:$VERSION"

resources() { # other parameters...
  az deployment group create --resource-group "$RESOURCE_GROUP" --name "release-${VERSION:0:12}" --template-file infra/main.bicep \
    --parameters "@$WORK/parameters.json" apiImage="$API" scriptImage="$SCRIPTS" registryName="$REGISTRY" "$@" --query properties.outputs --output json > "$WORK/outputs.json"
}
schema() { # brings the database up to date, with the image of the new version
  local job="$NAME-schema" run status
  az containerapp job update --name "$job" --resource-group "$RESOURCE_GROUP" --image "$API" --output none
  run="$(az containerapp job start --name "$job" --resource-group "$RESOURCE_GROUP" --query name --output tsv)"
  for _ in $(seq 180); do
    status="$(az containerapp job execution show --name "$job" --resource-group "$RESOURCE_GROUP" --job-execution-name "$run" --query properties.status --output tsv)"
    case "$status" in
      Succeeded) return 0 ;;
      Failed | Stopped | Degraded) break ;;
      *) sleep 10 ;;
    esac
  done
  echo "The database was not brought up to date: $status. The running version was not changed." >&2
  return 1
}
functions() { # output with the name of the app, file
  az functionapp deployment source config-zip --resource-group "$RESOURCE_GROUP" --name "$(jq -er ".$1.value" "$WORK/outputs.json")" --src "release/$2" --output none
}
healthy() { # waits until the newest version of the server answers
  for _ in $(seq 30); do
    if [ "$(az containerapp show --name "$NAME-api" --resource-group "$RESOURCE_GROUP" \
      --query 'properties.latestRevisionName == properties.latestReadyRevisionName' --output tsv)" = true ]; then return 0; fi
    sleep 10
  done
  echo "The new version of the server did not become ready. The last one goes on running." >&2
  return 1
}

az acr login --name "$REGISTRY"
docker load --input release/images.tar.gz
docker tag explorer-desktop-api "$API"
docker tag explorer-desktop-script-runner "$SCRIPTS"
docker push "$API"
docker push "$SCRIPTS"

if [ "${FIRST:-false}" = true ]; then
  resources firstDeployment=true
  echo "Created. Now give the parts their rights in the database, as docs/DEPLOY.md says, and deploy again."
  exit 0
fi
schema
resources
functions functionsApp functions.zip
functions daxApp dax.zip
healthy
